#!/data/data/com.termux/files/usr/bin/bash
# 只读探测：手机上有哪些工具可用（给 haosctl 实现用）
export HOME=/data/data/com.termux/files/home
export PREFIX=/data/data/com.termux/files/usr
export PATH="$PREFIX/bin:/system/bin:/system/xbin:$PATH"
cd "$HOME/haos" || exit 1

echo "=== id / uname ==="
id
uname -a
echo
echo "=== tools ==="
for t in ss netstat toybox busybox curl wget jq python3 tmux clang gcc make mtype mcopy mdir qemu-system-aarch64 qemu-img pidof pgrep pkill stat du df awk sed grep tail head base64 setsid nohup termux-wake-lock ip iptables su; do
  p=$(command -v "$t" 2>/dev/null)
  printf '%-24s %s\n' "$t" "${p:-MISSING}"
done
echo
echo "=== toybox applets (subset) ==="
toybox 2>/dev/null | tr ' ' '\n' | grep -E '^(netstat|ss|stat|df|du|awk|sed|grep|tail|head|base64|setsid|nohup|pidof|pgrep)$' | tr '\n' ' '
echo
echo
echo "=== listening ports (fallback /proc/net/tcp) ==="
awk 'NR>1 && $4=="0A" {split($2,a,":"); printf "%d ", strtonum("0x" a[2])} END{print ""}' /proc/net/tcp 2>/dev/null
echo "--- /proc/net/tcp6 ---"
awk 'NR>1 && $4=="0A" {split($2,a,":"); printf "%d ", strtonum("0x" a[2])} END{print ""}' /proc/net/tcp6 2>/dev/null
echo
echo "=== qemu / mdns / sshd ==="
pgrep -af qemu-system-aarch64 | cut -c1-100
pgrep -af hk_mdns
pidof sshd
echo
echo "=== haos dir ==="
ls -la "$HOME/haos" | head -40
echo
echo "=== tmux ==="
tmux ls 2>&1
