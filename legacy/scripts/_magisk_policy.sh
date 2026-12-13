#!/data/data/com.termux/files/usr/bin/bash
# 只读：查看 Magisk 对 com.haos.ctl 的 root 策略
export PATH="/data/data/com.termux/files/usr/bin:/system/bin:$PATH"

echo "=== by package ==="
magisk --sqlite "SELECT * FROM policies WHERE package_name='com.haos.ctl'"
echo "=== by uid 10700 ==="
magisk --sqlite "SELECT * FROM policies WHERE uid=10700"
echo "=== app uid ==="
id -u 2>/dev/null
echo "=== 当前运行中的应用进程 ==="
for p in /proc/[0-9]*; do
  [ -r "$p/cmdline" ] || continue
  IFS= read -r -d '' a < "$p/cmdline" 2>/dev/null || continue
  [ "$a" = "com.haos.ctl" ] && printf 'pid=%s uid=%s\n' "${p#/proc/}" "$(awk '/^Uid:/{print $2}' "$p/status" 2>/dev/null)"
done
