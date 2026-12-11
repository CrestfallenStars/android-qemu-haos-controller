#!/data/data/com.termux/files/usr/bin/bash
# step 2 验证 B：安全闸 + 真实 monitor 端口增删 + mdns reload（短暂）
export HOME=/data/data/com.termux/files/home
export PREFIX=/data/data/com.termux/files/usr
export PATH="$PREFIX/bin:/system/bin:/system/xbin:$PATH"
export LD_LIBRARY_PATH="$PREFIX/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
H="$HOME/haos"; CTL="$H/haosctl"; T=/data/local/tmp
cd "$H" || exit 1
sec() { printf '\n===== %s =====\n' "$1"; }

sec "1) 安全闸：必须全部 rc=9 且无副作用"
run_gate() {
  local label="$1"; shift
  "$CTL" "$@" >"$T/g.out" 2>"$T/g.err"
  local rc=$?
  printf '  %-28s rc=%s  %s\n' "$label" "$rc" "$(head -1 "$T/g.err")"
}
run_gate "stop"            stop
run_gate "restart"         restart
run_gate "reset"           reset
run_gate "monitor system_reset" monitor "system_reset"
run_gate "monitor quit"    monitor "quit"
run_gate "monitor hostfwd_remove" monitor "hostfwd_remove net0 tcp::8123"
run_gate "ports remove"    ports remove tcp 8123
run_gate "mdns stop"       mdns stop
run_gate "swap off"        swap off
run_gate "protect off"     protect off
run_gate "sshd stop"       sshd stop

sec "2) 闸门后状态不变"
echo "qemu: $(for p in /proc/[0-9]*; do [ -r "$p/cmdline" ] || continue; IFS= read -r -d '' a < "$p/cmdline" 2>/dev/null || continue; [ "${a##*/}" = qemu-system-aarch64 ] && echo "${p#/proc/}"; done | tr '\n' ' ')"
echo "hk_mdns: $(for p in /proc/[0-9]*; do [ -r "$p/cmdline" ] || continue; IFS= read -r -d '' a < "$p/cmdline" 2>/dev/null || continue; [ "${a##*/}" = hk_mdns ] && echo "${p#/proc/}"; done | tr '\n' ' ')"
echo "sshd: $(pidof sshd 2>/dev/null)"
echo "swap: $(grep -c swapfile /proc/swaps)"
echo "ui: $(curl -s -o /dev/null -w '%{http_code}' --max-time 3 http://127.0.0.1:8123/)"
echo "8123 转发仍在: $("$CTL" ports list | head -c 200)"

sec "3) 端口冲突检查（已占用端口必须 rc=5）"
"$CTL" ports add tcp 8123 8123 >"$T/g.out" 2>"$T/g.err"; echo "  add 已占用端口 rc=$?  $(head -1 "$T/g.err")"

sec "4) 真实 monitor 增删一个测试端口 18830"
"$CTL" ports add tcp 18830 18830; echo "  add rc=$?"
"$CTL" ports list | head -c 300; echo
"$CTL" ports remove tcp 18830 --confirm remove-port; echo "  remove rc=$?"
"$CTL" ports list | head -c 300; echo

sec "5) 增删之后 HA / QEMU 必须正常"
echo "qemu: $(for p in /proc/[0-9]*; do [ -r "$p/cmdline" ] || continue; IFS= read -r -d '' a < "$p/cmdline" 2>/dev/null || continue; [ "${a##*/}" = qemu-system-aarch64 ] && echo "${p#/proc/}"; done | tr '\n' ' ')"
echo "ui: $(curl -s -o /dev/null -w '%{http_code}' --max-time 3 http://127.0.0.1:8123/)"
echo "21064/21065 仍在: $(netstat -ltn | grep -cE ':(21064|21065)')"

sec "6) protect on（安全）/ swap on（已激活应幂等）"
"$CTL" protect on; echo "  rc=$?"
"$CTL" swap on; echo "  rc=$?"

sec "7) mdns reload（先校验服务表，再重启，约 1 秒）"
"$CTL" mdns reload; echo "  rc=$?"
"$CTL" mdns status; echo "  rc=$?"

sec "8) 最终状态"
"$CTL" status --json | head -c 500; echo
echo "ui: $(curl -s -o /dev/null -w '%{http_code}' --max-time 3 http://127.0.0.1:8123/)"
