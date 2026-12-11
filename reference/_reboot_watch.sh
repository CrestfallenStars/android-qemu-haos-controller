#!/data/data/com.termux/files/usr/bin/bash
# 重启/恢复监控（增强版）
cd /data/data/com.termux/files/home/haos || exit 1
P=$(pgrep -f qemu-system-aarch64 | head -1)
S=$(stat -c %s serial_fresh.log 2>/dev/null || echo 0)
echo "now=$(date '+%F %T') qemu=${P:-DEAD} log=$S imgMB=$(du -m haos_fresh.img 2>/dev/null | cut -f1) memAvail=$(awk '/MemAvailable/{print int($2/1024)}' /proc/meminfo)MB swapFree=$(awk '/SwapFree/{print int($2/1024)}' /proc/meminfo)MB diskFree=$(df -Pk /data | tail -1 | awk '{print int($4/1024)}')MB"
echo "rounds=$(grep -ac 'Linux version' serial_fresh.log 2>/dev/null) reboots=$(grep -ac 'reboot: Restarting system' serial_fresh.log 2>/dev/null)"
echo "grubenv: $(mtype -i 'haos_fresh.img@@1048576' ::/EFI/BOOT/grubenv 2>/dev/null | tr -d '#' | grep -E 'A_TRY|A_OK|MACHINE_ID' | tr '\n' ' ')"
echo "8123=$(curl -s -o /dev/null -w '%{http_code}' --max-time 4 http://127.0.0.1:8123/ 2>/dev/null)"
echo "--- restore/backup ---"
grep -aE 'backups\.manager|backups\]|Restore|restore|Restarting|reboot|Core state' serial_fresh.log 2>/dev/null | tail -n 5 | tr -d '\000'
echo "--- errors (last) ---"
grep -aiE ' ERROR |Traceback|CRITICAL|failed|Failure' serial_fresh.log 2>/dev/null | tail -n 3 | tr -d '\000'
echo "--- tail ---"
tail -c 500 serial_fresh.log | tr -d '\000' | tail -n 3
