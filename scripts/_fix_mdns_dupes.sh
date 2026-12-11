#!/data/data/com.termux/files/usr/bin/bash
# 清理重复的 hk_mdns 实例：只保留带 "-c hk_mdns.services.txt" 的 v2 进程。
# 被保留的进程全程在服务，所以本脚本不会造成 mDNS 中断。
# 不触碰 QEMU / HAOS。
set -u
export HOME=/data/data/com.termux/files/home
export PREFIX=/data/data/com.termux/files/usr
export PATH="$PREFIX/bin:/system/bin:/system/xbin:$PATH"
export LD_LIBRARY_PATH="$PREFIX/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
cd "$HOME/haos" || exit 1

echo "=== before ==="
for p in $(pgrep -f 'hk_mdn[s]'); do
  printf '  pid=%s cmd=%s\n' "$p" "$(tr '\0' ' ' < /proc/$p/cmdline 2>/dev/null | cut -c1-100)"
done

KEEPPID=""
for p in $(pgrep -f 'hk_mdn[s]'); do
  cmd=$(tr '\0' ' ' < "/proc/$p/cmdline" 2>/dev/null)
  case "$cmd" in
    *"hk_mdns -c hk_mdns.services.txt"*) KEEPPID="$p" ;;
  esac
done

if [ -z "$KEEPPID" ]; then
  echo "!! 找不到带 -c 的 v2 实例；不动任何进程"
  exit 1
fi
echo "keep pid=$KEEPPID"

for p in $(pgrep -f 'hk_mdn[s]'); do
  [ "$p" = "$KEEPPID" ] && continue
  echo "kill $p : $(tr '\0' ' ' < /proc/$p/cmdline 2>/dev/null | cut -c1-80)"
  kill "$p" 2>/dev/null
done
sleep 1

# 确认只剩一个，且它还活着
LEFT=$(pgrep -f 'hk_mdn[s]' | tr '\n' ' ')
echo "left=$LEFT"
if [ "$LEFT" != "$KEEPPID " ] && [ "$LEFT" != "$KEEPPID" ]; then
  echo "!! 剩余进程不是预期的那个：$LEFT"
  exit 1
fi
kill -0 "$KEEPPID" 2>/dev/null || { echo "!! 保留进程不在了"; exit 1; }

echo -1000 > "/proc/$KEEPPID/oom_score_adj" 2>/dev/null

# 源码同步成 v2（备份已在 hk_mdns.c.v1.bak）
cp -p hk_mdns_v2.c hk_mdns.c.new && mv -f hk_mdns.c.new hk_mdns.c

echo
echo "=== after ==="
for p in $(pgrep -f 'hk_mdn[s]'); do
  printf '  pid=%s cmd=%s adj=%s\n' "$p" "$(tr '\0' ' ' < /proc/$p/cmdline 2>/dev/null | cut -c1-100)" "$(cat /proc/$p/oom_score_adj 2>/dev/null)"
done
echo "--- 5353 ---"
netstat -lunp 2>/dev/null | grep 5353
echo "--- 文件 ---"
ls -l hk_mdns hk_mdns.c hk_mdns.v1.bak hk_mdns.c.v1.bak hk_mdns_v2 hk_mdns_v2.c hk_mdns.services.txt
echo "--- log ---"
tail -3 hk_mdns.log
echo "--- qemu ---"
pgrep -af 'qemu-system-aarch6[4]' | cut -c1-60
