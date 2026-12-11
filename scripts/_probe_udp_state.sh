#!/data/data/com.termux/files/usr/bin/bash
# 只读探针：/proc/net/udp{,6} 的状态列取值
export PATH="/data/data/com.termux/files/usr/bin:/system/bin:$PATH"
echo "=== /proc/net/udp 前 4 行 ==="
head -4 /proc/net/udp
echo
echo "=== /proc/net/udp6 前 3 行 ==="
head -3 /proc/net/udp6
echo
echo "=== 状态列分布（udp） ==="
awk 'NR>1{print $4}' /proc/net/udp | sort | uniq -c
echo "=== 状态列分布（udp6） ==="
awk 'NR>1{print $4}' /proc/net/udp6 | sort | uniq -c
echo "=== 状态列分布（tcp/tcp6） ==="
awk 'NR>1{print $4}' /proc/net/tcp /proc/net/tcp6 | sort | uniq -c
echo
echo "=== netstat -lun 的端口 vs st=07 的端口 ==="
echo "netstat: $(timeout 5 netstat -lun 2>/dev/null | awk 'NR>2{print $4}' | sed 's/.*://' | grep -E '^[0-9]+$' | sort -un | tr '\n' ' ')"
echo "st=07  : $(awk 'NR>1 && $4=="07"{split($2,a,":"); print a[length(a)]}' /proc/net/udp /proc/net/udp6 2>/dev/null | sort -u | tr '\n' ' ')"
