# TERMUX_CONTRACT

> Android App 与 Termux 控制层（`haosctl` v3.0.0）的接口契约。
> 默认工作目录：`/data/data/com.termux/files/home/haos`（下称 `$H`，可通过 `HAOSCTL_DIR` 覆盖）。

## 1. 目录结构

```text
$H/
├── haosctl                     # 唯一控制入口（可执行）
├── haosctl_cfg.py              # 配置校验与原子读写脚本
├── app.config.json             # 业务配置单一事实源
├── hk_mdns                     # 编译后的 C mDNS 响应器
├── hk_mdns.c                   # 源码
├── hk_mdns.services.txt        # mDNS 服务表
├── hk_mdns.log
├── haos.img                    # QEMU raw 稀疏镜像（由 app.config.json image 字段指定）
├── efi_code.img / efi_vars.img # UEFI 固件与变量
├── serial.log                  # 串口日志（由 serial_log 字段指定）
└── work/                       # 串口 FIFO 与互斥锁目录
```

## 2. 命令与退出码

- 成功退出码 `0`，stdout 仅输出结构化结果（JSON 或约定行协议），错误信息写 stderr。
- 退出码：`0` ok / `1` 通用失败 / `2` 参数错误 / `3` 服务未运行 / `4` 需 root / `5` 端口冲突 / `6` 文件缺失 / `7` 磁盘不足 / `8` monitor 不可达 / `9` 需要显式 `--confirm <token>`。

| 命令 | 说明 |
|---|---|
| `status [--json]` | 采集运行状态，严格输出 RFC 8259 JSON（无前导零数字）；未检测到内核时间戳时 `guest_uptime_sec` 返回 `-1`。 |
| `start [--dry-run] [--no-mdns] [--no-sshd]` | 持有 `lifecycle` 互斥锁，校验镜像/固件/端口/磁盘余量，通过 `mtools` 重置 `A_TRY`，拉起 tmux 会话。 |
| `stop [--force] --confirm stop-qemu` | 优先 `system_powerdown`（最长 60s）→ `quit`（10s）→ `SIGTERM/SIGKILL`。 |
| `restart [--force] --confirm stop-qemu` | 完整停止旧 QEMU 并按最新 `app.config.json` 重新启动进程，使配置变更生效。 |
| `reset --confirm stop-qemu` | 不重建进程，仅通过 monitor 发送 `system_reset` 热复位。 |
| `logs <serial\|qemu\|mdns> [N]` | 输出最近 N 行纯文本日志。 |
| `logs tail <serial\|mdns> <offset> <lines>` | 增量字节偏移读取（JSON），基线保留末尾换行。 |
| `monitor "<HMP>" [--confirm <token>]` | 白名单 HMP 命令转发，危险指令需确认。 |
| `ports list\|add\|remove` | 运行时增删端口前先验证 `mon_ok`，可选 `--persist` 同步到配置。 |
| `mdns start\|stop\|reload\|status\|set\|autodetect` | `set` 从 stdin 读服务表 → `hk_mdns -C` 校验 → 原子 `mv` → `reload`；`autodetect` 持有 `serial` 锁并在端口添加失败时回滚。 |
| `swap status\|on\|off` | 管理 `swap_file`（遵循配置中的 `swap_mb` 与 `swap_file`）。 |
| `protect on\|off\|status` | 读取 `app.config.json` 中 `protect` 列表调整 `oom_score_adj`。 |
| `phantom status\|disable` | 检测并解除 Android 12+（API 31+）幽灵进程限制，避免 QEMU 子进程被强杀。 |
| `sshd start\|stop\|status` | 仅密钥认证模式启动/管理 Termux `sshd`（端口 8022）。 |
| `config get\|set\|init\|validate` | 配置原子读写与完整字段校验。 |
| `disk info\|trim` | 镜像空间统计与在线 `fstrim`（持有 `serial` 锁）。 |
| `diag network [--deep]` | 网络与 DNS 诊断（`--deep` 持有 `serial` 锁）。 |
| `doctor` | 逐项检查依赖、固件、镜像、配置、服务与磁盘余量。 |

## 3. `app.config.json` 字段约定

参考根目录 [config.example.json](./config.example.json)：

- `version`（int）：配置版本 `1`
- `mode`（string）：当前固定 `"slirp"`
- `image` / `serial_log` / `swap_file`（string）：合法绝对路径（`image` 禁止逗号，`swap_file` 禁止系统/设备目录）
- `memory_mb`（256–8192）、`smp`（1–8）、`cpu`、`icount`、`accel`
- `monitor`（string）：固定 `tcp:127.0.0.1:<1-65535>`，禁止暴露至局域网
- `ports[]`：`{proto, host, guest, enabled}`，禁止重复 `(proto, host)`
- `mdns`：`{enabled, binary, services_file, log, lan_ip}`，`lan_ip` 为空时自动探测当前活跃路由网卡 IP
- `swap_mb`（0–8192）、`disk_min_free_mb`（≥0）
- `protect`（string[]）：如 `["termux", "sshd", "qemu", "mdns"]`
- `autostart` / `keep_awake` / `start_sshd` / `reset_a_try_on_start`（bool）
