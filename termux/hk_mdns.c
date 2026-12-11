/*
 * hk_mdns.c (v2) - minimal mDNS responder driven by a TSV service table.
 *
 * Replaces the hard-coded HomeKit bridge list of v1. Same wire behaviour,
 * but services come from a file so the Android app can add/remove them.
 *
 * TSV format (one service per line, '|' separated, '#' comments):
 *   HomeKit (legacy, 11 fields):
 *     type|instance|port|md|id|c#|s#|ff|ci|sf|sh
 *   Generic (4 fields, any service type):
 *     type|instance|port|txt
 *   txt = k=v&k2=v2, keys/values percent-encoded (%XX) so '&' and '=' are safe;
 *   a trailing key without '=' is emitted as a valueless TXT entry.
 *
 * Also answers "_services._dns-sd._udp.local." PTR queries with the list of
 * advertised service types.
 *
 * Usage:
 *   hk_mdns [-c services.txt] [-i 192.168.1.100] [-s server.local.] [-p 5353] [-d] [-C]
 *     -c  service table (default: $HOME/haos/hk_mdns.services.txt; if that file
 *         does not exist the two built-in HomeKit bridges are used)
 *     -i  LAN IP advertised in the A record
 *     -s  target host name used by SRV records
 *     -p  UDP port (default 5353; a different port is only useful for testing)
 *     -d  debug: print queries and answers
 *     -C  check mode: parse the table, print it, exit without binding anything
 *
 * Build: clang -O2 -Wall -o hk_mdns hk_mdns.c
 */
#include <arpa/inet.h>
#include <errno.h>
#include <netinet/in.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <sys/select.h>
#include <sys/socket.h>
#include <time.h>
#include <unistd.h>

#define MAX_SERVICES 32
#define MAX_LINE     1024
#define MDNS_ADDR    "224.0.0.251"
#define DEFAULT_PORT 5353
#define TTL_HOST     120
#define TTL_OTHER    4500
#define DEFAULT_SERVER "100000000000000000000000000000000-hap.local."
#define DEFAULT_IP     "192.168.1.100"
#define DEFAULT_TABLE  "/haos/hk_mdns.services.txt"

#define T_QTYPE_PTR 12
#define T_QTYPE_TXT 16
#define T_QTYPE_SRV 33
#define T_QTYPE_A    1
#define T_QTYPE_ANY 255

typedef struct {
    char type[128];
    char instance[256];
    uint16_t port;
    char md[64];
    char id[64];
    char c[16];
    char s[16];
    char ff[16];
    char ci[16];
    char sf[16];
    char sh[64];
    int generic;        /* 1 = 4-field generic line (type|instance|port|txt) */
    char txt[512];      /* generic TXT: k=v&k2=v2, %XX escaped */
} service_t;

static service_t services[MAX_SERVICES];
static int nservices = 0;
static char lan_ip[64] = DEFAULT_IP;
static char server_name[256] = DEFAULT_SERVER;
static int debug = 0;
static int mdns_port = DEFAULT_PORT;

static const service_t builtin_services[] = {
    {"_hap._tcp.local.", "HASS Bridge EXAMPLE1._hap._tcp.local.", 21064,
     "HASS Bridge", "AA:BB:CC:DD:EE:FF", "50", "1", "0", "2", "0", "EXAMPLE_TXT_1"},
    {"_hap._tcp.local.", "HASS Bridge EXAMPLE2._hap._tcp.local.", 21065,
     "HASS Bridge EXAMPLE", "AA:BB:CC:DD:EE:FF", "14", "1", "0", "2", "0", "EXAMPLE_TXT_2"},
};
#define N_BUILTIN ((int)(sizeof(builtin_services) / sizeof(builtin_services[0])))

/* ---------------- output buffer ---------------- */
typedef struct {
    uint8_t *p;
    size_t len;
    size_t cap;
    int ovf;
} buf_t;

static void put8(buf_t *b, uint8_t v)
{
    if (b->len < b->cap) b->p[b->len++] = v; else b->ovf = 1;
}
static void put16(buf_t *b, uint16_t v) { put8(b, (uint8_t)(v >> 8)); put8(b, (uint8_t)(v & 0xff)); }
static void put32(buf_t *b, uint32_t v) { put16(b, (uint16_t)(v >> 16)); put16(b, (uint16_t)(v & 0xffff)); }

static void put_name(buf_t *b, const char *name)
{
    const char *p = name;
    while (*p) {
        const char *dot = strchr(p, '.');
        size_t l = dot ? (size_t)(dot - p) : strlen(p);
        if (l == 0) break;
        if (l > 63) l = 63;
        put8(b, (uint8_t)l);
        for (size_t i = 0; i < l; i++) put8(b, (uint8_t)p[i]);
        if (!dot) break;
        p = dot + 1;
    }
    put8(b, 0);
}

static void put_len16(buf_t *b, size_t pos)
{
    uint16_t v = (uint16_t)(b->len - pos - 2);
    if (pos + 1 < b->cap) {
        b->p[pos] = (uint8_t)(v >> 8);
        b->p[pos + 1] = (uint8_t)(v & 0xff);
    } else {
        b->ovf = 1;
    }
}

/* ---------------- records ---------------- */
static void rr_ptr(buf_t *b, const service_t *sv)
{
    put_name(b, sv->type);
    put16(b, T_QTYPE_PTR);
    put16(b, 1);              /* IN */
    put32(b, TTL_OTHER);
    size_t lp = b->len;
    put16(b, 0);
    put_name(b, sv->instance);
    put_len16(b, lp);
}

static void rr_srv(buf_t *b, const service_t *sv)
{
    put_name(b, sv->instance);
    put16(b, T_QTYPE_SRV);
    put16(b, 0x8001);         /* IN + cache flush */
    put32(b, TTL_HOST);
    size_t lp = b->len;
    put16(b, 0);
    put16(b, 0);              /* priority */
    put16(b, 0);              /* weight */
    put16(b, sv->port);
    put_name(b, server_name);
    put_len16(b, lp);
}

static void txt_add(buf_t *b, const char *k, const char *v)
{
    size_t kl = strlen(k), vl = strlen(v);
    size_t l = kl + 1 + vl;
    if (l > 255) l = 255;
    put8(b, (uint8_t)l);
    for (size_t i = 0; i < kl && i < l; i++) put8(b, (uint8_t)k[i]);
    if (l > kl) put8(b, '=');
    for (size_t i = 0; i + kl + 1 < l; i++) put8(b, (uint8_t)v[i]);
}

static int hexval(int c)
{
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

static size_t pct_decode(const char *src, size_t slen, uint8_t *dst, size_t dcap)
{
    size_t o = 0;
    for (size_t i = 0; i < slen && o < dcap; i++) {
        if (src[i] == '%' && i + 2 < slen) {
            int hi = hexval((unsigned char)src[i + 1]);
            int lo = hexval((unsigned char)src[i + 2]);
            if (hi >= 0 && lo >= 0) {
                dst[o++] = (uint8_t)((hi << 4) | lo);
                i += 2;
                continue;
            }
        }
        dst[o++] = (uint8_t)src[i];
    }
    return o;
}

static void txt_add_generic(buf_t *b, const char *txt)
{
    const char *p = txt;
    while (*p) {
        const char *amp = strchr(p, '&');
        size_t segl = amp ? (size_t)(amp - p) : strlen(p);
        const char *eq = memchr(p, '=', segl);
        uint8_t k[256], v[256];
        size_t kl, vl = 0, emit, w = 0;
        int has_eq = eq != NULL;

        if (has_eq) {
            kl = pct_decode(p, (size_t)(eq - p), k, sizeof(k));
            vl = pct_decode(eq + 1, segl - (size_t)(eq - p) - 1, v, sizeof(v));
            emit = kl + 1 + vl;
        } else {
            kl = pct_decode(p, segl, k, sizeof(k));
            emit = kl;
        }
        if (emit > 255) emit = 255;
        if (emit > 0) {
            put8(b, (uint8_t)emit);
            for (size_t i = 0; i < kl && w < emit; i++, w++) put8(b, k[i]);
            if (has_eq && w < emit) { put8(b, '='); w++; }
            for (size_t i = 0; i < vl && w < emit; i++, w++) put8(b, v[i]);
        }
        if (!amp) break;
        p = amp + 1;
    }
}

static void rr_txt(buf_t *b, const service_t *sv)
{
    put_name(b, sv->instance);
    put16(b, T_QTYPE_TXT);
    put16(b, 0x8001);
    put32(b, TTL_OTHER);
    size_t lp = b->len;
    put16(b, 0);
    if (sv->generic) {
        txt_add_generic(b, sv->txt);
    } else {
        txt_add(b, "md", sv->md);
        txt_add(b, "pv", "1.1");
        txt_add(b, "id", sv->id);
        txt_add(b, "c#", sv->c);
        txt_add(b, "s#", sv->s);
        txt_add(b, "ff", sv->ff);
        txt_add(b, "ci", sv->ci);
        txt_add(b, "sf", sv->sf);
        txt_add(b, "sh", sv->sh);
    }
    put_len16(b, lp);
}

static void rr_a(buf_t *b)
{
    struct in_addr a;
    put_name(b, server_name);
    put16(b, T_QTYPE_A);
    put16(b, 0x8001);
    put32(b, TTL_HOST);
    put16(b, 4);
    if (!inet_aton(lan_ip, &a)) { memset(&a, 0, sizeof(a)); }
    uint8_t *p = (uint8_t *)&a.s_addr;
    put8(b, p[0]); put8(b, p[1]); put8(b, p[2]); put8(b, p[3]);
}

/* ---------------- packet assembly ---------------- */
#define BODY_CAP 16384
#define PKT_CAP  (BODY_CAP + 12)

static size_t finish_packet(uint8_t *out, size_t cap, buf_t *b, int an, int ar)
{
    if (b->ovf || 12 + b->len > cap) return 0;
    out[0] = 0; out[1] = 0;
    out[2] = 0x84; out[3] = 0x00;           /* QR + AA */
    out[4] = 0; out[5] = 0;                 /* QDCOUNT */
    out[6] = (uint8_t)(an >> 8); out[7] = (uint8_t)(an & 0xff);
    out[8] = 0; out[9] = 0;                 /* NSCOUNT */
    out[10] = (uint8_t)(ar >> 8); out[11] = (uint8_t)(ar & 0xff);
    memcpy(out + 12, b->p, b->len);
    return 12 + b->len;
}

static size_t build_announce(uint8_t *out, size_t cap)
{
    static uint8_t body[BODY_CAP];
    buf_t b = {body, 0, sizeof(body), 0};
    int an = 0;
    for (int i = 0; i < nservices; i++) { rr_ptr(&b, &services[i]); an++; }
    for (int i = 0; i < nservices; i++) { rr_srv(&b, &services[i]); an++; }
    for (int i = 0; i < nservices; i++) { rr_txt(&b, &services[i]); an++; }
    rr_a(&b); an++;
    return finish_packet(out, cap, &b, an, 0);
}

/* all instances of one type: PTR answers + SRV/TXT/A additionals */
static size_t build_type(uint8_t *out, size_t cap, const char *type)
{
    static uint8_t body[BODY_CAP];
    buf_t b = {body, 0, sizeof(body), 0};
    int an = 0, ar = 0;
    for (int i = 0; i < nservices; i++) {
        if (strcasecmp(services[i].type, type) == 0) { rr_ptr(&b, &services[i]); an++; }
    }
    for (int i = 0; i < nservices; i++) {
        if (strcasecmp(services[i].type, type) != 0) continue;
        rr_srv(&b, &services[i]); ar++;
        rr_txt(&b, &services[i]); ar++;
    }
    rr_a(&b); ar++;
    return finish_packet(out, cap, &b, an, ar);
}

static size_t build_instance(uint8_t *out, size_t cap, int idx, int want_srv, int want_txt)
{
    static uint8_t body[BODY_CAP];
    buf_t b = {body, 0, sizeof(body), 0};
    int an = 0, ar = 0;
    if (want_srv) { rr_srv(&b, &services[idx]); an++; }
    if (want_txt) { rr_txt(&b, &services[idx]); an++; }
    rr_a(&b); ar++;
    return finish_packet(out, cap, &b, an, ar);
}

static size_t build_a_only(uint8_t *out, size_t cap)
{
    static uint8_t body[BODY_CAP];
    buf_t b = {body, 0, sizeof(body), 0};
    rr_a(&b);
    return finish_packet(out, cap, &b, 1, 0);
}

/* _services._dns-sd._udp.local. PTR -> one PTR per advertised type */
static size_t build_service_types(uint8_t *out, size_t cap)
{
    static uint8_t body[BODY_CAP];
    buf_t b = {body, 0, sizeof(body), 0};
    int an = 0;
    for (int i = 0; i < nservices; i++) {
        int dup = 0;
        for (int j = 0; j < i; j++) {
            if (strcasecmp(services[j].type, services[i].type) == 0) { dup = 1; break; }
        }
        if (dup) continue;
        put_name(&b, "_services._dns-sd._udp.local.");
        put16(&b, T_QTYPE_PTR);
        put16(&b, 1);
        put32(&b, TTL_OTHER);
        size_t lp = b.len;
        put16(&b, 0);
        put_name(&b, services[i].type);
        put_len16(&b, lp);
        an++;
    }
    return finish_packet(out, cap, &b, an, 0);
}

/* ---------------- query parsing ---------------- */
static int get_name(const uint8_t *pkt, size_t len, size_t *off, char *out, size_t outsz)
{
    size_t o = *off, outlen = 0, first_end = 0;
    int jumped = 0, hops = 0;

    while (o < len) {
        uint8_t l = pkt[o];
        if ((l & 0xc0) == 0xc0) {
            if (o + 1 >= len) return 0;
            size_t ptr = ((size_t)(l & 0x3f) << 8) | pkt[o + 1];
            if (!jumped) { first_end = o + 2; jumped = 1; }
            if (ptr >= len || ++hops > 20) return 0;
            o = ptr;
            continue;
        }
        if (l == 0) { o++; break; }
        if (o + 1 + l > len) return 0;
        if (outlen + l + 1 >= outsz) return 0;
        for (size_t i = 0; i < l; i++) {
            char c = (char)pkt[o + 1 + i];
            out[outlen++] = (char)((c >= 'A' && c <= 'Z') ? c + 32 : c);
        }
        out[outlen++] = '.';
        o += 1 + l;
    }
    out[outlen] = 0;
    *off = jumped ? first_end : o;
    return 1;
}

static int find_instance(const char *name)
{
    for (int i = 0; i < nservices; i++) {
        if (strcasecmp(name, services[i].instance) == 0) return i;
    }
    return -1;
}

static int have_type(const char *name)
{
    for (int i = 0; i < nservices; i++) {
        if (strcasecmp(name, services[i].type) == 0) return 1;
    }
    return 0;
}

static int sock_fd = -1;
static struct sockaddr_in mdns_group;

static void send_packet(const uint8_t *pkt, size_t n, const struct sockaddr_in *dst)
{
    if (sendto(sock_fd, pkt, n, 0, (const struct sockaddr *)dst, sizeof(*dst)) < 0) {
        /* ignore */
    }
}

static void announce(void)
{
    static uint8_t pkt[PKT_CAP];
    size_t n = build_announce(pkt, sizeof(pkt));
    if (n) send_packet(pkt, n, &mdns_group);
    if (debug) fprintf(stderr, "[announce] %zu bytes, %d services\n", n, nservices);
}

static void handle_query(const uint8_t *pkt, size_t len, const struct sockaddr_in *src)
{
    if (len < 12) return;
    if (pkt[2] & 0x80) return;              /* response, ignore */

    int qd = (pkt[4] << 8) | pkt[5];
    size_t off = 12;

    for (int i = 0; i < qd; i++) {
        char name[256];
        if (!get_name(pkt, len, &off, name, sizeof(name))) return;
        if (off + 4 > len) return;
        uint16_t qtype = (uint16_t)((pkt[off] << 8) | pkt[off + 1]);
        off += 4;

        static uint8_t out[PKT_CAP];
        size_t n = 0;
        int idx = find_instance(name);

        if (strcasecmp(name, "_services._dns-sd._udp.local.") == 0 &&
            (qtype == T_QTYPE_PTR || qtype == T_QTYPE_ANY)) {
            n = build_service_types(out, sizeof(out));
        } else if (have_type(name) && (qtype == T_QTYPE_PTR || qtype == T_QTYPE_ANY)) {
            n = build_type(out, sizeof(out), name);
        } else if (idx >= 0 && (qtype == T_QTYPE_SRV || qtype == T_QTYPE_TXT || qtype == T_QTYPE_ANY)) {
            int want_srv = (qtype == T_QTYPE_SRV || qtype == T_QTYPE_ANY);
            int want_txt = (qtype == T_QTYPE_TXT || qtype == T_QTYPE_ANY);
            n = build_instance(out, sizeof(out), idx, want_srv, want_txt);
        } else if (strcasecmp(name, server_name) == 0 &&
                   (qtype == T_QTYPE_A || qtype == T_QTYPE_ANY)) {
            n = build_a_only(out, sizeof(out));
        }

        if (debug) {
            fprintf(stderr, "[query] name=%s qtype=%u -> %s\n", name, qtype,
                    n ? "answer" : "ignored");
        }

        if (n) {
            send_packet(out, n, src);          /* unicast to querier */
            send_packet(out, n, &mdns_group);  /* and multicast */
        }
    }
}

static volatile sig_atomic_t stop_flag = 0;
static void on_signal(int s) { (void)s; stop_flag = 1; }

/* ---------------- service table ---------------- */
static void trim(char *s)
{
    size_t n = strlen(s);
    while (n > 0 && (s[n - 1] == '\n' || s[n - 1] == '\r' ||
                     s[n - 1] == ' '  || s[n - 1] == '\t')) {
        s[--n] = 0;
    }
}

static char *ltrim(char *s)
{
    while (*s == ' ' || *s == '\t') s++;
    return s;
}

static int copy_field(char *dst, size_t dstsz, const char *src)
{
    size_t l = strlen(src);
    if (l >= dstsz) return 0;
    memcpy(dst, src, l + 1);
    return 1;
}

/* 11 fields: type|instance|port|md|id|c#|s#|ff|ci|sf|sh
 *  4 fields: type|instance|port|txt */
static int parse_service(char *line, service_t *sv, char *err, size_t errsz)
{
    char *f[16];
    int nf = 0;
    char *p = line;

    for (;;) {
        if (nf >= 16) { snprintf(err, errsz, "too many fields"); return 0; }
        f[nf++] = p;
        char *bar = strchr(p, '|');
        if (!bar) break;
        *bar = '\0';
        p = bar + 1;
    }
    if (nf != 11 && nf != 4) {
        snprintf(err, errsz, "expected 11 or 4 fields, got %d", nf);
        return 0;
    }

    memset(sv, 0, sizeof(*sv));
    if (!copy_field(sv->type, sizeof(sv->type), f[0]) ||
        !copy_field(sv->instance, sizeof(sv->instance), f[1])) {
        snprintf(err, errsz, "field too long");
        return 0;
    }
    if (nf == 4) {
        if (!copy_field(sv->txt, sizeof(sv->txt), f[3])) {
            snprintf(err, errsz, "txt too long");
            return 0;
        }
        sv->generic = 1;
    } else {
        if (!copy_field(sv->md, sizeof(sv->md), f[3]) ||
            !copy_field(sv->id, sizeof(sv->id), f[4]) ||
            !copy_field(sv->c, sizeof(sv->c), f[5]) ||
            !copy_field(sv->s, sizeof(sv->s), f[6]) ||
            !copy_field(sv->ff, sizeof(sv->ff), f[7]) ||
            !copy_field(sv->ci, sizeof(sv->ci), f[8]) ||
            !copy_field(sv->sf, sizeof(sv->sf), f[9]) ||
            !copy_field(sv->sh, sizeof(sv->sh), f[10])) {
            snprintf(err, errsz, "field too long");
            return 0;
        }
    }

    char *endp = NULL;
    long port = strtol(f[2], &endp, 10);
    if (!endp || *endp != '\0' || port < 1 || port > 65535) {
        snprintf(err, errsz, "bad port '%s'", f[2]);
        return 0;
    }
    sv->port = (uint16_t)port;

    if (sv->type[0] == 0 || sv->type[strlen(sv->type) - 1] != '.') {
        snprintf(err, errsz, "type must end with '.'");
        return 0;
    }
    if (sv->instance[0] == 0 || sv->instance[strlen(sv->instance) - 1] != '.') {
        snprintf(err, errsz, "instance must end with '.'");
        return 0;
    }
    return 1;
}

static int load_table(const char *path, int *errors)
{
    FILE *fp = fopen(path, "r");
    if (!fp) return -1;

    char line[MAX_LINE + 2];
    int lineno = 0;
    nservices = 0;
    *errors = 0;

    while (fgets(line, sizeof(line), fp)) {
        lineno++;
        size_t l = strlen(line);
        if (l > MAX_LINE) {
            fprintf(stderr, "%s:%d: line too long (%zu > %d)\n", path, lineno, l, MAX_LINE);
            (*errors)++;
            continue;
        }
        trim(line);
        char *s = ltrim(line);
        if (*s == '\0' || *s == '#') continue;

        if (nservices >= MAX_SERVICES) {
            fprintf(stderr, "%s:%d: more than %d services, ignoring rest\n",
                    path, lineno, MAX_SERVICES);
            (*errors)++;
            break;
        }

        char err[128] = "";
        if (!parse_service(s, &services[nservices], err, sizeof(err))) {
            fprintf(stderr, "%s:%d: %s\n", path, lineno, err);
            (*errors)++;
            continue;
        }
        nservices++;
    }
    fclose(fp);
    return nservices;
}

static void load_builtin(void)
{
    nservices = N_BUILTIN;
    for (int i = 0; i < N_BUILTIN; i++) services[i] = builtin_services[i];
}

static void usage(const char *argv0)
{
    fprintf(stderr,
            "usage: %s [-c services.txt] [-i ip] [-s server.local.] [-p port] [-d] [-C]\n",
            argv0);
}

int main(int argc, char **argv)
{
    const char *table = NULL;
    int check_only = 0;
    int opt;

    while ((opt = getopt(argc, argv, "c:i:s:p:dCh")) != -1) {
        switch (opt) {
            case 'c': table = optarg; break;
            case 'i': snprintf(lan_ip, sizeof(lan_ip), "%s", optarg); break;
            case 's': snprintf(server_name, sizeof(server_name), "%s", optarg); break;
            case 'p': mdns_port = atoi(optarg); break;
            case 'd': debug = 1; break;
            case 'C': check_only = 1; break;
            case 'h': usage(argv[0]); return 0;
            default:  usage(argv[0]); return 2;
        }
    }
    if (mdns_port < 1 || mdns_port > 65535) {
        fprintf(stderr, "bad port\n");
        return 2;
    }

    int errors = 0;
    char defpath[512];
    const char *src = "builtin";

    if (table) {
        if (load_table(table, &errors) < 0) {
            fprintf(stderr, "cannot open %s: %s\n", table, strerror(errno));
            return 2;
        }
        src = table;
    } else {
        const char *home = getenv("HOME");
        snprintf(defpath, sizeof(defpath), "%s%s", home ? home : "", DEFAULT_TABLE);
        if (load_table(defpath, &errors) >= 0) {
            src = defpath;
        } else {
            load_builtin();
        }
    }

    if (nservices == 0) {
        fprintf(stderr, "no services to advertise (%s)\n", src);
        return 1;
    }

    if (check_only) {
        printf("source=%s services=%d errors=%d ip=%s server=%s port=%d\n",
               src, nservices, errors, lan_ip, server_name, mdns_port);
        for (int i = 0; i < nservices; i++) {
            printf("[%d] type=%s instance=%s port=%u md=%s id=%s c#=%s s#=%s ff=%s ci=%s sf=%s sh=%s\n",
                   i, services[i].type, services[i].instance, services[i].port,
                   services[i].md, services[i].id, services[i].c, services[i].s,
                   services[i].ff, services[i].ci, services[i].sf, services[i].sh);
        }
        return errors ? 1 : 0;
    }
    if (errors) {
        fprintf(stderr, "service table has %d problem(s); refusing to start\n", errors);
        return 1;
    }

    signal(SIGTERM, on_signal);
    signal(SIGINT, on_signal);
    signal(SIGPIPE, SIG_IGN);

    sock_fd = socket(AF_INET, SOCK_DGRAM, 0);
    if (sock_fd < 0) { perror("socket"); return 1; }

    int one = 1;
    setsockopt(sock_fd, SOL_SOCKET, SO_REUSEADDR, &one, sizeof(one));

    struct in_addr lan;
    if (!inet_aton(lan_ip, &lan)) { fprintf(stderr, "bad LAN IP '%s'\n", lan_ip); return 1; }

    struct sockaddr_in bind_addr;
    memset(&bind_addr, 0, sizeof(bind_addr));
    bind_addr.sin_family = AF_INET;
    bind_addr.sin_addr.s_addr = htonl(INADDR_ANY);
    bind_addr.sin_port = htons((uint16_t)mdns_port);
    if (bind(sock_fd, (struct sockaddr *)&bind_addr, sizeof(bind_addr)) < 0) {
        perror("bind");
        return 1;
    }

    struct ip_mreq mreq;
    memset(&mreq, 0, sizeof(mreq));
    mreq.imr_multiaddr.s_addr = inet_addr(MDNS_ADDR);
    mreq.imr_interface = lan;
    if (setsockopt(sock_fd, IPPROTO_IP, IP_ADD_MEMBERSHIP, &mreq, sizeof(mreq)) < 0)
        perror("IP_ADD_MEMBERSHIP");

    setsockopt(sock_fd, IPPROTO_IP, IP_MULTICAST_IF, &lan, sizeof(lan));
    unsigned char ttl = 255;
    setsockopt(sock_fd, IPPROTO_IP, IP_MULTICAST_TTL, &ttl, sizeof(ttl));
    unsigned char loop = 0;
    setsockopt(sock_fd, IPPROTO_IP, IP_MULTICAST_LOOP, &loop, sizeof(loop));

    memset(&mdns_group, 0, sizeof(mdns_group));
    mdns_group.sin_family = AF_INET;
    mdns_group.sin_addr.s_addr = inet_addr(MDNS_ADDR);
    mdns_group.sin_port = htons((uint16_t)mdns_port);

    printf("hk_mdns: listening on %s:%d, advertising %d service(s) from %s\n",
           lan_ip, mdns_port, nservices, src);
    fflush(stdout);
    announce();

    time_t last = time(NULL);

    while (!stop_flag) {
        fd_set rfds;
        FD_ZERO(&rfds);
        FD_SET(sock_fd, &rfds);
        struct timeval tv = {5, 0};
        int r = select(sock_fd + 1, &rfds, NULL, NULL, &tv);
        if (r > 0 && FD_ISSET(sock_fd, &rfds)) {
            uint8_t pkt[4096];
            struct sockaddr_in src;
            socklen_t sl = sizeof(src);
            ssize_t n = recvfrom(sock_fd, pkt, sizeof(pkt), 0,
                                 (struct sockaddr *)&src, &sl);
            if (n > 0) handle_query(pkt, (size_t)n, &src);
        }
        time_t now = time(NULL);
        if (now - last >= 60) {
            announce();
            last = now;
        }
    }

    close(sock_fd);
    return 0;
}
