#!/data/data/com.termux/files/usr/bin/bash
# 给宿主加 swap 并保护关键进程，缓解 LMKD 杀 Termux
set -u
echo "== before =="
free -m
df -h /data | tail -1

SWAP=/data/local/tmp/swapfile
if grep -q "$SWAP" /proc/swaps 2>/dev/null; then
  echo "swap already active: $SWAP"
else
  if [ ! -f "$SWAP" ]; then
    echo "creating 2G swapfile (dd)..."
    dd if=/dev/zero of="$SWAP" bs=1M count=2048 2>/dev/null
    chmod 600 "$SWAP"
    mkswap "$SWAP" >/dev/null
  fi
  swapon "$SWAP" && echo "swapon ok"
fi

echo "== after =="
free -m
cat /proc/swaps

for name in com.termux sshd; do
  for p in $(pidof "$name" 2>/dev/null); do
    echo -1000 > "/proc/$p/oom_score_adj" 2>/dev/null && echo "protected $name pid=$p adj=$(cat /proc/$p/oom_score_adj)"
  done
done
echo "== df =="
df -h /data | tail -1
