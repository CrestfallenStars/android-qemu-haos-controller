#!/system/bin/sh
# 以 root 身分启动 Termux 的 sshd（Termux UI 被锁屏/被杀时的兜底）
PREFIX=/data/data/com.termux/files/usr
HOME=/data/data/com.termux/files/home
export PREFIX HOME
export PATH=$PREFIX/bin:$PATH
export LD_LIBRARY_PATH=$PREFIX/lib
export TMPDIR=$PREFIX/tmp
mkdir -p "$TMPDIR" 2>/dev/null
echo "=== $(date) uid=$(id -u) ===" >>"$HOME/sshd_manual.log"
if pidof sshd >/dev/null 2>&1; then
  echo "already running: $(pidof sshd)" >>"$HOME/sshd_manual.log"
  exit 0
fi
nohup "$PREFIX/bin/sshd" -D -p 8022 -o StrictModes=no -o PermitRootLogin=yes >>"$HOME/sshd_manual.log" 2>&1 &
echo "started pid=$! rc=$?" >>"$HOME/sshd_manual.log"
sleep 1
echo "check: $(pidof sshd)" >>"$HOME/sshd_manual.log"
