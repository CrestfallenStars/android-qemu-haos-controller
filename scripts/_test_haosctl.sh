#!/data/data/com.termux/files/usr/bin/bash
# 只读验证：haosctl step 1 各命令
H=/data/data/com.termux/files/home/haos
echo "===== status (text) ====="
timeout 30 "$H/haosctl" status; echo "rc=$?"
echo
echo "===== logs serial 5 ====="
timeout 20 "$H/haosctl" logs serial 5 | tr -d '\r' | cut -c1-160; echo "rc=$?"
echo
echo "===== logs mdns 5 ====="
timeout 20 "$H/haosctl" logs mdns 5; echo "rc=$?"
echo
echo "===== monitor info version ====="
timeout 20 "$H/haosctl" monitor "info version"; echo "rc=$?"
echo
echo "===== monitor 拒绝非只读 ====="
timeout 20 "$H/haosctl" monitor "system_reset"; echo "rc=$?"
echo
echo "===== 参数错误 ====="
timeout 20 "$H/haosctl" logs nosuch; echo "rc=$?"
echo
echo "===== doctor ====="
timeout 40 "$H/haosctl" doctor; echo "rc=$?"
