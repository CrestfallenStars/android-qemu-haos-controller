# 后端架构与维护手册（Backend Maintenance Guide）

> **适用版本**：`haosctl` v3.1.0 / `TERMUX_CONTRACT.md` v3.1.0 / Commit `d3fbd83+`（分支 `feat/v1.0.0-fixes-and-m3-ui`）  
> **适用范围**：Android 端传输层与资产引导、Termux 认证本地桥接守护进程、Termux 控制入口 `haosctl`、S0–S7 一键安装状态机引擎、自动化测试体系。  
> **前端边界**：本文不涵盖 Material 3 UI 布局、字体/主题系统、`LogsFragment`、`DashboardFragment`、`SetupWizardActivity` 等前端 UI 层（详见前端 PRD 与 [TERMUX_CONTRACT.md](./TERMUX_CONTRACT.md)）。

---

## 1. 架构总览与文件地图

### 1.1 系统分层与调用链路

```mermaid
flowchart TD
    UI["Android UI / StatusStore / HaosService"] --> HC["HaosCtl.kt (契约封装 + 确认闸 Token)"]
    UI --> TB["TermuxBootstrap.kt (S1_BOOTSTRAP 资产部署)"]
    HC --> RS["RootShell.kt (Transport 外观门面 + 参数白名单 quote)"]
    RS --> CT{"CommandTransport 自动路由"}

    CT -->|"su -c id -u == 0"| RT["RootTransport (su -c 直连)"]
    CT -->|"无 Root 且 Termux + RUN_COMMAND 已授权"| NR["TermuxNonRootTransport"]

    NR -->|"冷启动 / 401 / 断连握手"| RC["Termux RunCommandService + PendingIntent"]
    RC --> RX["TermuxResultReceiver (exported=false)"]
    RC -->|"haos_bridge.py --ensure"| BR["haos_bridge.py (127.0.0.1:18443)"]
    NR -->|"常规 POST /exec & /read (Bearer Token)"| BR
    NR -->|"全新 Termux 无 python3 回退 (仅 capabilities/install)"| RC

    RT --> CTL["termux/haosctl (v3.1.0)"]
    BR -->|"shell=False + 子命令白名单"| CTL

    CTL --> CFG["termux/haosctl_cfg.py (配置原子读写/校验)"]
    CTL --> INST["termux/haosctl_install.py (S0-S7 安装状态机)"]
    CTL --> QEMU["tmux haos / mon -> qemu-system-aarch64"]
    CTL --> MDNS["hk_mdns (UDP 5353 mDNS 响应器)"]
    CTL --> SSHD["Termux sshd (密钥认证 8022)"]
```

### 1.2 后端文件职责矩阵

| 层级 | 文件路径 | 核心职责 |
|---|---|---|
| **契约文档** | `TERMUX_CONTRACT.md` | App 与 Termux 控制层 CLI/JSON/退出码/权限分级冻结契约（v3.1.0） |
| **Termux 核心** | `termux/haosctl` | 唯一控制入口（Bash，v3.1.0）：生命周期、`status --json`、`boot.stage`、`logs tail`、端口/mDNS/磁盘/诊断、`capabilities`、`install` 入口与无 Python 兜底 |
| **Termux 桥接** | `termux/haos_bridge.py` | 非 Root 本地回环认证 HTTP 守护进程（`127.0.0.1:18443`），`--ensure` 握手、`--serve` 常驻 |
| **Termux 安装器** | `termux/haosctl_install.py` | 可断点续跑的 S0–S7 安装引擎（`preflight` / `start` / `status` / `logs` / `cancel` / `_worker`） |
| **Termux 配置** | `termux/haosctl_cfg.py` | `app.config.json` 校验、原子读写与字段解析（无 `jq` 依赖） |
| **Termux mDNS** | `termux/hk_mdns.c`、`termux/hk_mdns.services.txt` | RFC 6762/6763 局域网 mDNS 响应器 C 源码与默认服务表 |
| **Android 传输层** | `app/app/src/main/java/com/haos/ctl/CommandTransport.kt` | `TransportMode`、`CapabilitySet`、`CommandTransport`、`RootTransport`、`TermuxNonRootTransport`、`TermuxResultReceiver` |
| **Android 门面** | `app/app/src/main/java/com/haos/ctl/RootShell.kt` | 活跃传输模式路由、参数字符集白名单 `quote()`、测试注入钩子 `setTransportForTest()` |
| **Android 引导** | `app/app/src/main/java/com/haos/ctl/TermuxBootstrap.kt` | S1_BOOTSTRAP 双模式原子部署内置 `assets/termux/`（Root stdin / Non-root 一次性 `127.0.0.1:0` HTTP 服务） |
| **Android 契约封装** | `app/app/src/main/java/com/haos/ctl/HaosCtl.kt` | `haosctl` 全命令 Kotlin 封装（含 v3.1 `capabilities` / `bootstrapTermux` / `install*`） |
| **Android 模型** | `app/app/src/main/java/com/haos/ctl/Models.kt` | `Status`（含 `bootStage`）、`LogDelta`、`InstallPreflight`、`InstallCheck`、`InstallStatus`、`InstallStage` |
| **Android 集成** | `HaosApp.kt`、`MainActivity.kt`、`HaosService.kt`、`StatusStore.kt`、`AdvancedActivity.kt` | 启动初始化 `RootShell.init(this)`、按需申请 `RUN_COMMAND` 权限、非 Root 跳过 `swapOn`/`protectOn`、错误文案与幽灵进程非 Root 降级 |
| **清单与安全配置** | `AndroidManifest.xml`、`res/xml/network_security_config.xml`、`proguard-rules.pro` | 声明 `RUN_COMMAND`、`<queries>` Termux、`TermuxResultReceiver`（`exported="false"`）、仅回环明文 HTTP、R8 保留接收器 |
| **构建打包** | `app/app/build.gradle.kts` | `syncTermuxAssets` 任务：将 `termux/` 下 6 个文件及 SHA-256 `manifest.json` 打包进 APK `assets/termux/` |
| **自动化测试** | `tests/test_backend.py`、`app/app/src/test/java/com/haos/ctl/CoreLogicTest.kt` | 25 项 Python/Bash/C 后端回归测试 + 5 项 Kotlin JVM 单元测试 |

---

## 2. 双模式传输层与安全边界

### 2.1 模式路由规则（`RootShell.kt`）

`HaosApp.onCreate()` 必须先调用 `RootShell.init(this)` 构造 `TermuxNonRootTransport`。运行期路由顺序如下：

1. `overrideTransport != null`：单元测试注入专用（`RootShell.setTransportForTest()`）。
2. `rootTransport.isAvailable()`：执行 `su -c "id -u"`（8 秒超时）且输出为 `"0"`，结果缓存于 `cachedRoot`；若权限动态变化可调 `RootShell.resetModeCache()` 清除。
3. `nonRootTransport.isAvailable()`：同时满足 `isTermuxInstalled()`（`com.termux`，需清单 `<queries>` 才能在 Android 11+ 可见）且 `hasRunCommandPermission()`（`com.termux.permission.RUN_COMMAND`）。
4. 否则返回 `TransportMode.UNAVAILABLE`。

> **注意**：`MainActivity.onCreate()` 会在检测到 Termux 已安装且未授权时异步判断 `RootShell.hasRoot()`，**仅在非 Root 设备**上弹出 `com.termux.permission.RUN_COMMAND` 权限申请，不打扰 Root 用户。

### 2.2 非 Root 通信全链路（`CommandTransport.kt` ↔ `haos_bridge.py`）

为避免高频轮询反复拉起 Termux 前台/触发系统限流，采用**一次握手 + 本地认证 HTTP 复用**架构：

1. **冷启动握手（`ensureBridge()`）**：
   - 先用本地 `SharedPreferences`（`haos_termux_bridge`）缓存的 `port` 与 `token` 探测 `GET http://127.0.0.1:<port>/health`（1.5s 超时）。
   - 若不通或 `forceHandshake=true`，进入 `synchronized(handshakeLock)` 并向 `com.termux.app.RunCommandService` 发送 `com.termux.RUN_COMMAND`（`BACKGROUND=true`, `SESSION_ACTION="0"`），附带指向 `TermuxResultReceiver` 的私有 `PendingIntent`（API 31+ 必须带 `PendingIntent.FLAG_MUTABLE`，以便 Termux 回填 `result` Bundle）。
   - 执行 `/data/data/com.termux/files/usr/bin/python3 $H/haos_bridge.py --ensure --port 18443`。
   - `haos_bridge.py --ensure` 读取或原子生成 `$H/work/.bridge_token`（`0600`），若守护进程未运行则清掉旧 PID 并用 `start_new_session=True, close_fds=True` 拉起 `--serve`，循环等待 `/health` 就绪（最长 6s），通过 stdout 返回 JSON：`{"ok":true,"port":18443,"token":"...","pid":...,"started":true,"selinux":"...","haosctl_exists":true}`。
   - App 持久化最新 `port`/`token` 并复用。
2. **常规请求（`postJson("/exec" | "/read")`）**：
   - 携带 `Authorization: Bearer <token>`；`/exec` 载荷包含 `args`、`stdin`、`timeout`、以及 `detectDeviceLanIp()` 探测到的设备局域网 IPv4（`lan_ip`）。
   - 若返回 HTTP `401`（Token 轮换）或连接失败 `-2`（守护进程被杀），自动触发一次 `ensureBridge(forceHandshake = true)` 重握手并重试一次。
3. **全新 Termux 无 `python3` 回退**：
   - 当 `postJson("/exec")` 返回 `code == -1`（桥接不可达，常见于 S2 装包前还没有 `python3`）且 `stdin == null`、子命令为 `capabilities` 或 `install` 时，`TermuxNonRootTransport.ctl()` 自动回退到 `runTermuxCommand("$TERMUX_USR_BIN/bash", arrayOf(RootShell.CTL, *args))`，结合 `haosctl` 内的纯 Bash `install preflight` 兜底，让安装向导能在零依赖的全新 Termux 中完成环境体检。

### 2.3 安全红线（修改时严禁破坏）

| 防护点 | 实现位置 | 不变量 |
|---|---|---|
| **仅回环监听** | `haos_bridge.py:368`、`TermuxBootstrap.kt:129` | 严格绑定 `127.0.0.1`，绝不绑定 `0.0.0.0` |
| **仅回环明文 HTTP** | `app/app/src/main/res/xml/network_security_config.xml` | `<base-config cleartextTrafficPermitted="false" />`，仅放行 `127.0.0.1` 与 `localhost`（`includeSubdomains="false"`） |
| **高熵 Bearer Token** | `haos_bridge.py:80-110, 205-215` | 256-bit `secrets.token_hex(32)`，文件权限 `0600`，常量时间比对 `hmac.compare_digest` |
| **零 Shell 注入** | `haos_bridge.py:35-55, 290-335` | 仅执行 `[bash_bin, paths["haosctl"]] + clean_args`，`shell=False`；`clean_args[0]` 必须在 `ALLOWED_SUBCOMMANDS`（19 项）内；参数 ≤ 64 个、单参数 ≤ 4096 字节且禁止 `\x00`；请求体 ≤ 2 MiB |
| **只读文件防逃逸** | `haos_bridge.py:56-59, 265-288` | `/read` 仅允许 `hk_mdns.services.txt` 与 `app.config.json`，经 `os.path.basename` 规范化后校验 `os.path.dirname(os.path.realpath(target)) == os.path.realpath(haos_dir)` |
| **防回调伪造** | `AndroidManifest.xml:66`、`proguard-rules.pro:4` | `TermuxResultReceiver` 必须保持 `android:exported="false"` 且被 ProGuard `-keep` 保护 |
| **Root 参数白名单** | `RootShell.kt:28, 71-74` | `RootShell.quote()` 拒绝 `^[A-Za-z0-9_.,:=/\-+?%~@ ]*$` 之外的任何字符；结构化数据一律走 `stdin` |

### 2.4 权限分级矩阵

- **仅限 Root（`haosctl` 中保留 `need_root`，无 Root 返回 `rc=4`）**：
  - `swap on` / `swap off`（`swap status` 无 Root 可用）
  - `protect on` / `protect off`（`protect status` 无 Root 可用）
  - `phantom disable`（`phantom status` 无 Root 可用，返回 `known: false`）
- **无 Root 完整可用**：`capabilities`、`install *`、`status`、`start`、`stop`、`restart`、`reset`、`logs`、`logs tail`、`monitor`、`ports *`、`mdns *`（实机已验证 UDP 5353 组播/单播在 `u:r:untrusted_app_27` 下可用）、`sshd *`、`config *`、`disk *`、`diag *`、`doctor`。
- **App 侧降级配合**：
  - `HaosService.bootSequence()` 仅在 `RootShell.hasRoot()` 为真时调用 `swapOn()` / `protectOn()`；非 Root 仍保持 `ForegroundService` + `WifiManager.MulticastLock` + `PARTIAL_WAKE_LOCK`。
  - `AdvancedActivity` 读到 `phantom status` 中 `known == false` 时，禁用一键解除按钮并按 Android 版本提示手动关闭（Android 14+ 开发者选项 / Android 12–13 电脑 ADB）。

---

## 3. 资产同步与 S1_BOOTSTRAP 部署机制

### 3.1 Gradle 编译期自动打包（`app/app/build.gradle.kts`）

`syncTermuxAssets` 任务绑定在 `preBuild` 之前，自动从仓库 `termux/` 目录同步以下 6 个文件到 `build/generated/termuxAssets/termux/`（并加入 `sourceSets["main"].assets`），同时计算 SHA-256 生成 `manifest.json`：

| 文件名 | 权限位 | `preserve_existing` | 说明 |
|---|---|---|---|
| `haosctl` | `0755` | `false` | 校验 SHA-256，不一致则原子升级 |
| `haosctl_cfg.py` | `0755` | `false` | 同上 |
| `haosctl_install.py` | `0755` | `false` | 同上 |
| `haos_bridge.py` | `0755` | `false` | 同上 |
| `hk_mdns.c` | `0644` | `false` | 同上 |
| `hk_mdns.services.txt` | `0644` | **`true`** | 用户自定义服务表，宿主机已存在时绝不覆盖 |

### 3.2 运行期部署（`TermuxBootstrap.kt`）

调用 `HaosCtl.bootstrapTermux(ctx)`（即 `TermuxBootstrap.deploy(ctx)`）：
- **Root 模式（`deployViaRoot`）**：`mkdir -p $H/work` → 逐项检查 `preserve_existing` 或宿主机 `sha256sum` → 仅对变化文件通过 `su -c` stdin 写 `$H/.<name>.tmp.$$` → `sha256sum -c` → `chmod` → `mv -f`。
- **非 Root 模式（`deployViaNonRoot`）**：
  1. 生成 256-bit 一次性随机 Token，监听 `ServerSocket(0, 8, 127.0.0.1)`（30s 超时）。
  2. 通过 `RUN_COMMAND` 在 Termux 执行 `curl -fsSL --connect-timeout 5 -H 'Authorization: Bearer <token>' http://127.0.0.1:<port>/bootstrap.sh | /data/data/com.termux/files/usr/bin/bash`。
  3. 绕过了 Android 外部存储权限和 Binder `TransactionTooLargeException` 限制，逐文件拉取、校验 SHA-256、原子替换。
  4. 部署成功后**立刻执行 `nr.ensureBridge(forceHandshake = true)`**，确保若升级了 `haos_bridge.py` 能第一时间平滑切到新版守护进程。
  5. `finally` 块立即关闭临时 `ServerSocket`。
- 常量 `TermuxBootstrap.NON_ROOT_SETUP_CMD` 为前端向导提供一键复制的非 Root Termux 初始化命令（开启 `allow-external-apps = true` 并执行 `termux-reload-settings`）。

---

## 4. `haosctl` v3.1.0 核心机制与运维约束

### 4.1 退出码与确认闸

| 退出码 | 常量 | 含义 |
|---|---|---|
| `0` | — | 成功 |
| `1` | `E_FAIL` | 通用执行失败 / 获取锁超时 / QEMU 未启动 |
| `2` | `E_ARGS` | 参数非法 / 镜像格式不支持 / 检测到既有 `haos.img` 未指定策略 |
| `3` | `E_NOTRUN` | QEMU 或目标服务未运行 |
| `4` | `E_ROOT` | 需要 Root（仅 `swap on/off`、`protect on/off`、`phantom disable`） |
| `5` | `E_PORT` | 宿主机端口冲突 |
| `6` | `E_NOFILE` | 关键文件缺失（配置、镜像、固件等） |
| `7` | `E_DISK` | 磁盘可用空间低于阈值 |
| `8` | `E_MON` | QEMU Monitor 不可达 |
| `9` | `E_CONFIRM` | 破坏性命令缺少 `--confirm <token>` |

确认闸 Token 常量（定义于 `HaosCtl.kt` 与 `haosctl`）：`stop-qemu`、`remove-port`、`mdns-down`（可通过 `HAOSCTL_ALLOW_DESTRUCTIVE=1` 跳过，仅限测试或自动化脚本使用）。

### 4.2 互斥锁与 FD 泄漏防护（高危红线）

`haosctl` 使用两把排他锁（位于 `$H/work/.locks/`，`flock` 优先，缺失时回退原子 `mkdir`）：
- **`lifecycle`（FD 200）**：保护 `start`、`stop`、`restart`、`reset`，防止双 QEMU 写同一 `haos.img` 导致文件系统损坏。
- **`serial`（FD 201）**：保护所有操作串口管道 `ser.in`/`ser.out` 的交互操作（`mdns autodetect`、`disk trim`、`diag network --deep`）。

> [!CAUTION]
> **必须牢记的维护红线**：凡是在持有 `lifecycle` 或 `serial` 锁期间启动的任何后台常驻子进程（`tmux`、`hk_mdns`、`sshd`、`termux-wake-lock` 等），**必须显式追加 `200>&- 201>&-`**！  
> 原因：Linux `flock` 锁绑定在打开文件描述（OFD）上。若 `tmux` server 或 `hk_mdns` 继承了 FD 200，即使 `haosctl start` 退出，FD 200 仍未全部关闭，导致后续所有 `reset`/`stop`/`restart` 永久阻塞直到 30s 锁超时。该缺陷已在实机上踩过坑并修复（参见 `tests/test_backend.py` 专项回归用例）。

### 4.3 Android 10+ 非 Root 探测回退

1. **端口监听检测（`can_read_proc_net` → `probe_ports_py` → `listen_set`）**：
   - Android 10+ 禁止普通 App 读取 `/proc/net/tcp` 和 `/proc/net/udp`。
   - `haosctl` 先探测 `/proc/net/tcp` 是否可读；不可读时回退 `probe_ports_py()`：
     - TCP：先 `connect_ex(("127.0.0.1", port)) == 0` 判定监听中；若返回拒绝再尝试 `bind(("0.0.0.0", port))`，捕获 `EADDRINUSE` 亦判定为占用。
     - UDP：尝试 `bind(("0.0.0.0", port))`，`EADDRINUSE` 判定为监听中。
   - **维护注意**：`listen_set tcp <hint_ports...>` 需要调用方传入候选端口列表（如配置的转发端口、Monitor 端口、`1080`），以便在非 Root 无法全表扫描时精准探测目标端口。
2. **LAN IP 探测（`detect_lan_ip`）**：
   - 优先级：`app.config.json` 中显式配置的 `mdns.lan_ip` → 环境变量 `HAOSCTL_LAN_IP`（由 App 通过 `ConnectivityManager` 获取并过滤 `TRANSPORT_VPN` 与 `198.18.0.0/15`）→ `ip route get 1.1.1.1` → Python `SIOCGIFADDR` ioctl 遍历 `wlan*`/`eth*`/`swlan*` 等接口并主动忽略 `198.18.0.0/15`（Clash/Sing-box Fake-IP 网段）与回环地址。

### 4.4 `boot.stage` 状态机与 `guest_uptime_sec` 解析（`termux/haosctl:616-670`）

`status --json` 中 `boot.stage` 按以下严格优先级判定：

| 优先级 | `boot.stage` 值 | 判定条件 |
|---|---|---|
| 1 | `stopped` | `QRUN == 0` |
| 2 | `ready` | `UI_HTTP` 在 `[200, 400)` |
| 3 | `rescue` | `grubenv` `A_TRY >= 3`，或最近一次启动日志匹配 `Booting 'Slot [AB] (rescue` / `You are in emergency mode` / `sulogin` 等 |
| 4 | `supervisor_pulling` | 最近一次启动日志匹配 `hassio-supervisor` / `Pulling ` / `Downloading .*homeassistant` / `homeassistant login:` / `Welcome to Home Assistant CLI` |
| 5 | `multi_user` | 匹配 `Reached target Multi-User System` 或 `Started Docker Application Container Engine` |
| 6 | `first_boot_resize` | 匹配 `data resizing` / `hassos-expand` / `growpart` / `resize2fs` / `reboot: Restarting system` 或 `REBOOTS >= 1` |
| 7 | `kernel` | 匹配 `Linux version` 或 `ROUNDS >= 1` |
| 8 | `uefi` | QEMU 已运行但尚未进入内核日志的默认态 |

**两个关键防误报设计**（修改正则时切勿回退）：
- **GRUB 菜单防误报**：读取最后 128 KB 串口日志后，用 `awk '/Linux version/{buf=""} ...'` 仅截取**最新一次内核启动段**再匹配关键字；同时 `rescue` 正则限定为 `Booting ['"]?Slot [AB] \(rescue`，防止 GRUB 菜单静态条目 `Slot A (rescue shell)` 导致误判为 `rescue`。
- **内核时间戳锚定**：`guest_uptime_sec` 严格使用行首锚定 `^\[ *[0-9]+\.[0-9]+\]`（取最后 64 KB 中最后一条），防止匹配到 NetworkManager 日志行中的 Unix 纪元时间戳（如 `[1797073007.6410]`）；若无内核时间戳返回 `-1`（避免被 UI 误判为刚启动 0 秒）。

### 4.5 串口交互与增量日志协议

- **`guest_ensure_shell()`**：在写入探针 `echo` 前，先检查串口日志尾部是否停留在 `login:` 或 `Password:` 提示符；若是，先送入 `root` 换行登录再探针，避免把探针命令误当作用户名卡死登录态。
- **`logs tail <serial|mdns> <offset> <lines>`**：
  - `offset < 0` 或 `offset > size`：返回 `reset=true`，从末尾回溯最多 512 KB 截取最后 `lines` 行，保留末尾换行符。
  - `0 <= offset <= size`：增量读取 `[offset, size)`，单次上限 `128 KB`（超出则从尾部截取并对齐到下一行换行符，置 `truncated=true`）。
  - **零增量不变量**：`offset == size` 时保证返回 `text=""`、`reset=false`、`truncated=false`、`offset=size`，支撑前端「刷新不跳顶」与「清空本地视图不删宿主机日志」。

### 4.6 其他运维红线

- **绝不对原始镜像做字节搜索改写 `grubenv`**：`reset_a_try()` 与 S5 `cmdline.txt` 均通过 `mtools`（`mcopy`/`mtype -i "$IMG@@1048576"`）按 FAT 分区路径操作。
- **QEMU Monitor 仅限本地**：`haosctl_cfg.py` 强制校验 `monitor` 匹配 `^tcp:127\.0\.0\.1:[0-9]+$`。
- **`sshd` 仅密钥认证**：`cmd_sshd` 生成的配置强制 `PasswordAuthentication no`、`PermitRootLogin prohibit-password`。

---

## 5. S0–S7 一键安装引擎（`haosctl_install.py`）

### 5.1 持久化状态与文件布局

所有安装运行态文件均位于 `$H/work/` 与 `$H/downloads/`：
- `$H/work/install_state.json`：当前任务状态，一律经 `atomic_write_json()`（`mkstemp` + `fsync` + `os.replace`）更新，杜绝半截 JSON。
- `$H/work/install.log`：带时间戳的全过程日志，由 `haosctl install logs <offset> <lines>` 按统一增量协议供前端读取（全新安装时清空，断点 `--resume` 时追加）。
- `$H/work/install.pid`：后台 worker 进程 PID。
- `$H/work/install.cancel`：取消标志文件，worker 在每个阶段边界与下载分片循环中轮询检查。
- `$H/downloads/`：保留原始 `.xz` 归档与断点续传 `.part` 文件。

### 5.2 八阶段流水线（`STAGE_IDS`）

| 阶段 ID | 方法 | 核心职责 | 幂等/断点与保护机制 |
|---|---|---|---|
| `S0_PREFLIGHT` | `s0_preflight()` | 检查架构（`aarch64`）、Android SDK、模式、Termux 路径、内存、磁盘余量（硬阈值 10 GB，推荐 16 GB）、已有环境、`python3` 缺失时 `haosctl` 提供纯 Bash 兜底 | 只读体检，不改磁盘；产出 `recommended.memory_mb / swap_mb` |
| `S1_BOOTSTRAP` | `s1_bootstrap()` | 校验 `$H` 下核心控制文件齐备；若指定 `--existing-policy backup_reinstall`，将旧镜像/配置归档到 `$H/backups/<ts>/` | App 侧在调用 `install start` 前先调 `TermuxBootstrap.deploy()`；`scripts_only` 会直接跳过 S4/S5/S7 |
| `S2_PACKAGES` | `s2_packages()` | 检查 10 个必需 Termux 包与 `qemu-system-aarch64 --version` 动态链接可用性；缺失或链接异常时执行 `apt-get update` + **`apt-get upgrade -y`** + `apt-get install -y`（最多 3 次退避重试） | 升级全量包防 `libcurl`/`openssl` ABI 错配；支持 `HAOSCTL_INSTALL_SKIP_PACKAGES=1` 测试跳过 |
| `S3_BUILD_MDNS` | `s3_build_mdns()` | 比对 `work/.hk_mdns.c.sha256`，仅在源码变化或二进制缺失时调用 `clang -O2 -Wall -Wextra -Wshadow` 编译 `hk_mdns` 并执行 `-C` 自检 | SHA-256 命中则秒跳过；失败写 `warn` 不阻断主流程 |
| `S4_ACQUIRE_IMAGE` | `s4_acquire_image()` | 支持 `--image-file`（本地导入）、`--image-url`（手动直链）或自动请求 GitHub `/releases?per_page=15` 筛选最新正式版 `generic-aarch64` `.qcow2.xz`/`.img.xz`（支持 `--mirror` 代理）；`curl` / Python 分片 Range 断点续传 | 前置文件名拒绝列表 + 魔数检查（拦截 HTML/错误格式）；保留原始 `.xz` 不删 |
| `S5_PREPARE_IMAGE` | `s5_prepare_image()` | `.xz` 流式解压 → `qemu-img convert -f qcow2 -O raw -S 4k`（转换前复检剩余磁盘 ≥ `CONVERT_DISK_MIN_MB`）→ 用 `mtools` 检查 EFI 分区含 `bootaa64.efi`（拒绝 `bootx64.efi`）→ 注入串口 `cmdline.txt`（`console=ttyAMA0 ... nokaslr`）→ 提取/复制 `efi_code.img` 并创建空白 `efi_vars.img` | 写临时文件 `.tmp` 校验通过后原子 `os.replace` 为 `haos.img`；`takeover` 跳过覆盖 |
| `S6_CONFIGURE` | `s6_configure()` | 根据设备内存与 Root 模式生成/合并 `app.config.json`（调用 `haosctl_cfg.py` 校验）与默认 `hk_mdns.services.txt`，执行 `haosctl doctor` 验证 | 内存推荐：`≤3600MB → 1536`，`≤5200MB → 2048`，`≥7000MB → 2560`；非 Root 强制 `swap_mb=0` |
| `S7_FIRST_BOOT` | `s7_first_boot()` | 若未传 `--no-boot`，调用 `haosctl start` 拉起 QEMU 并轮询 `status --json` 直到 `boot.stage == "ready"` 或超限时优雅完成/提示 | 独立后台会话保活；支持 `--no-boot` 让前端自行接管 Step 4 守望 |

### 5.3 独立后台执行与防竞态设计

- **进程托管（`cmd_start`）**：
  - 优先使用 `tmux new-session -d -s haos_install`，确保即使 Android 杀掉前端 App 或断开 bridge，安装仍持续运行。
  - **关键细节**：通过 `env KEY=VAL ...` 显式透传 24 个白名单环境变量给 `tmux` 子命令，防止系统中已存活的旧 `tmux` server 环境覆盖本次传入的 `HAOSCTL_DIR`、`PATH` 或 `LD_LIBRARY_PATH`。
  - 若无 `tmux`（或 `HAOSCTL_INSTALL_NO_TMUX=1`），回退 `subprocess.Popen(..., start_new_session=True, close_fds=True)`。
- **TOCTOU 防护（`cmd_status`）**：
  - 当检测到 `state == "running"` 但 PID 已不存在时，不立即标为 `"failed"`，而是等待 `50ms` 重读 `install_state.json` 并校验 `now - updated_at >= 3s` 后才判定为意外崩溃，消除 worker 刚写完 `"done"` 退出瞬间的竞态误判。
- **防覆盖保护与安全取消**：
  - 若 `$H/haos.img` 已存在且既未传 `--existing-policy` 又未传 `--resume`，`cmd_start` 直接返回 `rc=2` 拒绝启动。
  - `cmd_cancel` 写取消标志、向进程组发 `SIGTERM`（3s 后 `SIGKILL`）、结束 `tmux haos_install`，且**仅删除 `.tmp` 临时文件**，绝不删除已下载的 `.xz` 归档或既有 `haos.img`。

---

## 6. 环境变量与测试钩子速查

### 6.1 运行期环境变量

| 变量名 | 默认值 | 作用 |
|---|---|---|
| `HAOSCTL_DIR` | `$HOME/haos` | 控制目录 `$H`（隔离测试或自定义部署目录） |
| `HAOSCTL_HOME` / `HAOSCTL_PREFIX` | Termux 默认路径 | 覆盖 Termux `HOME` 与 `PREFIX` |
| `HAOSCTL_CONFIG` | `$H/app.config.json` | 覆盖配置文件路径 |
| `HAOSCTL_CFG_PY` / `HAOSCTL_INSTALL_PY` | `$H/haosctl_*.py` | 覆盖 Python 辅助脚本路径 |
| `HAOSCTL_MODE` | 按 `euid` 自动判断 | 强制声明 `root` 或 `termux_non_root` |
| `HAOSCTL_LAN_IP` | 空 | App `ConnectivityManager` 透传的宿主机 LAN IPv4 |
| `HAOS_BRIDGE_PORT` | `18443` | 本地 HTTP 桥接端口（有效范围 `1024-65535`） |
| `HAOSCTL_RELEASES_API` | GitHub HAOS Releases API | 覆盖在线镜像元数据查询地址（可用于内网源或测试桩） |
| `HAOSCTL_ALLOW_DESTRUCTIVE` | `0` | 设为 `1` 时跳过 `--confirm` 确认闸 |

### 6.2 自动化测试专用环境变量

| 变量名 | 作用 |
|---|---|
| `HAOSCTL_SKIP_ROOT_CHECK=1` | 在非 Root Linux CI 环境下测试 `haosctl` 的 Root 路径逻辑 |
| `HAOSCTL_FAKE_ARCH` / `HAOSCTL_FAKE_SDK` / `HAOSCTL_FAKE_MEM_TOTAL_MB` / `HAOSCTL_FAKE_DISK_FREE_MB` | 注入模拟设备参数，测试 `preflight` / `capabilities` / 内存推荐边界 |
| `HAOSCTL_INSTALL_SKIP_PACKAGES=1` | 跳过 `S2_PACKAGES` 中的 `apt` 调用 |
| `HAOSCTL_INSTALL_NO_TMUX=1` | 强制 `cmd_start` 走 `setsid` 回退路径 |
| `HAOSCTL_INSTALL_MIN_DISK_MB` / `HAOSCTL_INSTALL_REC_DISK_MB` / `HAOSCTL_INSTALL_CONVERT_MIN_MB` | 调整磁盘阈值用于边界测试 |
| `HAOSCTL_INSTALL_BOOT_TIMEOUT` | 调整 S7 首次启动等待超时秒数 |

---

## 7. 构建、测试与实机验证流程

### 7.1 构建环境依赖

构建与真机联调需配置标准环境变量：
- `JAVA_HOME`：JDK 17 安装目录
- `ANDROID_HOME`：Android SDK 目录（需含 `platform-tools` 与 `build-tools;34.0.0`）
- `ADB`：`${ANDROID_HOME}/platform-tools/adb`

### 7.2 必跑回归验证命令

每次修改后端代码后，必须按顺序通过以下全部检查：

```bash
cd <repo-root>

# 1. 语法静态检查
bash -n termux/haosctl
python3 -m py_compile termux/haosctl_cfg.py termux/haosctl_install.py termux/haos_bridge.py

# 2. 后端自动化测试（25 项：C 编译与 mDNS / cfg 校验 / haosctl / bridge 安全 / install S0-S6 / flock FD 泄漏）
python3 -m unittest -v tests/test_backend.py

# 3. Android JVM 单元测试 + Debug & Release APK（含 R8 + lintVitalRelease + syncTermuxAssets）
#    需配置 JDK 17 (JAVA_HOME) 与 Android SDK (ANDROID_HOME)
./app/gradlew -p app testDebugUnitTest assembleDebug assembleRelease

# 4. 校验内置 Termux 资产已打入 APK（应包含 6 个文件 + manifest.json）
unzip -l app/app/build/outputs/apk/release/app-release-unsigned.apk | grep 'assets/termux/'
```

### 7.3 真机联调与冒烟检查（Android 12 非 Root 示例）

> **Samsung 设备装包技巧**：流式 `adb install` 在部分三星机型上会挂起，统一改用 `push + pm install`（系统 Play Protect 扫描耗时约 35–55s 属正常现象）：

```bash
ADB="${ANDROID_HOME}/platform-tools/adb"

# 安装 Debug APK 并授予 RUN_COMMAND 权限
$ADB push app/app/build/outputs/apk/debug/app-debug.apk /data/local/tmp/haos-debug.apk
$ADB shell pm install -r /data/local/tmp/haos-debug.apk
$ADB shell pm grant com.haos.ctl.debug com.termux.permission.RUN_COMMAND

# 在 Termux 内直接执行冒烟验证（也可通过 App 触发）
# 1. 桥接健康与核心命令
$ADB shell run-as com.termux /data/data/com.termux/files/usr/bin/bash -lc '
  python3 ~/haos/haos_bridge.py --ensure
  ~/haos/haosctl capabilities --json
  ~/haos/haosctl doctor
  ~/haos/haosctl status --json
'
```

> 注：如果 Termux 安装的是 GitHub Debuggable 构建，可直接用 `adb shell run-as com.termux ...` 排障；若安装的是 F-Droid Release 版，`run-as` 不可用，请在 Termux 终端或 `sshd`（端口 8022）内执行。

---

## 8. 实机踩坑录与故障排查手册（Runbook）

以下均为本轮在 Samsung Galaxy S10 5G（未 Root Android 12）实测中真实命中并已修复的缺陷，维护时切勿回退对应修复：

| # | 现象 / 报错 | 根因 | 已落地的修复与排障要点 |
|---|---|---|---|
| **1** | `CANNOT LINK EXECUTABLE "qemu-system-aarch64": cannot locate symbol "SSL_set_quic_tls_early_data_enabled"` | 全新 Termux 只 `apt install` 新版包（拉高 `libcurl`），未同步升级基础包 `openssl` | `S2_PACKAGES` 在 `install` 前执行 `apt-get upgrade -y`，并用 `qemu-system-aarch64 --version` 校验动态链接。手工修复：`pkg upgrade -y` |
| **2** | `TermuxNonRootTransport` 误判所有 `RUN_COMMAND` 失败（`err=-1`） | Termux `Errno.ERRNO_SUCCESS` 的常量值是 **`-1`** 而非 `0` | `CommandTransport.kt:354` 严格按 `res.err > 0 \|\| res.errmsg.isNotBlank()` 判定失败 |
| **3** | `haosctl reset` / `stop` 报 `另一个启停操作正在进行中（获取锁超时）` | `haosctl start` 持有 `flock` FD 200 时派生的 `tmux` / `hk_mdns` / `sshd` 继承了 FD 200 | 所有后台派生命令显式追加 `200>&- 201>&-`。排障：`ls -l /proc/<pid>/fd` 查看谁仍打开 `.locks/lifecycle.lock` |
| **4** | 非 Root Android 12 端口检测全为 `false`、`lan_ip` 为空或落入 `198.18.0.1` | Android 10+ 封锁 `/proc/net/tcp` 与 `ip route`，且手机开代理后虚拟网卡占用 `198.18.0.0/15` | 启用 `probe_ports_py()`、`SIOCGIFADDR` ioctl 过滤 `198.18.0.0/15`、以及 App `ConnectivityManager` 透传 `HAOSCTL_LAN_IP` |
| **5** | 自动拉取最新 HAOS 找不到 `generic-aarch64` 镜像 | HAOS 部分版本（如 `18.5`）的 `releases/latest` 仅含 RPi/Yellow 资产，不含通用 `aarch64` | `select_haos_asset_from_releases()` 查询 `/releases?per_page=15`，跳过草稿/预发布，选最新含 `generic-aarch64` 资产的正式版 |
| **6** | `status --json` 误报 `boot.stage="rescue"` 或 `guest_uptime_sec=1797073007` | GRUB 菜单静态包含 `Slot A (rescue shell)`；NetworkManager 行内含 Unix 时间戳 `[1797073007.6410]` | 按最后一次 `Linux version` 切片、`rescue` 匹配 `Booting 'Slot [AB] (rescue`、`guest_uptime_sec` 使用行首锚定 `^\[ *[0-9]+\.[0-9]+\]` |
| **7** | `mdns autodetect` / `disk trim` 串口命令超时 | 串口停在 `homeassistant login:` 时 `guest_ensure_shell()` 把探测 `echo` 当用户名输入 | 改为先检查末尾 `login:`/`Password:` 提示符并发送 `root` 登录 |
| **8** | `haos_bridge.py` 出现僵尸 `termux-wake-lock` 进程或在 Linux 单测报 `/usr/tmp` 权限错 | `Popen` 未回收且未设超时；Linux CI 下 `/data/data/.../usr/tmp` 不可写 | 改为守护线程 `subprocess.run(..., timeout=5)`；`TMPDIR` 创建失败时回退 `/tmp` |
| **9** | 隔离目录 `$HAOSCTL_DIR` 跑 `install start` 却读到了默认 `~/haos` | 系统已存在旧 `tmux` server，`tmux new-session` 继承了旧 server 环境变量 | `cmd_start()` 用 `env KEY=VAL ...` 显式透传完整环境列表 |
| **10** | `install` 很快完成时 `install status` 偶现把 `"done"` 覆写成 `"failed"` | worker 刚写完 `"done"` 退出，轮询恰好在 PID 消失瞬间读到旧状态 | `cmd_status()` 增加 50ms 双读 + 3 秒宽限期校验 |

### 常见故障速查

- **App 提示「无法连接 Termux 桥接」**：
  1. 确认 Termux 中 `~/.termux/termux.properties` 含 `allow-external-apps = true` 且已重启 Termux 或执行 `termux-reload-settings`；
  2. 确认 App 已获授 `com.termux.permission.RUN_COMMAND`；
  3. 检查 `$H/work/bridge.log` 是否有端口 `18443` 冲突或 Python 报错；
  4. 在 Termux 手动执行 `python3 ~/haos/haos_bridge.py --ensure` 观察原始 JSON 与 stderr。
- **安装任务卡住或中途失败**：
  1. 查看 `~/haos/work/install_state.json` 与 `tail -n 100 ~/haos/work/install.log`；
  2. 确认网络/镜像源与 `/data` 剩余空间后，执行 `haosctl install start --resume` 断点续跑（不会重新下载已完成的 `.xz`）；
  3. 需要彻底中止时执行 `haosctl install cancel`（仅清理 `.tmp`，保留 `.xz` 与原有 `haos.img`）。
- **局域网设备搜不到 HomeKit / mDNS**：
  1. 检查 `haosctl mdns status` 与 `tail -n 50 ~/haos/hk_mdns.log`；
  2. 检查 `haosctl status --json` 中 `system.lan_ip` 是否为真实的局域网 Wi-Fi IP（而非空值或 VPN 地址）；
  3. 确认 App 前台服务 `HaosService` 正在运行（持有 `MulticastLock` 防止 Wi-Fi 网卡过滤 224.0.0.251 组播包）。

---

## 9. 二次开发变更清单（Checklists）

### 9.1 新增一个 `haosctl` 子命令

1. **`termux/haosctl`**：实现 `cmd_<name>()`、更新 `main()` 分发与 `usage()`；若不涉及内核特权，**不要**调用 `need_root`；若派生常驻后台进程，必须加 `200>&- 201>&-`。
2. **`termux/haos_bridge.py`**：将新子命令名加入 `ALLOWED_SUBCOMMANDS`（否则非 Root 模式会返回 HTTP `403 disallowed subcommand`！）。
3. **`app/app/src/main/java/com/haos/ctl/HaosCtl.kt`**：添加封装函数并配置合理超时时间。
4. **`TERMUX_CONTRACT.md`**：记录命令签名、权限分级、退出码与输出格式。
5. **测试**：在 `tests/test_backend.py` 增加正向与异常用例（含 bridge 白名单调用验证）。

### 9.2 扩展 `status --json` 或 `install` JSON 契约

1. 遵循**向后兼容新增字段**原则：不要删除或改名已有字段，新增字段在 `Models.kt` 中使用 `optString` / `optInt` / `optBoolean` 提供安全默认值。
2. 保持 `haosctl` 输出严格符合 RFC 8259 JSON（用 `jstr`/`jbool`/`jnum`/`jarr`，无 `jq` 依赖）。
3. 同步更新 `Models.kt` 与 `CoreLogicTest.kt` 解析测试。

### 9.3 新增随 APK 下发的 Termux 文件

1. 将源文件放入仓库 `termux/` 目录。
2. 在 `app/app/build.gradle.kts` 的 `syncTermuxAssets` → `filesToBundle` 中注册文件名与权限位（如需保护用户已有文件，在 `preserveExisting` 判断中加入它）。
3. 若该文件需要被非 Root App 通过 `/read` 只读访问，同步加入 `haos_bridge.py` 的 `ALLOWED_READ_NAMES`。
4. 重新构建 Release APK 并用 `unzip -l` 确认该文件与 `manifest.json` 条目均已打入。

---

## 10. 已知未覆盖项与 Phase 2 接入口

- **待测项（V6）**：非 Root 模式 30 分钟锁屏后台保活（`HaosService` + `termux-wake-lock` + 电池优化白名单 + Android 12 幽灵进程观察）按本轮指令暂缓执行，建议在整体发版前补跑一次长时压测。
- **前端 Phase 2 后端接入口汇总**：
  - 权限与能力探测：`HaosCtl.capabilities()` → `CapabilitySet`、`RootShell.activeMode()` → `TransportMode`
  - 非 Root 一键配置文案：`TermuxBootstrap.NON_ROOT_SETUP_CMD`
  - S1 资产下发：`HaosCtl.bootstrapTermux(context)`
  - 安装向导全接口：`HaosCtl.installPreflight()` / `installStart(...)` / `installStatus()` / `installLogs(offset, lines)` / `installCancel()`
  - 首次启动守望：`Status.bootStage`（由 `StatusStore` 既有轮询自动刷新）
  - 日志防跳顶与本地清空：`HaosCtl.logTail(source, offset, lines)`（已保证 `offset == size` 返回空增量且不改宿主机原文件）
