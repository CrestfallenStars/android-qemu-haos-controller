#!/data/data/com.termux/files/usr/bin/bash
# 用「管道串口」启动干净镜像（可交互）。
# 用法：_launch_fresh.sh ["<cmdline.txt 内容>"] ["<accel>"] ["<icount>"]
#   accel  默认 tcg,thread=multi,tb-size=512
#   icount 默认空（不加）；例：shift=3  →  guest 时间只随指令数推进
set -u
cd ~/haos || exit 1
W=~/haos/work
mkdir -p "$W"
IMG=haos_fresh.img
LOG=serial_fresh.log
PIPE=$W/ser
ACCEL=${2:-tcg,thread=multi,tb-size=512}
ICNT=${3:-}

echo "=== 0) 确保没有旧实例 ==="
tmux kill-session -t haos 2>/dev/null
if pgrep -f qemu-system-aarch64 >/dev/null; then
  pkill -f qemu-system-aarch64; sleep 3
  if pgrep -f qemu-system-aarch64 >/dev/null; then pkill -9 -f qemu-system-aarch64; sleep 2; fi
fi
if pgrep -f qemu-system-aarch64 >/dev/null; then echo "!! QEMU 仍在运行，放弃"; exit 1; fi
echo "  ok"
echo "  MemAvailable: $(awk '/MemAvailable/{print int($2/1024)" MB"}' /proc/meminfo)"

if [ $# -ge 1 ] && [ -n "$1" ]; then
  echo
  echo "=== 1) 写 cmdline.txt + 原地重置 A_TRY ==="
  printf '%s\n' "$1" > "$W/cmdline_new.txt"
  mcopy -o -i "$IMG@@1048576" "$W/cmdline_new.txt" ::/cmdline.txt
  echo "  cmdline.txt: $(mtype -i "$IMG@@1048576" ::/cmdline.txt)"
  python3 - <<'PY'
import os, re, subprocess
img = os.path.expanduser('~/haos/haos_fresh.img')
w   = os.path.expanduser('~/haos/work')
subprocess.run(['mcopy','-o','-i',img+'@@1048576','::/EFI/BOOT/grubenv', w+'/grubenv_cur.bin'], check=True)
blk = open(w+'/grubenv_cur.bin','rb').read()
m = re.search(rb'A_TRY=(\d)', blk)
cur = m.group(1).decode() if m else '?'
print('  当前 A_TRY =', cur)
if cur == '0':
    raise SystemExit('  已是 0，无需改')
new = blk[:m.start(1)] + b'0' + blk[m.end(1):]
LIMIT = 34*1024*1024
f = open(img,'r+b')
pos, overlap, found = 0, b'', []
while pos < LIMIT:
    f.seek(pos)
    data = overlap + f.read(8*1024*1024)
    i = data.find(blk)
    while i != -1:
        found.append(pos - len(overlap) + i)
        i = data.find(blk, i+1)
    overlap = data[-1024:]
    pos += 8*1024*1024
if len(found) != 1:
    raise SystemExit('  !! 整块匹配不唯一: %r，放弃' % found)
f.seek(found[0]); f.write(new); f.flush(); os.fsync(f.fileno()); f.close()
print('  已原地写入 A_TRY=0 @', found[0])
PY
  echo "  grubenv: $(mtype -i "$IMG@@1048576" ::/EFI/BOOT/grubenv | tr -d '#' | grep -E 'A_TRY|A_OK|MACHINE_ID' | tr '\n' ' ')"
fi

echo
echo "=== 2) 准备管道 + 启动 ==="
echo "  accel=$ACCEL  icount=${ICNT:-（无）}"
rm -f "$PIPE.in" "$PIPE.out"
mkfifo "$PIPE.in" "$PIPE.out"

cat > "$W/_qemu_fresh.sh" <<'EOF'
#!/data/data/com.termux/files/usr/bin/bash
set -u
cd ~/haos || exit 1
W=~/haos/work
IMG=haos_fresh.img
LOG=serial_fresh.log
PIPE=$W/ser
: > "$LOG"

termux-wake-lock 2>/dev/null && echo "[wake-lock] ok" >> "$LOG"
su -c "dumpsys deviceidle disable" >/dev/null 2>&1 && echo "[deviceidle] disabled" >> "$LOG"
su -c "sync; echo 3 > /proc/sys/vm/drop_caches" >/dev/null 2>&1 && echo "[cache] dropped" >> "$LOG"
echo "[qemu] start $(date '+%F %T') img=$IMG" >> "$LOG"
echo "[qemu] cmdline.txt: $(mtype -i "$IMG@@1048576" ::/cmdline.txt 2>/dev/null)" >> "$LOG"
echo "[qemu] accel=$ACCEL icount=${ICNT:-none}" >> "$LOG"

cat "$PIPE.out" >> "$LOG" 2>&1 &
PUMP=$!

set -- -M virt,gic-version=2 -accel "$ACCEL" -cpu cortex-a76 -smp 1 -m 2048
[ -n "${ICNT:-}" ] && set -- "$@" -icount "$ICNT"
set -- "$@" \
  -drive if=pflash,format=raw,readonly=on,file=efi_code.img \
  -drive if=pflash,format=raw,file=efi_vars.img \
  -drive file="$IMG",format=raw,if=none,id=hd0,cache=writeback,discard=unmap \
  -device virtio-blk-pci,drive=hd0,bootindex=0 \
  -device virtio-rng-pci \
  -netdev user,id=net0,hostfwd=tcp::8123-:8123,hostfwd=tcp::8124-:80,hostfwd=tcp::21064-:21064,hostfwd=tcp::21065-:21065,hostfwd=tcp::4357-:4357,hostfwd=tcp::1883-:1883 \
  -device virtio-net-pci,netdev=net0,romfile="" \
  -chardev pipe,id=ser0,path="$PIPE" \
  -serial chardev:ser0 \
  -display none \
  -monitor tcp:127.0.0.1:4444,server,nowait

qemu-system-aarch64 "$@" >> "$LOG" 2>&1 &
QPID=$!
echo "[qemu] pid=$QPID" >> "$LOG"
sleep 2
su -c "echo -1000 > /proc/$QPID/oom_score_adj" 2>/dev/null && echo "[oom] -1000 on $QPID" >> "$LOG"
wait $QPID
echo "[qemu] exited rc=$? $(date '+%F %T')" >> "$LOG"
kill $PUMP 2>/dev/null
EOF

cat > "$W/_mon_loop.sh" <<'EOF'
#!/data/data/com.termux/files/usr/bin/bash
cd ~/haos || exit 1
while true; do
  P=$(pgrep -f qemu-system-aarch64 | head -1)
  S=$(stat -c %s serial_fresh.log 2>/dev/null || echo 0)
  TS=$(tail -c 3000 serial_fresh.log 2>/dev/null | tr -d '\000' | grep -oE '\[ *[0-9]+\.[0-9]+\]' | tail -1 | tr -d '[] ')
  IMG=$(du -m haos_fresh.img 2>/dev/null | cut -f1)
  M=$(awk '/MemAvailable/{print int($2/1024)}' /proc/meminfo)
  if [ -n "$P" ]; then
    echo "$(date +%H:%M:%S) pid=$P log=$S guest_ts=$TS imgMB=$IMG memAvailMB=$M"
  else
    echo "$(date +%H:%M:%S) QEMU_EXITED log=$S guest_ts=$TS imgMB=$IMG memAvailMB=$M"
  fi >> monitor_fresh.log
  sleep 30
done
EOF

tmux kill-session -t mon 2>/dev/null
tmux new-session -d -s haos "ACCEL='$ACCEL' ICNT='$ICNT' bash $W/_qemu_fresh.sh"
tmux new-session -d -s mon  "bash $W/_mon_loop.sh"
sleep 4
tmux ls
echo "qemu: $(pgrep -af qemu-system-aarch64 | head -1 | cut -c1-110)"
echo "log: $(stat -c %s "$LOG" 2>/dev/null) 字节"
