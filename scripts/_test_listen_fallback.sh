#!/data/data/com.termux/files/usr/bin/bash
# 只读验证：netstat 路径与 /proc 回退路径，对“我们关心的端口”判断是否一致
export HOME=/data/data/com.termux/files/home
export PREFIX=/data/data/com.termux/files/usr
export PATH="$PREFIX/bin:/system/bin:/system/xbin:$PATH"
export LD_LIBRARY_PATH="$PREFIX/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"

proc_set() {  # $1 = tcp|udp
  local proto=$1 sts=0A
  [ "$proto" = udp ] && sts="07 87"
  awk -v sts=" $sts " '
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
    NR > 1 && index(sts, " " $4 " ") > 0 {
      k = split($2, a, ":")
      p = hex2dec(a[k])
      if (p >= 0) print p
    }' "/proc/net/$proto" "/proc/net/${proto}6" 2>/dev/null | sort -un | tr '\n' ' '
}

PORTS="8123 8124 21064 21065 4357 1883 4444 8022 1080 5353 1 65535"
fail=0
for proto in tcp udp; do
  case "$proto" in tcp) flag=t ;; udp) flag=u ;; esac
  A=" $(timeout 5 netstat -l${flag}n 2>/dev/null | awk 'NR>2{print $4}' | sed 's/.*://' | grep -E '^[0-9]+$' | sort -un | tr '\n' ' ') "
  B=" $(proc_set "$proto") "
  echo "== $proto （netstat $(echo $A | wc -w) 个 / /proc $(echo $B | wc -w) 个） =="
  for p in $PORTS; do
    ina=0; inb=0
    case "$A" in *" $p "*) ina=1 ;; esac
    case "$B" in *" $p "*) inb=1 ;; esac
    if [ "$ina" = "$inb" ]; then
      printf '  %-6s netstat=%s /proc=%s  OK\n' "$p" "$ina" "$inb"
    else
      printf '  %-6s netstat=%s /proc=%s  MISMATCH\n' "$p" "$ina" "$inb"
      fail=$((fail+1))
    fi
  done
done
echo
echo "mismatch=$fail"
