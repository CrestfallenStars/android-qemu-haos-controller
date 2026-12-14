# 变更日志

[English](./CHANGELOG.md) | 简体中文

## v1.0.1

正式版发布（`1.0.1`），新增按需切换 CoreDNS DoT 回退开关，修复 mDNS 自反射引起的同 ID 实例重复告警日志，并补齐 Apache-2.0 开源协议与新版双语文档。

### 主要更新

- **HAOS CoreDNS DoT 回退开关**：在 `haosctl` 新增 `dns status [--json]` 与 `dns fallback <on|off>`（在 `serial` 锁保护下通过 `docker exec hassio_cli ha ... </dev/null` 直接调用，避免占用串口终端输入），在无 Root Bridge（`haos_bridge.py`）放行 `dns` 子命令，并在「高级 → 网络与 DNS 诊断」新增双语状态读取与确认切换开关。保持海外用户默认的 `fallback=true` 不变，同时支持受限网络环境下按需关闭 Cloudflare DoT（`853` 端口）回退。
- **mDNS 自反射修复（`hk_mdns.c`）**：过滤发往宿主机自身 LAN IP 的 `_home-assistant._tcp` 组播/单播探测应答，消除 Home Assistant 日志中的 Zeroconf 同 ID 实例告警，同时保留局域网设备正常发现。
- **开源协议、仓库标识与文档重构**：补充 Apache-2.0 `LICENSE` 与 `NOTICE`，统一仓库链接为 `home-assistant-os-android-manager`，重写中英文 README 并修正过时的 Termux:Boot 配置提示。

---

## v1.0.0-beta

当前公开测试版，在 `v1.0.0-alpha` 架构重构基础上整合了完整多语言支持、自适应图标、交互体验打磨、跨设备安装兼容加固、可扩展性能监控面板与 GitHub Actions 自动发布流水线。

### 主要更新

- **中英文双语界面**：将全部 XML 布局与 Kotlin 界面文案迁移至 `values/strings.xml`（默认英文）与 `values-zh/strings.xml`（简体中文），并在「设置 → 外观」新增语言切换（跟随系统 / English / 简体中文）。
- **Android 自适应图标**：新增符合 Android 规范的 108dp 矢量自适应图标（`ic_launcher` / `ic_launcher_round`），包含 Android 13+ Material You 单色主题图层。
- **前置启动模式选择与严格权限隔离**：安装向导新增「1 模式」前置步骤，只读探测可用通道并列出优劣，明确 Root 与非 Root 模式共同的 Termux 必需前置环境校验，彻底隔离两条通道避免误触发不必要授权。
- **两段式非 Root 授权流程**：先引导用户在 Termux 执行 `allow-external-apps = true` 并勾选确认，再弹出 `RUN_COMMAND` 系统授权框并校验通信，避免直接授权导致 Termux 报错。
- **可选 Android 11+ Shizuku 增强助手**：集成白名单化的 Shizuku `UserService`（Android 9-10 自动禁用），支持一键授予 `RUN_COMMAND`/通知权限、本应用与 Termux 双省电白名单加活跃档位，以及 Android 12+ 一键解除幽灵进程限制。
- **首页自定义布局与性能监控面板**：在「外观」中支持拖拽调整首页卡片顺序、单独隐藏除控制面板外的卡片（关闭性能监控面板时自动折叠其子设置）；重绘深色画布折点趋势图并支持自定义 X 轴刻度间距（10s / 30s / 1m / 2m），扩展至 8 项可选监控内容（内存/Swap 进度条、QEMU CPU、QEMU 常驻/换出内存、宿主机内存/Swap、QEMU 换出压力占比、HA 服务与端口健康度、串口日志活跃速率、存储与镜像趋势）。
- **冷启动配置提醒与独立状态卡片**：未配置安装时每次冷启动在首页顶部展示可忽略关闭的淡红色引导卡片；将设置页「环境安装与修复」独立成卡并添加实时状态小胶囊。
- **跨设备安装兼容加固**：补充 Root 模式下 Termux 文件属主自动修复、GPT EFI 分区偏移解析、多路径 EDK2 固件探测与 64 MiB 对齐填充、QEMU CPU/TCG/Monitor 端口自适应回退、APT/dpkg 自愈与镜像源自动切换、GitHub Releases 重定向回退解析、中间 `.qcow2` 自动清理与 `ssh-keygen -A`。
- **缺陷修复与细节优化**：修复 Android 10 上 `AlertDialog` 因 `createConfigurationContext` 脱离窗口令牌导致的 `BadTokenException`；修复内置 `Noto Sans SC` 字体垂直留白导致的布局错位；去除底栏胶囊上的旧版矩形点击扩散动画；补充日志页底部居中回最新按钮与服务页可交互问号说明弹窗。
- **文档、归档与自动化发布**：重写中英文 README 与维护手册，将早期不再调用的脚本与历史文档归档至 `legacy/`，新增 GitHub Actions CI 与 Release 发布流水线。

---

## v1.0.0-alpha

初始 1.0.0 重构里程碑，建立 v3.1 双模式控制层与 Material 3 前端基础架构：

- 新增双模式 `CommandTransport`（`RootTransport` + 基于 `127.0.0.1:18443` 256-bit Bearer Token 鉴权的 `haos_bridge.py`）与 `CapabilityStore` 能力降级模型。
- 新增可断点续跑的 S0-S7 安装状态机（`haosctl_install.py`）、APK 内置 SHA-256 资产同步部署（`TermuxBootstrap`）与已有 `haos.img` 防覆盖保护。
- 落地 P0-P3 后端安全与并发加固：`haosctl restart` 完整重建 QEMU、`flock` 互斥锁与子进程 FD 防泄漏、仅密钥认证 `sshd`、`mtools` 按路径更新 `grubenv`、`hk_mdns` v3 协议合规与防放大。
- 升级 `targetSdk 34`，落地 200ms 零重建原地主题/字体切换（`BaseActivity` + `ThemeApplier`）与 5 层防跳动 `LogViewBuffer`。
- 新增 25 项后端自动化回归测试（`tests/test_backend.py`）与 Android JVM 单元测试（`CoreLogicTest.kt`）。

---

## v0.6.1

- 重绘底部导航图标，优化日志紧凑控制栏、全屏阅读与分组概览界面。
- 引入外观设置、网络与 DNS 诊断以及分组式设置页（`v0.5.0` - `v0.6.1`）。

---

## v0.4.3

- Android QEMU HAOS Controller 首个公开版本（基于 Root 模式与 Termux 控制脚本）。
