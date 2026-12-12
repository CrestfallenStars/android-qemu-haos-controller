# Changelog

## v1.0.0

本版本在完整修复前期代码审查发现的全部 **P0–P3** 隐患基础上，落地了 **Root / 非 Root 双模式控制层与 S0–S7 一键安装引擎（后端 v3.1）**，并在前端返工阶段**完整恢复了上游原版 Noto Sans SC 4 档字重与定制化设计**，同时落地零重建原地主题/字号动画、日志页 5 层防跳动与图形化 SetupWizard 向导。

---

### 一、P0–P3 核心 Bug 修复与安全加固

#### P0（严重缺陷与安全隐患）
- **配置生效式完整重启**：`haosctl restart` 改为执行完整 `stop` + `start` 周期以重建 QEMU，使内存、vCPU、CPU 型号、icount、accel 与端口转发修改真正生效；保留 `haosctl reset` 用于快速 HMP `system_reset`。
- **防双 QEMU 并发锁与 FD 隔离**：为 `haosctl` 生命周期操作与 guest 串口操作加入排他 `flock` 锁（附原子 `mkdir` 回退），并在拉起 `tmux` / `hk_mdns` / `sshd` 时显式关闭锁 FD（`200>&- 201>&-`）避免锁泄漏；`HaosService.bootSequence()` 统一并入 `Actions.run()` 串行队列。
- **SSH 与配置校验加固**：`sshd` 强制仅密钥登录（`PermitRootLogin=prohibit-password`、`PasswordAuthentication=no`、`KbdInteractiveAuthentication=no`）；`haosctl_cfg.py` 严格校验全部路径、IPv4 地址、Monitor 端口范围，禁止 `image` 含逗号注入与危险 `swap_file` 系统路径；临时文件统一使用安全创建。
- **优雅关机超时与进程清理**：`HaosCtl.stop()` 默认超时从 25s 提升至 100s（`start` 60s、`restart` 150s），`RootShell` 超时改为 `destroyForcibly()` 避免孤儿进程与状态锁冲突。
- **mDNS 服务表原子更新与 `hk_mdns` v3 防放大**：新增 `haosctl mdns set`（stdin 写临时文件 → `hk_mdns -C` 校验 → 原子 `mv` → `reload`）；`hk_mdns.c` 增加单包 Question 限流与去重防 UDP 反射放大、RFC 6762 QU 位与单播/组播合规、MTU 拆包、RFC 6763 空 TXT `0x00`、`SO_REUSEPORT`、超长行截断安全处理及退出 TTL=0 Goodbye 广播。

#### P1（逻辑错误、竞态与静默失效）
- **串口操作互斥**：`diag network --deep` 改走串行动作队列并叠加串口 `flock`，避免打断正在运行的 `disk trim` 或 `mdns autodetect`。
- **轮询失败显式外露**：`StatusStore` 轮询失败时保留 `prev.at` 不再伪造「更新于」时间，顶栏与通知栏优先展示真实错误。
- **长运行 `guest_uptime_sec` 修正**：未匹配到行首内核时间戳时返回 `-1`（未知）而非 `0`，并结合 `elapsedSec` 判断启动窗口，修复长时间运行后「UI 未响应」告警永久失效的问题。
- **RFC 8259 合法 JSON 与端口探测**：`jnum` 去除前导零修复 `"ui_http":000` 非法 JSON；仅在 8124 实际响应时才切换 `ui_port`；QEMU 未运行时跳过无效 HTTP 探测。
- **配置驱动落地**：将 `app.config.json` 中的 `monitor`、`image`、`serial_log`、`swap_file`、`mdns.*`、`protect`、`keep_awake`、`disk_min_free_mb` 完整接入 `haosctl` 与 `HaosService`。
- **HomeKit TSV 下标修正**：修复 `ServicesFragment` 解析 11 字段 TSV 的 off-by-one 错位（`c#` = `f[5]`、`s#` = `f[6]`）。
- **`ports remove` / `mdns autodetect` 准确性**：`ports remove` 先校验 `mon_ok` 避免离线误报成功；`mdns autodetect` 校验实际转发结果、原子替换服务表、如实回报 `reloaded` 并消除 TXT `type` 键污染。
- **按路径读写 `grubenv`**：`reset_a_try()` 废弃原始镜像块搜索覆写，改用 `mtools`（`mcopy`）按 `::/EFI/BOOT/grubenv` 路径安全更新。
- **参数解析防死循环**：修复裸 `--confirm` 缺 token 时 `shift 2` 导致的无限循环。

#### P2 / P3（协议细节、Android 9–14 适配与健壮性）
- 升级 `targetSdk 34`（保持 `minSdk 28`），适配 `FLAG_IMMUTABLE`、`POST_NOTIFICATIONS`、`FOREGROUND_SERVICE_SPECIAL_USE`、`directBootAware` 与 `FileProvider` 分享；内置 Android 12+ 幽灵进程限制检测与一键解除（`haosctl phantom`）。
- 修复 `DashboardFragment` 回调生命周期检查、`PortsActivity` 并发写回与重复端口拦截、`SettingsFragment` 后台线程竞争、`AdvancedActivity` 危险 HMP 列表补齐 `stop`、以及 `LogHighlight` 移至后台线程增量范围扫描。

---

### 二、后端 Phase 1：非 Root 双模式与 S0–S7 一键安装引擎（`haosctl` v3.1.0）

- **双模式传输抽象（`CommandTransport`）**：新增 `TermuxNonRootTransport` 与 `haos_bridge.py`（仅绑 `127.0.0.1:18443`、256-bit Bearer Token `0600` 鉴权、白名单路由、`shell=False`），与 `RootTransport` 无缝切换；新增 `capabilities --json` 与 `CapabilitySet` 能力集降级模型。
- **S0–S7 可断点续跑安装引擎（`haosctl_install.py`）**：覆盖预检、APK `assets/termux/*` SHA-256 原子部署（`TermuxBootstrap`）、依赖更新、UEFI 固件准备、HAOS 镜像筛选与断点下载（拦截 HTML/x86_64 误下载）、稀疏转换与 `mtools` 镜像注入、`hk_mdns` 编译与首次启动 `boot.stage` 实时追踪；支持已有 `haos.img` 保护策略（`takeover` / `scripts_only` / `backup_reinstall`）。
- **Gate 0 未 Root Android 12 真机实测修复（8 项）**：
  1. `S2_PACKAGES` 强制非交互 `apt-get upgrade` + 动态链接校验，解决 `libcurl`/`openssl` 版本不匹配导致 QEMU 崩溃；
  2. 非 Root 网络接口改为 `SIOCGIFADDR` ioctl + 过滤 `198.18.0.0/15` VPN 虚拟网段，绕过 Android 11+ Netlink 限制；
  3. 非 Root 端口监听改用无 `SO_REUSEADDR` `bind` + `connect_ex` 探针，替代被封锁的 `/proc/net/tcp`；
  4. HAOS 下载源扫描最近正式版列表，自动命中最新含 `generic-aarch64` 资产的稳定版；
  5. 修复 `haosctl` `flock` FD 200 继承泄漏；
  6. 修正 Termux `ResultSender` 成功码 `err = -1` 判定；
  7. 修正 GRUB 菜单项误判 `rescue` 与 NetworkManager 行内时间戳误匹配；
  8. 修正 `tmux` 环境变量透传、`install status` 完成瞬间 TOCTOU 竞态与 `login:` 提示符检测。

---

### 三、前端 Phase 2：原版设计回归、原地过渡动画、日志重构与 SetupWizard

- **恢复原版内置 `Noto Sans SC` 4 档字重体系**：完整保留 `noto_sans_sc.ttf`（400 / 500 / 600 / 700）与 `OFL.txt`，清零全部硬编码 `sans-serif-medium` 与伪粗体；恢复并彻底修复「跟随系统字体」开关（`swFollowFont`，切回系统字体时以 `sans-serif` + `textFontWeight` 保留四档字重层次）与 12 种语言预览。
- **零重建原地主题 / 字体 / 字号切换**：移除 `CurtainActivity` 截图遮罩，为所有 Activity 接入 `android:configChanges="uiMode"` 与 `BaseActivity` + `ThemeApplier` 200ms 色彩插值动画，实机逐帧验证 **0 黑闪、0 Activity 重建**（含修复 `RippleDrawable` 暗色模式匹配顺序与初次浅色 M3 Switch 轨道着色）。
- **日志页 4 项重构**：
  - 拆分可测试的 `LogViewBuffer`，建立 5 层防跳动保护（零增量短路、`Editable.append`、头截断像素高度补偿、`FOCUS_BLOCK_DESCENDANTS` + `OnPreDrawListener`、触摸保护）；
  - 用 220ms `ValueAnimator` 替换 `TransitionManager` 手风琴，并与 `MainActivity.setChromeVisible()` 联动实现丝滑全屏过渡；
  - 统一「跳到最新」为右下角 40dp 图标按钮（150ms 淡入淡出）；
  - 底部 4 按钮（`刷新 / 重载 / 清空 / 分享`）在 140% 字号下不截断，「清空」严格仅清屏幕并保留字节偏移，绝不改动宿主机日志文件。
- **概览页对齐**：修复内存与 Swap 进度条去除停顿圆点与间隙（`trackStopIndicatorSize="0dp"`、`indicatorTrackGapSize="0dp"`），恢复 `可用 X MB / 总 Y MB` 内存文案。
- **SetupWizard 4 步向导 UI & 能力适配**：新增 `SetupWizardActivity`、`SetupWizardLogic`、`CapabilityStore`，支持冷启动自动接管运行中安装任务、设置页常驻「环境安装与修复」入口、非 Root 禁用 Swap 开关与前台安装进度通知保活。

---

### 四、工程化、测试与文档

- 新增 Gradle Wrapper、R8 裁剪与环境变量签名配置。
- 新增 25 项后端自动化回归测试（`tests/test_backend.py`）与 8 项 Android JVM 单元测试（`CoreLogicTest.kt`），全量通过。
- 更新契约文档 `TERMUX_CONTRACT.md`（v3.1.0），新增 `BACKEND_MAINTENANCE.md` 与 `FRONTEND_MAINTENANCE.md`，并将上游 `v0.6.1` 历史文档完整归档至 `docs/legacy/`。
- 仓库主体协议继承上游约定（移除了旧 PR 中单方面新增的根目录 `LICENSE`）。
