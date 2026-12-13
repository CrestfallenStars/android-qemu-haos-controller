#!/data/data/com.termux/files/usr/bin/bash
# 只读探测 3：QEMU monitor 输出格式 + timeout 可用性
export HOME=/data/data/com.termux/files/home
export PREFIX=/data/data/com.termux/files/usr
export PATH="$PREFIX/bin:/system/bin:/system/xbin:$PATH"

command -v timeout || echo "timeout MISSING"
command -v dd || echo "dd MISSING"

echo "=== info usernet ==="
exec 3<>/dev/tcp/127.0.0.1/4444 || { echo "monitor unreachable"; exit 8; }
printf 'info usernet\r\n' >&3
timeout 2 cat <&3
exec 3<&-
echo "=== end ==="
