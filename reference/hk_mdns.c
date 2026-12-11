/*
 * hk_mdns.c - minimal mDNS responder for two HomeKit bridges behind QEMU slirp.
 * No dependencies beyond libc. Advertises:
 *   HASS Bridge EXAMPLE1._hap._tcp.local.   -> 192.168.1.100:21064
 *   HASS Bridge EXAMPLE2._hap._tcp.local. -> 192.168.1.100:21065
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

#define LAN_IP "192.168.1.100"
#define SERVER_NAME "100000000000000000000000000000000-hap.local."
#define HAP_TYPE "_hap._tcp.local."
#define MDNS_ADDR "224.0.0.251"
#define MDNS_PORT 5353
#define TTL_HOST 120
#define TTL_OTHER 4500

typedef struct {
    const char *name;
    const char *md;
    const char *id;
    const char *c;
    const char *s;
    const char *ff;
    const char *ci;
    const char *sf;
    const char *sh;
    uint16_t port;
} bridge_t;

static const bridge_t bridges[2] = {
    {"HASS Bridge EXAMPLE1._hap._tcp.local.", "HASS Bridge", "AA:BB:CC:DD:EE:FF",
     "50", "1", "0", "2", "0", "EXAMPLE_TXT_1", 21064},
    {"HASS Bridge EXAMPLE2._hap._tcp.local.", "HASS Bridge EXAMPLE", "AA:BB:CC:DD:EE:FF",
     "14", "1", "0", "2", "0", "EXAMPLE_TXT_2", 21065},
};

typedef struct {
    uint8_t *p;
    size_t len;
    size_t cap;
} buf_t;

static void put8(buf_t *b, uint8_t v) { if (b->len < b->cap) b->p[b->len++] = v; }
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
    b->p[pos] = (uint8_t)(v >> 8);
    b->p[pos + 1] = (uint8_t)(v & 0xff);
}

static void rr_ptr(buf_t *b, const char *instance)
{
    put_name(b, HAP_TYPE);
    put16(b, 12);          /* PTR */
    put16(b, 1);           /* IN */
    put32(b, TTL_OTHER);
    size_t lp = b->len;
    put16(b, 0);
    put_name(b, instance);
    put_len16(b, lp);
}

static void rr_srv(buf_t *b, const bridge_t *br)
{
    put_name(b, br->name);
    put16(b, 33);          /* SRV */
    put16(b, 0x8001);      /* IN + cache flush */
    put32(b, TTL_HOST);
    size_t lp = b->len;
    put16(b, 0);
    put16(b, 0);           /* priority */
    put16(b, 0);           /* weight */
    put16(b, br->port);
    put_name(b, SERVER_NAME);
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

static void rr_txt(buf_t *b, const bridge_t *br)
{
    put_name(b, br->name);
    put16(b, 16);          /* TXT */
    put16(b, 0x8001);
    put32(b, TTL_OTHER);
    size_t lp = b->len;
    put16(b, 0);
    txt_add(b, "md", br->md);
    txt_add(b, "pv", "1.1");
    txt_add(b, "id", br->id);
    txt_add(b, "c#", br->c);
    txt_add(b, "s#", br->s);
    txt_add(b, "ff", br->ff);
    txt_add(b, "ci", br->ci);
    txt_add(b, "sf", br->sf);
    txt_add(b, "sh", br->sh);
    put_len16(b, lp);
}

static void rr_a(buf_t *b)
{
    put_name(b, SERVER_NAME);
    put16(b, 1);           /* A */
    put16(b, 0x8001);
    put32(b, TTL_HOST);
    put16(b, 4);
    struct in_addr a;
    inet_aton(LAN_IP, &a);
    uint8_t *p = (uint8_t *)&a.s_addr;
    put8(b, p[0]); put8(b, p[1]); put8(b, p[2]); put8(b, p[3]);
}

enum { K_ANNOUNCE, K_PTR, K_SRV, K_TXT, K_A };

static size_t build_packet(uint8_t *out, size_t cap, int kind, int idx)
{
    uint8_t body[2048];
    buf_t b = {body, 0, sizeof(body)};
    int an = 0, ar = 0;

    if (kind == K_ANNOUNCE) {
        for (int i = 0; i < 2; i++) { rr_ptr(&b, bridges[i].name); an++; }
        for (int i = 0; i < 2; i++) { rr_srv(&b, &bridges[i]); an++; }
        for (int i = 0; i < 2; i++) { rr_txt(&b, &bridges[i]); an++; }
        rr_a(&b); an++;
    } else if (kind == K_PTR) {
        for (int i = 0; i < 2; i++) { rr_ptr(&b, bridges[i].name); an++; }
        for (int i = 0; i < 2; i++) {
            rr_srv(&b, &bridges[i]); ar++;
            rr_txt(&b, &bridges[i]); ar++;
        }
        rr_a(&b); ar++;
    } else if (kind == K_SRV) {
        rr_srv(&b, &bridges[idx]); an++;
        rr_a(&b); ar++;
    } else if (kind == K_TXT) {
        rr_txt(&b, &bridges[idx]); an++;
    } else {
        rr_a(&b); an++;
    }

    if (12 + b.len > cap) return 0;
    out[0] = 0; out[1] = 0;
    out[2] = 0x84; out[3] = 0x00;   /* QR + AA */
    out[4] = 0; out[5] = 0;         /* QDCOUNT */
    out[6] = (uint8_t)(an >> 8); out[7] = (uint8_t)(an & 0xff);
    out[8] = 0; out[9] = 0;         /* NSCOUNT */
    out[10] = (uint8_t)(ar >> 8); out[11] = (uint8_t)(ar & 0xff);
    memcpy(out + 12, b.p, b.len);
    return 12 + b.len;
}

/* Parse a (possibly compressed) DNS name into a lowercase dot-terminated string. */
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

static int find_bridge(const char *name)
{
    for (int i = 0; i < 2; i++) {
        if (strcasecmp(name, bridges[i].name) == 0) return i;
    }
    return -1;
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
    uint8_t pkt[2048];
    size_t n = build_packet(pkt, sizeof(pkt), K_ANNOUNCE, 0);
    if (n) send_packet(pkt, n, &mdns_group);
}

static void handle_query(const uint8_t *pkt, size_t len, const struct sockaddr_in *src)
{
    if (len < 12) return;
    if (pkt[2] & 0x80) return; /* response, ignore */

    int qd = (pkt[4] << 8) | pkt[5];
    size_t off = 12;

    for (int i = 0; i < qd; i++) {
        char name[256];
        if (!get_name(pkt, len, &off, name, sizeof(name))) return;
        if (off + 4 > len) return;
        uint16_t qtype = (uint16_t)((pkt[off] << 8) | pkt[off + 1]);
        off += 4;

        int idx = find_bridge(name);
        int kind = -1;

        if (strcasecmp(name, HAP_TYPE) == 0 && (qtype == 12 || qtype == 255)) {
            kind = K_PTR;
        } else if (idx >= 0 && (qtype == 33 || qtype == 255)) {
            kind = K_SRV;
        } else if (idx >= 0 && (qtype == 16 || qtype == 255)) {
            kind = K_TXT;
        } else if (strcasecmp(name, SERVER_NAME) == 0 && (qtype == 1 || qtype == 255)) {
            kind = K_A;
        }

        if (kind >= 0) {
            uint8_t out[2048];
            size_t n = build_packet(out, sizeof(out), kind, idx < 0 ? 0 : idx);
            if (n) {
                send_packet(out, n, src);          /* unicast to querier */
                send_packet(out, n, &mdns_group);  /* and multicast */
            }
        }
    }
}

static volatile sig_atomic_t stop_flag = 0;
static void on_signal(int s) { (void)s; stop_flag = 1; }

int main(void)
{
    signal(SIGTERM, on_signal);
    signal(SIGINT, on_signal);
    signal(SIGPIPE, SIG_IGN);

    sock_fd = socket(AF_INET, SOCK_DGRAM, 0);
    if (sock_fd < 0) { perror("socket"); return 1; }

    int one = 1;
    setsockopt(sock_fd, SOL_SOCKET, SO_REUSEADDR, &one, sizeof(one));

    struct in_addr lan;
    if (!inet_aton(LAN_IP, &lan)) { fprintf(stderr, "bad LAN_IP\n"); return 1; }

    struct sockaddr_in bind_addr;
    memset(&bind_addr, 0, sizeof(bind_addr));
    bind_addr.sin_family = AF_INET;
    bind_addr.sin_addr.s_addr = htonl(INADDR_ANY);
    bind_addr.sin_port = htons(MDNS_PORT);
    if (bind(sock_fd, (struct sockaddr *)&bind_addr, sizeof(bind_addr)) < 0) {
        perror("bind 5353"); return 1;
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
    mdns_group.sin_port = htons(MDNS_PORT);

    printf("hk_mdns: listening on %s:%d, advertising 2 bridges\n", LAN_IP, MDNS_PORT);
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
            ssize_t n = recvfrom(sock_fd, pkt, sizeof(pkt), 0, (struct sockaddr *)&src, &sl);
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
