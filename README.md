# Android QEMU HAOS Controller

一个轻量的 **Android GUI + Termux 控制层**，用于在 Android 9–14 设备（Termux + QEMU `aarch64`）上部署与管理完整版 **Home Assistant OS (HAOS)** 虚拟机及局域网 mDNS / HomeKit 服务发现。

支持 **Root（Magisk / KernelSU）与非 Root 双模式**，内置图形化 **一键安装与环境修复向导（SetupWizard）**。

> **设计原则**：Android App 仅作为薄控制前端，不打包、不自编译 QEMU 二进制；所有核心生命周期、镜像准备、网络与 mDNS 逻辑集中在 Termux 侧统一入口 `haosctl`（v3.1.0），配置集中在 `app.config.json`。

---

## 核心特性

### 1. Root & 非 Root 双模式（Android 9–14）
- **双通道传输（`CommandTransport`）**：
  - **Root 模式**：经 `su` 直调 Termux 侧 `haosctl`，完整支持全部能力（含 `swap`、`protect`、系统级 `phantom disable`）。
  - **非 Root 模式**：通过 Termux `RUN_COMMAND` 拉起本地认证桥接 `haos_bridge.py`（仅监听 `127.0.0.1:18443`，256-bit Bearer Token `0600` 鉴权、子命令白名单、`shell=False`），已在未 Root 的 Android 12 真机完整跑通 QEMU 启动、HAOS HTTP 200 与 UDP 5353 局域网 mDNS 广播。
- **能力集自适应降级（`CapabilityStore`）**：非 Root 环境下自动禁用无法执行的特权开关（如宿主机 Swap），并以引导卡片替代系统命令（如 Android 12+ 幽灵进程限制解除指引）。

### 2. 一键安装引擎与 SetupWizard 向导（S0–S7）
- **可断点续跑安装状态机（`haosctl_install.py`）**：覆盖 `S0_PREFLIGHT` 环境预检 → `S1_DEPLOY_SCRIPTS`（APK 内置 `assets/termux/*` SHA-256 校验原子部署）→ `S2_PACKAGES`（自动 `apt upgrade` 防 OpenSSL/QEMU 动态链接崩溃）→ `S3_UEFI_FIRMWARE` → `S4_ACQUIRE_IMAGE`（支持官方/镜像源切换、断点续传与 HTML/x86_64 误下载拦截）→ `S5_CONVERT_PREPARE`（稀疏转换 + `mtools` 按路径改写 `cmdline.txt` 与 `grubenv`）→ `S6_BUILD_MDNS` → `S7_FIRST_BOOT`（实时追踪 `boot.stage` 直到 HA Web UI 就绪）。
- **已有镜像保护与杀进程自动接管**：检测到已有 `haos.img` 时拒绝静默覆盖，提供「接管现有环境 / 仅更新脚本 / 备份重装」策略；后台任务托管于 `tmux haos_install`，划掉或强杀 App 后重开可自动接管进度并持续展示前台通知。

### 3. 现代 Material 3 界面与精细排版
- **完整保留原版 4 档字重体系**：内置 `Noto Sans SC` 可变字体（400 / 500 / 600 / 700 四档字重），并完整修复「跟随系统字体」开关（切至系统字体后仍通过 `sans-serif` + `textFontWeight` 保留四档层次）；支持 80%–140% 字号缩放与 12 种语言实时预览。
- **零重建原地过渡动画（`BaseActivity` + `ThemeApplier`）**：彻底移除旧截图遮罩，浅色 / 深色主题、字体家族与字号缩放全部原地执行 200ms 色彩插值与布局同步，实现 **0 黑闪、0 Activity 重建**。
- **日志页防跳动与全屏体验**：5 层防跳动保护（零增量短路、`Editable.append`、头截断像素高度补偿、焦点隔离与触摸保护）、220ms 手风琴与全屏顶/底栏同步过渡、底部单行 4 键自适应（`刷新 / 重载 / 清空 / 分享`，其中「清空」仅清当前屏幕而不破坏宿主机日志）、`FileProvider` 安全分享与后台线程语法高亮。
- **清晰的状态与指标展示**：紧致顶栏（状态点 + 错误显式外露，不伪造刷新时间）、无断点的宿主机 RAM / Swap 进度条（`可用 X MB / 总 Y MB`）与 KPI 指标卡片。

### 4. 后端加固与 mDNS v3
- **生命周期与并发安全**：区分 `restart`（完整 `stop` + `start` 重建 QEMU 使新参数生效）与 `reset`（HMP 热复位）；`flock`（附原子 `mkdir` 回退）互斥锁覆盖生命周期与串口操作，并显式关闭子进程锁 FD 防泄漏；`HaosCtl.stop()` 提升至 100s 超时并 `destroyForcibly()`。
- **局域网 mDNS / HomeKit 广播（`hk_mdns` v3）**：支持 11 字段 HomeKit 与 4 字段通用 DNS-SD 服务表、单包限流防 UDP 放大、RFC 6762 QU 位与单播/组播合规、MTU 拆包、RFC 6763 空 TXT `0x00`、退出 Goodbye（TTL=0）广播、`haosctl mdns set` 原子校验替换与容器内自动探测。

---

## 目录结构

```text
.
├── app/                         # Android 应用源码（Kotlin + Material 3，minSdk 28 / targetSdk 34）
│   ├── gradlew / gradle/        # Gradle Wrapper（可离线复现构建）
│   └── app/src/test/            # Android JVM 单元测试（CoreLogicTest.kt）
├── termux/
│   ├── haosctl                  # Termux 侧统一控制入口（Bash，v3.1.0）
│   ├── haosctl_cfg.py           # 配置校验与原子读写助手（无 jq 依赖）
│   ├── haosctl_install.py       # S0–S7 一键安装与镜像准备状态机引擎
│   ├── haos_bridge.py           # 非 Root 模式 127.0.0.1:18443 Bearer Token 认证桥接
│   ├── hk_mdns.c                # RFC 6762/6763 局域网 mDNS 响应器源码（C，v3）
│   └── hk_mdns.services.txt     # 默认 mDNS 服务表模板
├── scripts/
│   └── start_haos_generic.sh    # 独立通用 QEMU 启动参考脚本
├── tests/
│   └── test_backend.py          # C / Python / Bash 后端自动化回归测试（25 项）
├── config.example.json          # app.config.json 配置模板
├── hk_mdns.services.example.txt # mDNS 服务表模板
├── TERMUX_CONTRACT.md           # App ↔ Termux CLI / JSON 契约文档（v3.1.0）
├── BACKEND_MAINTENANCE.md       # 后端架构、桥接安全与维护文档
├── FRONTEND_MAINTENANCE.md      # 前端架构、字重/原地主题/日志防跳动/SetupWizard 维护文档
├── CHANGELOG.md                 # 版本变更与修复记录
└── docs/legacy/                 # 上游 v0.6.1 原始历史文档归档（含 TUTORIAL.md 等）
```

---

## 快速开始

### 方式 A：App 内置一键安装向导（推荐，Root / 非 Root 通用）

1. 在 Android 9+（`arm64-v8a`）设备上安装 GitHub 版 [Termux](https://github.com/termux/termux-app/releases)（请勿使用停止维护的 Play Store 版本）及本应用 APK。
2. **非 Root 设备**按向导 Step 1 提示在 Termux 中执行一次授权初始化（开启 `allow-external-apps = true` 并允许 `RUN_COMMAND` 权限）。
3. 打开本应用 → 自动进入或从 **设置 → 环境安装与修复** 进入 **SetupWizard**，按向导完成环境预检、依赖安装、HAOS 镜像获取/接管与首次启动监控。

### 方式 B：手动部署 Termux 控制层

```bash
mkdir -p ~/haos
cp termux/haosctl termux/haosctl_cfg.py termux/haosctl_install.py termux/haos_bridge.py termux/hk_mdns.c ~/haos/
cp config.example.json ~/haos/app.config.json
cp hk_mdns.services.example.txt ~/haos/hk_mdns.services.txt
chmod +x ~/haos/haosctl ~/haos/haosctl_cfg.py ~/haos/haosctl_install.py ~/haos/haos_bridge.py

# 编译 mDNS 响应器
clang -O2 -Wall -Wextra -Wshadow -o ~/haos/hk_mdns ~/haos/hk_mdns.c

# 环境自检（非 Root 直接运行，Root 可加 su -c）
~/haos/haosctl doctor
```

更多手动从零复现细节亦可参考历史教程归档 [docs/legacy/TUTORIAL.md](./docs/legacy/TUTORIAL.md)。

---

## 构建与测试

项目内置 Gradle Wrapper，构建期会自动同步 `termux/*` 脚本并生成 SHA-256 `manifest.json` 打入 APK `assets/termux/`。

```bash
# 1. 后端自动化回归测试（25 项：hk_mdns / haosctl_cfg / haosctl / haos_bridge / haosctl_install）
python3 -m unittest -v tests/test_backend.py

# 2. Android JVM 单元测试（8 项：契约解析 / 日志缓冲区 / 安装向导状态机等）
cd app && ./gradlew testDebugUnitTest

# 3. 构建 Debug APK
./gradlew assembleDebug

# 4. 构建 Release APK（开启 R8 裁剪；如需自动签名请设置以下环境变量）
#    RELEASE_KEYSTORE_PATH / RELEASE_KEYSTORE_PASSWORD / RELEASE_KEY_ALIAS / RELEASE_KEY_PASSWORD
./gradlew assembleRelease
```

---

## 安全与运维红线

- **不要**同时运行两个 QEMU 写入同一镜像（`haosctl` 已通过 `flock` 互斥锁防护，且显式关闭子进程锁 FD）。
- **不要**按字节搜索覆写原始镜像中的 `grubenv`（已改为通过 `mtools` 按路径读写 `::/EFI/BOOT/grubenv`）。
- **不要**将 QEMU Monitor 或 `haos_bridge.py` 暴露到局域网（仅允许绑定 `127.0.0.1`）。
- 破坏性命令（`stop` / `restart` / `reset` / `ports remove` / `mdns stop` / `swap off` / `protect off` / `sshd stop` / 危险 HMP 指令）受确认闸保护，需显式传 `--confirm <token>`。
- `sshd` 默认强制仅密钥认证（`PermitRootLogin=prohibit-password`、`PasswordAuthentication=no`、`KbdInteractiveAuthentication=no`）。

---

## 维护文档索引

- 协议契约：[TERMUX_CONTRACT.md](./TERMUX_CONTRACT.md)
- 后端维护：[BACKEND_MAINTENANCE.md](./BACKEND_MAINTENANCE.md)
- 前端维护：[FRONTEND_MAINTENANCE.md](./FRONTEND_MAINTENANCE.md)
- 变更日志：[CHANGELOG.md](./CHANGELOG.md)
- 字体许可：内置 `Noto Sans SC` 字体遵循 SIL Open Font License 1.1（见 `app/app/src/main/assets/fonts/OFL.txt`）；仓库主体代码协议沿用上游仓库约定。
