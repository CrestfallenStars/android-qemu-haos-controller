#!/data/data/com.termux/files/usr/bin/bash
# 只读验证：hk_mdns_v2 的 TSV 解析（-C 检查模式，不绑定任何端口）
export HOME=/data/data/com.termux/files/home
export PREFIX=/data/data/com.termux/files/usr
export PATH="$PREFIX/bin:/system/bin:/system/xbin:$PATH"
export LD_LIBRARY_PATH="$PREFIX/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
cd "$HOME/haos" || exit 1

echo "=== 1) 显式 -c（应为 2 条、0 错误） ==="
./hk_mdns_v2 -C -c hk_mdns.services.txt; echo "rc=$?"

echo
echo "=== 2) 默认路径（\$HOME/haos/hk_mdns.services.txt） ==="
./hk_mdns_v2 -C; echo "rc=$?"

echo
echo "=== 3) 无 HOME 时应回退内置两条 ==="
env -u HOME ./hk_mdns_v2 -C | head -1; echo "rc=$?"

echo
echo "=== 4) 负例：字段数不足 / 端口非法 / type 不以点结尾 / 空表 ==="
T=/data/local/tmp/hk_bad.txt
{
  printf '%s\n' '_hap._tcp.local.|OK 1._hap._tcp.local.|21064|HASS|AA:BB:CC:DD:EE:FF|50|1|0|2|0|EXAMPLE_TXT_1'
  printf '%s\n' '_hap._tcp.local.|Bad 2._hap._tcp.local.|21064|HASS'
  printf '%s\n' '_hap._tcp.local.|Bad 3._hap._tcp.local.|99999|HASS|AA:BB:CC:DD:EE:FF|50|1|0|2|0|EXAMPLE_TXT_1'
  printf '%s\n' '_hap._tcp.local|Bad 4._hap._tcp.local.|21064|HASS|AA:BB:CC:DD:EE:FF|50|1|0|2|0|EXAMPLE_TXT_1'
  printf '%s\n' '# comment line'
  printf '%s\n' ''
} > "$T"
./hk_mdns_v2 -C -c "$T"; echo "rc=$?"
rm -f "$T"

echo
echo "=== 5) -c 指向不存在的文件 ==="
./hk_mdns_v2 -C -c /data/local/tmp/nope.txt; echo "rc=$?"

echo
echo "=== 6) 运行中的 hk_mdns 未受影响 ==="
pgrep -af 'hk_mdn[s]'
ls -l hk_mdns hk_mdns_v2
