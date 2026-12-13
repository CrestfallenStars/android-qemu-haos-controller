#!/data/data/com.termux/files/usr/bin/bash
# 只读探针 4：monitor 连接/读取行为（每步都有 timeout 保护）
export HOME=/data/data/com.termux/files/home
export PREFIX=/data/data/com.termux/files/usr
export PATH="$PREFIX/bin:/system/bin:/system/xbin:$PATH"
export LD_LIBRARY_PATH="$PREFIX/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"

echo "### A: 单次连接 + read -t 循环"
timeout 8 bash -c '
  exec 3<>/dev/tcp/127.0.0.1/4444 || { echo CONN_FAIL; exit 8; }
  echo CONN_OK
  printf "info version\r\n" >&3
  n=0
  while IFS= read -r -t 0.6 line <&3; do n=$((n+1)); echo "L$n: $line"; done
  echo "READ_DONE rc=$? lines=$n"
' 2>&1
echo "A_exit=$?"

echo "### B: 紧接着第二次连接"
timeout 8 bash -c '
  exec 3<>/dev/tcp/127.0.0.1/4444 || { echo CONN_FAIL; exit 8; }
  echo CONN_OK
  printf "info version\r\n" >&3
  n=0
  while IFS= read -r -t 0.6 line <&3; do n=$((n+1)); echo "L$n: $line"; done
  echo "READ_DONE lines=$n"
' 2>&1
echo "B_exit=$?"

echo "### C: 只连接不读（mon_ok 的行为）"
timeout 5 bash -c '(exec 3<>/dev/tcp/127.0.0.1/4444) 2>/dev/null; echo "mon_ok rc=$?"'
echo "C_exit=$?"

echo "### D: C 之后立刻再连一次"
timeout 8 bash -c '
  exec 3<>/dev/tcp/127.0.0.1/4444 || { echo CONN_FAIL; exit 8; }
  echo CONN_OK
  printf "info version\r\n" >&3
  n=0
  while IFS= read -r -t 0.6 line <&3; do n=$((n+1)); echo "L$n: $line"; done
  echo "READ_DONE lines=$n"
' 2>&1
echo "D_exit=$?"

echo "### E: timeout 2 cat 方式（旧脚本用法）"
timeout 8 bash -c '
  exec 3<>/dev/tcp/127.0.0.1/4444 || { echo CONN_FAIL; exit 8; }
  printf "info version\r\n" >&3
  timeout 2 cat <&3
  echo "CAT_DONE"
' 2>&1 | head -5
echo "E_exit=$?"
