#!/data/data/com.termux/files/usr/bin/bash
# 只读诊断：切换脚本失败后的现场
export HOME=/data/data/com.termux/files/home
export PREFIX=/data/data/com.termux/files/usr
export PATH="$PREFIX/bin:/system/bin:/system/xbin:$PATH"
export LD_LIBRARY_PATH="$PREFIX/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
cd "$HOME/haos" || exit 1

echo "=== 相关进程（完整 cmdline） ==="
for p in $(pgrep -f 'hk_mdn[s]'); do
  printf 'pid=%s comm=[%s] argv0=[%s]\n' "$p" "$(cat /proc/$p/comm 2>/dev/null)" "$(tr '\0' '\n' < /proc/$p/cmdline 2>/dev/null | head -1)"
  printf '        cmdline=%s\n' "$(tr '\0' ' ' < /proc/$p/cmdline 2>/dev/null | cut -c1-120)"
done

echo
echo "=== pgrep -x hk_mdns 行为 ==="
command -v pgrep
pgrep -x hk_mdns; echo "rc=$?"
echo "--- pgrep -x 输出结束 ---"

echo
echo "=== 5353/5354 占用 ==="
netstat -lunp 2>/dev/null | grep -E '535[34]'

echo
echo "=== hk_mdns.log ==="
cat hk_mdns.log 2>/dev/null | tail -20

echo
echo "=== 文件 ==="
ls -l hk_mdns hk_mdns.c hk_mdns.v1.bak hk_mdns.c.v1.bak hk_mdns_v2 hk_mdns_v2.c hk_mdns.services.txt

echo
echo "=== 28537 详情 ==="
if [ -d /proc/28537 ]; then
  echo "alive=yes exe=$(readlink /proc/28537/exe 2>/dev/null)"
  echo "oom_adj=$(cat /proc/28537/oom_score_adj 2>/dev/null)"
else
  echo "alive=no"
fi

echo
echo "=== qemu 仍在？ ==="
pgrep -af 'qemu-system-aarch6[4]' | cut -c1-60
