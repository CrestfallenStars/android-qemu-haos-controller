#!/data/data/com.termux/files/usr/bin/bash
# step 2 验证：只跑不会影响运行中服务的路径 + 确认闸确实拦住破坏性命令。
export HOME=/data/data/com.termux/files/home
export PREFIX=/data/data/com.termux/files/usr
export PATH="$PREFIX/bin:/system/bin:/system/xbin:$PATH"
export LD_LIBRARY_PATH="$PREFIX/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
H="$HOME/haos"
CTL="$H/haosctl"
cd "$H" || exit 1

sec() { printf '\n===== %s =====\n' "$1"; }

sec "0) 语法检查"
bash -n "$CTL" && echo "haosctl SYNTAX_OK"
python3 -m py_compile "$H/haosctl_cfg.py" && echo "haosctl_cfg.py SYNTAX_OK"

sec "1) config init / validate / get"
"$CTL" config init; echo "rc=$?"
"$CTL" config validate; echo "rc=$?"
"$CTL" config get | head -5; echo "rc=$?"

sec "2) config set 往返（内容不变）"
"$CTL" config get | "$CTL" config set; echo "rc=$?"
"$CTL" config validate; echo "rc=$?"

sec "3) config set 拒绝非法配置"
printf '%s' '{"memory_mb": 100, "image": "/nope.img"}' | "$CTL" config set; echo "rc=$? (期望非 0)"
"$CTL" config validate; echo "rc=$? (期望 0，文件未被改坏)"

sec "4) status --json（回归）"
"$CTL" status --json | head -c 400; echo; echo "rc=$?"

sec "5) start（QEMU 在跑 -> 必须 already_running，且不做任何事）"
"$CTL" start; echo "rc=$?"
echo "qemu pid after: $(for p in /proc/[0-9]*; do [ -r "$p/cmdline" ] || continue; IFS= read -r -d '' a < "$p/cmdline" 2>/dev/null || continue; [ "${a##*/}" = qemu-system-aarch64 ] && echo "${p#/proc/}"; done | tr '\n' ' ')"

sec "6) start --dry-run（只打印，不启动）"
"$CTL" start --dry-run; echo "rc=$?"

sec "7) ports list"
"$CTL" ports list; echo "rc=$?"

sec "8) mdns status / swap status / protect status / sshd status"
"$CTL" mdns status; echo "rc=$?"
"$CTL" swap status; echo "rc=$?"
"$CTL" protect status; echo "rc=$?"
"$CTL" sshd status; echo "rc=$?"

sec "9) monitor 只读"
"$CTL" monitor "info version" | tail -3; echo "rc=$?"

sec "10) 安全闸：以下必须全部被拒绝（rc=9）且无副作用"
for c in "stop" "restart" "reset"; do
  "$CTL" $c >/dev/null 2>/tmp/g.err; echo "  $c -> rc=$?  $(head -1 /tmp/g.err)"
done
"$CTL" monitor "system_reset" >/dev/null 2>/tmp/g.err; echo "  monitor system_reset -> rc=$?  $(head -1 /tmp/g.err)"
"$CTL" monitor "quit" >/dev/null 2>/tmp/g.err; echo "  monitor quit -> rc=$?  $(head -1 /tmp/g.err)"
"$CTL" ports remove tcp 8123 >/dev/null 2>/tmp/g.err; echo "  ports remove -> rc=$?  $(head -1 /tmp/g.err)"
"$CTL" mdns stop >/dev/null 2>/tmp/g.err; echo "  mdns stop -> rc=$?  $(head -1 /tmp/g.err)"
"$CTL" swap off >/dev/null 2>/tmp/g.err; echo "  swap off -> rc=$?  $(head -1 /tmp/g.err)"
"$CTL" protect off >/dev/null 2>/tmp/g.err; echo "  protect off -> rc=$?  $(head -1 /tmp/g.err)"
"$CTL" sshd stop >/dev/null 2>/tmp/g.err; echo "  sshd stop -> rc=$?  $(head -1 /tmp/g.err)"

sec "11) 闸门之后状态必须不变"
"$CTL" status --json | head -c 200; echo
echo "hk_mdns: $(for p in /proc/[0-9]*; do [ -r "$p/cmdline" ] || continue; IFS= read -r -d '' a < "$p/cmdline" 2>/dev/null || continue; [ "${a##*/}" = hk_mdns ] && echo "${p#/proc/}"; done | tr '\n' ' ')"
echo "sshd: $(pidof sshd 2>/dev/null)"
echo "ui: $(curl -s -o /dev/null -w '%{http_code}' --max-time 3 http://127.0.0.1:8123/)"

sec "12) doctor"
"$CTL" doctor; echo "rc=$?"
