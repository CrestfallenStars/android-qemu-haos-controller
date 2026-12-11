#!/data/data/com.termux/files/usr/bin/bash
# 切换 hk_mdns: v1(硬编码) -> v2(读 TSV)。只重启 hk_mdns 这一个进程。
# 不触碰 QEMU / HAOS / 镜像 / swap。
set -u
export HOME=/data/data/com.termux/files/home
export PREFIX=/data/data/com.termux/files/usr
export PATH="$PREFIX/bin:/system/bin:/system/xbin:$PATH"
export LD_LIBRARY_PATH="$PREFIX/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
cd "$HOME/haos" || exit 1

echo "=== before ==="
pgrep -af 'hk_mdn[s]'
ls -l hk_mdns hk_mdns.c hk_mdns_v2 hk_mdns_v2.c hk_mdns.services.txt

OLDPID=$(pgrep -x hk_mdns | head -1)
echo "old pid=${OLDPID:-none}"
[ -f hk_mdns.services.txt ] || { echo "!! 缺少 hk_mdns.services.txt，中止"; exit 6; }

# 1) 备份（只备一次）
[ -f hk_mdns.v1.bak ]   || cp -p hk_mdns   hk_mdns.v1.bak
[ -f hk_mdns.c.v1.bak ] || cp -p hk_mdns.c hk_mdns.c.v1.bak

# 2) 安装 v2（先写临时文件再 mv，避免半截文件）
cp -p hk_mdns_v2   hk_mdns.new   && mv -f hk_mdns.new   hk_mdns
cp -p hk_mdns_v2.c hk_mdns.c.new && mv -f hk_mdns.c.new hk_mdns.c
chmod 755 hk_mdns

# 3) 停旧进程
if [ -n "${OLDPID:-}" ]; then
  kill "$OLDPID" 2>/dev/null
  for i in 1 2 3 4 5 6 7 8 9 10; do
    kill -0 "$OLDPID" 2>/dev/null || break
    sleep 0.3
  done
  kill -0 "$OLDPID" 2>/dev/null && { echo "!! 旧进程未退出"; exit 1; }
fi

# 4) 起新进程（带上当前 LAN IP）
LAN=$(ip -4 addr show wlan0 2>/dev/null | awk '/inet /{print $2; exit}' | cut -d/ -f1)
LAN=${LAN:-192.168.1.100}
setsid nohup ./hk_mdns -c hk_mdns.services.txt -i "$LAN" > hk_mdns.log 2>&1 < /dev/null &
sleep 1.5

NEWPID=$(pgrep -x hk_mdns | head -1)
echo "new pid=${NEWPID:-none}"
if [ -z "${NEWPID:-}" ]; then
  echo "!! 新进程没起来，回滚"
  cp -p hk_mdns.v1.bak hk_mdns
  cp -p hk_mdns.c.v1.bak hk_mdns.c
  setsid nohup ./hk_mdns > hk_mdns.log 2>&1 < /dev/null &
  sleep 1
  echo "rollback pid=$(pgrep -x hk_mdns | head -1)"
  exit 1
fi
echo -1000 > "/proc/$NEWPID/oom_score_adj" 2>/dev/null

echo "=== after ==="
pgrep -af 'hk_mdn[s]'
ls -l hk_mdns hk_mdns.c hk_mdns.v1.bak hk_mdns.c.v1.bak
echo "--- log ---"
cat hk_mdns.log
echo "--- 5353 ---"
netstat -lun | grep 5353
echo "--- oom adj ---"
cat "/proc/$NEWPID/oom_score_adj"
echo "--- qemu 仍在？ ---"
pgrep -af 'qemu-system-aarch6[4]' | cut -c1-60
