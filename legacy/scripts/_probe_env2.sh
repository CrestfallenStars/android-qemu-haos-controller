#!/data/data/com.termux/files/usr/bin/bash
# 只读探测 2：haosctl status 需要的各个数据源的确切格式
export HOME=/data/data/com.termux/files/home
export PREFIX=/data/data/com.termux/files/usr
export PATH="$PREFIX/bin:/system/bin:/system/xbin:$PATH"
cd "$HOME/haos" || exit 1

echo "=== df -k /data (full) ==="
df -k /data
echo
echo "=== df -k /data | awk \$NF==/data ==="
df -k /data | awk '$NF=="/data"{print "avail_kb="$4}'
echo
echo "=== netstat -ltn ==="
netstat -ltn 2>&1 | head -20
echo
echo "=== ps (termux) ==="
ps -o pid=,etime=,rss=,pcpu=,comm= -p 6777 2>&1
ps -p 6777 2>&1 | head -5
echo
echo "=== /proc/6777/status ==="
grep -E '^(VmRSS|Threads|Name|State)' /proc/6777/status
echo
echo "=== elapsed via /proc/6777/stat + uptime ==="
awk '{print "starttime_ticks="$22}' /proc/6777/stat
awk '{print "uptime_sec="$1}' /proc/uptime
getconf CLK_TCK
echo
echo "=== hk_mdns rss ==="
grep -E '^(VmRSS|Name)' /proc/28537/status
cat /proc/28537/oom_score_adj
echo
echo "=== curl 8123 / 8124 ==="
curl -s -o /dev/null -w '8123=%{http_code}\n' --max-time 3 http://127.0.0.1:8123/
curl -s -o /dev/null -w '8124=%{http_code}\n' --max-time 3 http://127.0.0.1:8124/
echo
echo "=== du -m image (timing) ==="
time du -m haos_fresh.img
echo
echo "=== grubenv via mtype ==="
mtype -i "haos_fresh.img@@1048576" ::/EFI/BOOT/grubenv 2>&1 | tr -d '#' | grep -E 'A_TRY|A_OK|MACHINE_ID' | tr '\n' ' '
echo
echo "=== serial log ==="
stat -c %s serial_fresh.log
grep -ac 'Linux version' serial_fresh.log
grep -ac 'reboot: Restarting system' serial_fresh.log
echo
echo "=== meminfo ==="
grep -E '^(MemTotal|MemAvailable|SwapTotal|SwapFree)' /proc/meminfo
echo
echo "=== monitor cmdline ==="
tr '\0' ' ' < /proc/6777/cmdline; echo
echo
echo "=== work dir ==="
ls -la work | head -20
echo
echo "=== who owns 8123? (pid of listener) ==="
netstat -ltnp 2>/dev/null | grep -E ':(8123|21064|21065|4444|8022)' | head
