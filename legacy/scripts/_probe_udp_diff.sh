#!/data/data/com.termux/files/usr/bin/bash
# 只读：定位 UDP 监听集合差异
export PATH="/data/data/com.termux/files/usr/bin:/system/bin:$PATH"
T=/data/local/tmp

timeout 5 netstat -lun 2>/dev/null | awk 'NR>2{print $4}' | sed 's/.*://' | grep -E '^[0-9]+$' | sort -un > "$T/_ns_udp.txt"

awk '
  function hex2dec(s,   i, c, v, n) {
    n = 0
    for (i = 1; i <= length(s); i++) {
      c = tolower(substr(s, i, 1))
      v = index("0123456789abcdef", c) - 1
      if (v < 0) return -1
      n = n * 16 + v
    }
    return n
  }
  NR > 1 && $4 == "07" {
    k = split($2, a, ":")
    p = hex2dec(a[k])
    if (p >= 0) print p
  }' /proc/net/udp /proc/net/udp6 2>/dev/null | sort -un > "$T/_pr_udp.txt"

echo "netstat count: $(wc -l < "$T/_ns_udp.txt")"
echo "/proc   count: $(wc -l < "$T/_pr_udp.txt")"
echo "--- 只在 netstat ---"
comm -23 "$T/_ns_udp.txt" "$T/_pr_udp.txt" | tr '\n' ' '; echo
echo "--- 只在 /proc ---"
comm -13 "$T/_ns_udp.txt" "$T/_pr_udp.txt" | tr '\n' ' '; echo
echo
echo "--- netstat -lun 原始行（前 6 行 + udp6 行） ---"
timeout 5 netstat -lun 2>/dev/null | head -6
echo "--- netstat 里 udp6 行数 ---"
timeout 5 netstat -lun 2>/dev/null | grep -c '^udp6'
echo "--- /proc/net/udp6 st=07 的行 ---"
awk 'NR>1 && $4=="07"{print}' /proc/net/udp6 | head -6
rm -f "$T/_ns_udp.txt" "$T/_pr_udp.txt"
