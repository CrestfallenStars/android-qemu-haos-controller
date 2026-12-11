#!/data/data/com.termux/files/usr/bin/bash
# 通用启动模板：在 Termux 中运行 aarch64 HAOS（QEMU TCG）
# 用法：把本文件放到 ~/haos/start_haos.sh，按需修改 IMG/内存/端口。
# 详见 android-haos-app/TUTORIAL.md。
set -u
cd ~/haos || exit 1

IMG=haos.raw                 # qemu-img convert -O raw 生成的稀疏镜像
LOG=serial.log
PIPE=work/ser
MEM=2048                     # 4GB 宿主建议 2048；3GB 宿主可试 1536（风险更高）

termux-wake-lock 2>/dev/null || true
su -c "dumpsys deviceidle disable" >/dev/null 2>&1 || true
su -c "sync; echo 3 > /proc/sys/vm/drop_caches" >/dev/null 2>&1 || true

mkdir -p work
: > "$LOG"
rm -f "$PIPE.in" "$PIPE.out"
mkfifo "$PIPE.in" "$PIPE.out"
cat "$PIPE.out" >> "$LOG" &
PUMP=$!

qemu-system-aarch64 \
  -M virt,gic-version=2 \
  -accel tcg,thread=single,tb-size=512 \
  -cpu cortex-a76 -smp 1 -m "$MEM" \
  -icount shift=3 \
  -drive if=pflash,format=raw,readonly=on,file=efi_code.img \
  -drive if=pflash,format=raw,file=efi_vars.img \
  -drive file="$IMG",format=raw,if=none,id=hd0,cache=writeback,discard=unmap \
  -device virtio-blk-pci,drive=hd0,bootindex=0 \
  -device virtio-rng-pci \
  -netdev user,id=net0,hostfwd=tcp::8123-:8123,hostfwd=tcp::8124-:80,hostfwd=tcp::21064-:21064,hostfwd=tcp::21065-:21065 \
  -device virtio-net-pci,netdev=net0,romfile="" \
  -chardev pipe,id=ser0,path="$PIPE" \
  -serial chardev:ser0 \
  -display none \
  -monitor tcp:127.0.0.1:4444,server,nowait >> "$LOG" 2>&1 &

QPID=$!
sleep 2
su -c "echo -1000 > /proc/$QPID/oom_score_adj" 2>/dev/null || true
wait $QPID
kill $PUMP 2>/dev/null || true
