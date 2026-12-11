#!/data/data/com.termux/files/usr/bin/bash
# 只读：本次 fresh 实验的进度快照
cd ~/haos || exit 1
P=$(pgrep -f qemu-system-aarch64 | head -1)
S=$(stat -c %s serial_fresh.log 2>/dev/null || echo 0)
echo "now=$(date +%H:%M:%S) qemu=${P:-DEAD} log=$S imgMB=$(du -m haos_fresh.img 2>/dev/null | cut -f1) memAvail=$(awk '/MemAvailable/{print int($2/1024)}' /proc/meminfo)MB swapFree=$(awk '/SwapFree/{print int($2/1024)}' /proc/meminfo)MB qemuRSS=$(awk '/VmRSS/{print int($2/1024)}' /proc/${P:-1}/status 2>/dev/null)MB"
echo "rounds=$(grep -ac 'Linux version' serial_fresh.log 2>/dev/null) reboot=$(grep -ac 'reboot: Restarting system' serial_fresh.log 2>/dev/null)"
echo "--- tail ---"
tail -c 2000 serial_fresh.log | tr -d '\000' | tail -n 8
echo "--- markers ---"
grep -aoE 'Reached target [A-Za-z -]+|Startup finished in .*|hassio_supervisor[^ ]*|HAOS supervisor|Login Prompts|Multi-User System' serial_fresh.log 2>/dev/null | tail -n 6
echo "--- 8123 ---"
curl -s -o /dev/null -w "%{http_code}\n" --max-time 3 http://127.0.0.1:8123/ 2>/dev/null || echo "curl-fail"
