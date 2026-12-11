#!/data/data/com.termux/files/usr/bin/bash
# 只读探针：shadowsocks 进程的 argv[0] / comm 形态（决定能否用 argv0 扫描）
export HOME=/data/data/com.termux/files/home
export PREFIX=/data/data/com.termux/files/usr
export PATH="$PREFIX/bin:/system/bin:/system/xbin:$PATH"

echo "=== pgrep -f com.github.shadowsocks ==="
pgrep -af '[c]om.github.shadowsocks'
echo
echo "=== 这些进程的 argv[0] 与 comm ==="
for p in $(pgrep -f '[c]om.github.shadowsocks'); do
  first=$(tr '\0' '\n' < "/proc/$p/cmdline" 2>/dev/null | head -1)
  comm=$(cat "/proc/$p/comm" 2>/dev/null)
  printf 'pid=%s argv0=[%s] comm=[%s]\n' "$p" "$first" "$comm"
done
echo
echo "=== 全部 argv0 含 shadowsocks 的进程（扫 /proc） ==="
for p in /proc/[0-9]*; do
  [ -r "$p/cmdline" ] || continue
  IFS= read -r -d '' first < "$p/cmdline" 2>/dev/null || continue
  case "$first" in
    *shadowsocks*) printf 'pid=%s argv0=[%s]\n' "${p#/proc/}" "$first" ;;
  esac
done
echo "=== done ==="
