# reference/ — 现有实现的只读副本

这些文件从 `N:\Apps\WORKSPACE\termux-automation` 复制而来，方便接手者在本文档目录内直接查看。**不要在这里改**；实际运行的是 Termux 手机上的 `~/haos` 与 PC 上的 `termux-automation`。

| 文件 | 用途 |
|---|---|
| `hk_mdns.c` | 当前 HomeKit mDNS C 响应器（硬编码两条桥，待改成读 TSV） |
| `_launch_fresh.sh` | 当前 QEMU 启动脚本（icount、串口管道、hostfwd） |
| `_status_fresh.sh` | 状态采样（日志/镜像/内存/端口） |
| `_reboot_watch.sh` | 重启/恢复监控（rounds/reboots/A_TRY） |
| `_start_sshd.sh` | 手机重启后用 adb root 拉起 sshd 的兜底 |
| `_setup_mem.sh` | 创建 2 GB swapfile + 保护 Termux/sshd |
| `_mdns_query.ps1` | PC 侧 mDNS 查询，验证 `_hap._tcp.local` |
| `config.json` | PC 侧 `termux.ps1` 的连接配置（当前 user=root） |
| `termux.ps1` | PC 通过 SSH 驱动手机的脚本 |

注意：
- **私钥没有复制**：`termux-automation/keys/id_ed25519` 是敏感文件，按需从原目录使用。
- `hk_mdns.c` 的当前版本仍是硬编码；App 阶段按 `TERMUX_CONTRACT.md` 第 4 节改成读 `hk_mdns.services.txt`。
- `_launch_fresh.sh` 的 hostfwd 已包含 `8123→8123`、`8124→80`、`21064→21064`、`21065→21065`、`4357→4357`、`1883→1883`；运行时可能被 monitor 动态改过。

## 已知问题（参考脚本，复用前务必修正）

- `_reboot_watch.sh` 原用 `df -k /data | awk 'NR==2...'`；本机 `df -k /data` 只输出一行，已改为 `df -Pk /data | tail -1`。
- `_launch_fresh.sh` / `_status_fresh.sh` / `_reboot_watch.sh` 仍用 `pgrep -f qemu-system-aarch64`；它会匹配调用者自己的 shell。正式 `haosctl` 已改为扫 `/proc/*/cmdline` 的 argv0 basename；复用这些脚本时请替换。
- `termux.ps1 status` 里的 `pgrep -f sshd` 也有误匹配风险（仅状态显示，不影响控制）。
- **没有 `ss`**：端口检查用 `netstat -ltn` / `-lun` 或 `/proc/net/tcp{,6}`；不要用 `netstat -c`。
- **没有 `jq`**：JSON 手工拼装。
