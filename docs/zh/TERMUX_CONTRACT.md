# TERMUX_CONTRACT

[English](../en/TERMUX_CONTRACT.md) | 简体中文

> Android App 与 Termux 控制层（`haosctl` v3.1.0）的接口契约。
> 默认工作目录：`/data/data/com.termux/files/home/haos`（下称 `$H`，可通过 `HAOSCTL_DIR` 覆盖）。
> 支持双执行模式：**Root 模式**（`su -c`）与 **非 Root 模式**（Termux `RUN_COMMAND` 冷启动握手 + 本机回环 `127.0.0.1:18443` 认证 HTTP 桥接守护进程 `haos_bridge.py`）。

## 1. 目录结构

```text
$H/
├── haosctl                     # 唯一控制入口（可执行，v3.1.0）
├── haosctl_cfg.py              # 配置校验与原子读写脚本
├── haosctl_install.py          # 一键可视化安装后端状态机与流水线（S0–S7）
├── haos_bridge.py              # 非 Root 模式本机回环认证 HTTP 桥接守护进程（127.0.0.1）
├── app.config.json             # 业务配置单一事实源
├── hk_mdns                     # 编译后的 C mDNS 响应器
├── hk_mdns.c                   # 源码
├── hk_mdns.services.txt        # mDNS 服务表
├── hk_mdns.log
├── haos.img                    # QEMU raw 稀疏镜像（由 app.config.json image 字段指定）
├── efi_code.img / efi_vars.img # UEFI 固件与变量
├── serial.log                  # 串口日志（由 serial_log 字段指定）
├── downloads/                  # 安装器下载缓存（保留原始 .xz 归档与断点 .part）
└── work/                       # 串口 FIFO、互斥锁、安装状态/日志与桥接随机 Token
    ├── .bridge_token           # 0600，256-bit 随机十六进制 Bearer Token
    ├── install_state.json      # 安装阶段与进度持久化状态
    └── install.log             # 安装过程日志
```

## 2. 双模式传输层与权限分级

- **Root 模式（`mode = "root"`）**：App 通过 `RootTransport`（`su -c`）直接调用 `$H/haosctl`，拥有全部能力（`swap`、`oom_protect`、`phantom_disable`、`mdns`、`autostart`）。
- **非 Root 模式（`mode = "termux_non_root"`）**：
  - 一次性前置配置：用户在 Termux 启用 `~/.termux/termux.properties` 中的 `allow-external-apps = true` 并授予 App `com.termux.permission.RUN_COMMAND`；
  - 冷启动/重连握手：App 通过 `com.termux.RUN_COMMAND` + 私有 `PendingIntent` 拉起 `haos_bridge.py --ensure`，获取 `127.0.0.1:<port>` 与 256-bit 随机 Bearer Token；
  - 常规通信：所有轮询、stdin 写入（`config set` / `mdns set`）与增量日志走 `http://127.0.0.1:18443/exec` 与 `/read`，严格执行子命令白名单、`shell=False`、只读文件白名单与常量时间 Token 校验；
  - 能力降级：`swap=false`、`oom_protect=false`、`phantom_disable=false`；`mdns=true`（UDP 5353 + App `MulticastLock`）；Android 10+ 端口检测自动回退 Python `bind`/`connect_ex` 探针，LAN IP 自动回退 `SIOCGIFADDR` / `ConnectivityManager` 透传（过滤 VPN `198.18.0.0/15`）。

## 3. 命令与退出码

- 成功退出码 `0`，stdout 仅输出结构化结果（JSON 或约定行协议），错误信息写 stderr。
- 退出码：`0` ok / `1` 通用失败 / `2` 参数错误 / `3` 服务未运行 / `4` 需 root / `5` 端口冲突 / `6` 文件缺失 / `7` 磁盘不足 / `8` monitor 不可达 / `9` 需要显式 `--confirm <token>`。

| 命令 | 权限 | 说明 |
|---|---|---|
| `capabilities [--json]` | 无 Root 可用 | 返回 `{ok, haosctl_version, mode, capabilities: {swap, oom_protect, phantom_disable, mdns, autostart}, device: {arch, sdk, mem_total_mb, disk_free_mb}}`。 |
| `status [--json]` | 无 Root 可用 | 严格 RFC 8259 JSON；`boot` 新增可选字符串 `stage`（`stopped` / `uefi` / `kernel` / `first_boot_resize` / `multi_user` / `supervisor_pulling` / `ready` / `rescue`）；未检测到内核时间戳时 `guest_uptime_sec` 返回 `-1`。 |
| `install preflight [--json]` | 无 Root 可用 | S0 只读环境体检，返回 `{ok, ready, existing_install, existing_detail, mode, recommended, checks: [{id, title, status, detail, fix_hint}]}`；在未装 `python3` 的全新 Termux 下提供纯 Bash 回退。 |
| `install start [...]` | 无 Root 可用 | 后台独立会话（`tmux` `haos_install` / `setsid`）启动可断点续跑 S0–S7 安装流水线；支持 `--mirror`、`--image-url`、`--image-file`、`--mem-mb`、`--swap-mb`、`--existing-policy <takeover\|scripts_only\|backup_reinstall>`、`--resume`、`--no-boot`；返回 `{ok, job_id, started, resumed_from}`。检测到已有 `haos.img` 且未指定策略时拒绝静默覆盖。 |
| `install status [--json]` | 无 Root 可用 | 返回 `{ok, state, job_id, current_stage, stages: [{id, status, progress_pct, message}], bytes_done, bytes_total, error, log_size}`。 |
| `install logs <offset> <lines>` | 无 Root 可用 | 复用 `logs tail` JSON 协议增量读取 `$H/work/install.log`。 |
| `install cancel` | 无 Root 可用 | 安全中止安装任务并清理 `.tmp` 临时文件（不删除原始压缩包与已有 `haos.img`）。 |
| `start [--dry-run] [--no-mdns] [--no-sshd]` | 无 Root 可用 | 持有 `lifecycle` 互斥锁，校验镜像/固件/端口/磁盘余量，通过 `mtools` 重置 `A_TRY`，拉起 tmux 会话；非 Root 自动跳过 `swapon`/`oom_score_adj` 并调用 `termux-wake-lock`。 |
| `stop [--force] --confirm stop-qemu` | 无 Root 可用 | 优先 `system_powerdown`（最长 60s）→ `quit`（10s）→ `SIGTERM/SIGKILL`。 |
| `restart [--force] --confirm stop-qemu` | 无 Root 可用 | 完整停止旧 QEMU 并按最新 `app.config.json` 重新启动进程，使配置变更生效。 |
| `reset --confirm stop-qemu` | 无 Root 可用 | 不重建进程，仅通过 monitor 发送 `system_reset` 热复位。 |
| `logs <serial\|qemu\|mdns> [N]` | 无 Root 可用 | 输出最近 N 行纯文本日志。 |
| `logs tail <serial\|mdns> <offset> <lines>` | 无 Root 可用 | 增量字节偏移读取（JSON），基线保留末尾换行；当 `offset == size` 时保证返回 `text=""` 且 `reset=false`（供前端“清空当前展示”保留偏移使用，绝不修改宿主机原始日志）。 |
| `monitor "<HMP>" [--confirm <token>]` | 无 Root 可用 | 白名单 HMP 命令转发，危险指令需确认。 |
| `ports list\|add\|remove` | 无 Root 可用 | 运行时增删端口前先验证 `mon_ok`，可选 `--persist` 同步到配置。 |
| `mdns start\|stop\|reload\|status\|set\|autodetect` | 无 Root 可用 | `set` 从 stdin 读服务表 → `hk_mdns -C` 校验 → 原子 `mv` → `reload`；`autodetect` 持有 `serial` 锁并在端口添加失败时回滚。 |
| `swap status` / `swap on\|off` | `status` 无 Root；`on/off` 需 Root | 管理 `swap_file`（遵循配置中的 `swap_mb` 与 `swap_file`）。 |
| `protect status` / `protect on\|off` | `status` 无 Root；`on/off` 需 Root | 读取 `app.config.json` 中 `protect` 列表调整 `oom_score_adj`。 |
| `phantom status` / `phantom disable` | `status` 无 Root（返回 `known`）；`disable` 需 Root | 检测并解除 Android 12+（API 31+）幽灵进程限制。 |
| `sshd start\|stop\|status` | 无 Root 可用 | 仅密钥认证模式启动/管理 Termux `sshd`（端口 8022）。 |
| `config get\|set\|init\|validate` | 无 Root 可用 | 配置原子读写与完整字段校验。 |
| `disk info\|trim` | 无 Root 可用 | 镜像空间统计与在线 `fstrim`（持有 `serial` 锁）。 |
| `diag network [--deep]` | 无 Root 可用 | 网络与 DNS 诊断（`--deep` 持有 `serial` 锁）。 |
| `dns status [--json]` / `dns fallback <on\|off>` | 无 Root 可用 | 读取或切换 HAOS CoreDNS DoT 回退并重启 `hassio_dns`（持有 `serial` 锁）。 |
| `doctor` | 无 Root 可用 | 逐项检查依赖、固件、镜像、配置、服务与磁盘余量；非 Root 模式自动跳过 `swapfile` 硬检。 |

## 4. `app.config.json` 字段约定

参考根目录 [config.example.json](../../config.example.json)：

- `version`（int）：配置版本 `1`
- `mode`（string）：当前固定 `"slirp"`
- `image` / `serial_log` / `swap_file`（string）：合法绝对路径（`image` 禁止逗号，`swap_file` 禁止系统/设备目录）
- `memory_mb`（256–8192）、`smp`（1–8）、`cpu`、`icount`、`accel`
- `monitor`（string）：固定 `tcp:127.0.0.1:<1-65535>`，禁止暴露至局域网
- `ports[]`：`{proto, host, guest, enabled}`，禁止重复 `(proto, host)`
- `mdns`：`{enabled, binary, services_file, log, lan_ip}`，`lan_ip` 为空时自动探测当前活跃局域网接口 IP
- `swap_mb`（0–8192）、`disk_min_free_mb`（≥0）
- `protect`（string[]）：如 `["termux", "sshd", "qemu", "mdns"]`
- `autostart` / `keep_awake` / `start_sshd` / `reset_a_try_on_start`（bool）
