# Home Assistant OS Android Manager

[English](./README.md) | 简体中文

用于在 `arm64-v8a` Android 设备上通过 Termux 与 QEMU（`aarch64` TCG 模拟）部署并管理完整版 Home Assistant OS（HAOS）的轻量化控制端与 Termux 运行层，附带局域网 mDNS / HomeKit 服务广播转发。

Android 应用只负责薄前端交互，不打包也不自编译 QEMU 二进制。所有虚拟机生命周期、镜像准备、配置校验、端口转发与 mDNS 广播逻辑都集中在 Termux 侧统一入口 `haosctl`（v3.1），业务配置以单一 `app.config.json` 为准。

## 适用场景与实际预期

本项目适合把闲置的 Android 9-14 手机或平板变成一台独立的 Home Assistant OS 主机（完整包含 Supervisor、Add-on、HomeKit Bridge 与常规系统更新），无需额外购置树莓派或迷你主机。

基于 QEMU TCG 纯软件模拟的真实运行预期如下：

- 已配置好的 HAOS 镜像常规启动到网页就绪通常需要 10-20 分钟。
- 首次部署后的初次启动（包含数据分区自动扩容重启，以及 Supervisor 拉取并解包 Home Assistant Core）需要约 30-90 分钟，取决于闪存与网络速度。
- 启动完成后可稳定用于自动化、仪表盘、MQTT 与 HomeKit 桥接。建议设备至少具备 4 GB 内存与 10 GB 以上可用存储空间。

## 运行前提

- Android 9.0（API 28）及以上，`arm64-v8a` 架构
- 从 [F-Droid](https://f-droid.org/packages/com.termux/) 或 [GitHub Releases](https://github.com/termux/termux-app/releases) 安装的 Termux（不要使用已停止维护的 Google Play 版本；Root 与非 Root 模式均依赖 Termux）
- 可选：Magisk / KernelSU / APatch（用于 Root 模式），或 Android 11+ 上的 Shizuku（用于在非 Root 模式下自动完成省电白名单与幽灵进程限制解除）

## 启动模式对比

安装向导会先以只读方式检测本机可用通道，由用户明确选择模式后再申请对应权限，避免不必要或重复的授权弹窗：

| 能力项 | Root 模式（`su` -> Termux） | 非 Root 模式（Termux 桥接） | 非 Root + Shizuku（Android 11+） |
|---|---|---|---|
| QEMU / HAOS 启停、重启、日志 | 支持 | 支持 | 支持 |
| S0-S7 一键安装与镜像准备 | 支持 | 支持 | 支持 |
| 局域网 mDNS / HomeKit 广播（`hk_mdns`） | 支持 | 支持 | 支持 |
| 宿主机 Swap 文件与 OOM 防杀保护 | 支持 | 不支持 | 不支持 |
| Android 12+ 幽灵进程限制解除 | 一键解除 | 手动（开发者选项 / ADB） | 一键解除 |
| 本应用 + Termux 双省电白名单 | 手动 / Root | 手动 | 一键配置 |

非 Root 模式通过 Termux `RUN_COMMAND` 拉起仅监听 `127.0.0.1:18443` 的本机桥接守护进程 `haos_bridge.py`，采用 `0600` 权限 256-bit 随机 Bearer Token 鉴权、子命令白名单与 `shell=False` 执行约束。

## 安装与使用

### 方式一：应用内置安装向导（推荐）

1. 从 F-Droid 或 GitHub Releases 安装 Termux，并至少打开一次完成初始环境解压。
2. 前往 [GitHub Releases](https://github.com/CrestfallenStars/home-assistant-os-android-manager/releases) 下载并安装最新 APK。
3. 打开 HAOS 控制器，按向导步骤操作：
   - 选择 Root 或非 Root 模式（非 Root 模式需先按提示在 Termux 内执行一次 `allow-external-apps = true`，再授予 `RUN_COMMAND` 权限）。
   - 执行环境体检并原子部署内置 Termux 脚本（带 SHA-256 校验）。
   - 自动下载最新 `haos_generic-aarch64` 正式镜像（可选填镜像加速前缀）或导入本地已下载镜像。检测到已有 `haos.img` 时绝不静默覆盖，可选择接管现有环境、仅更新脚本或备份后重装。
   - 实时跟踪串口启动里程碑（`boot.stage`）直至 Home Assistant 返回 HTTP 200。

### 方式二：手动部署 Termux 控制层

```bash
mkdir -p ~/haos
cp termux/haosctl termux/haosctl_cfg.py termux/haosctl_install.py termux/haos_bridge.py termux/hk_mdns.c ~/haos/
cp config.example.json ~/haos/app.config.json
cp hk_mdns.services.example.txt ~/haos/hk_mdns.services.txt
chmod +x ~/haos/haosctl ~/haos/haosctl_cfg.py ~/haos/haosctl_install.py ~/haos/haos_bridge.py

# 编译局域网 mDNS 响应器
clang -O2 -Wall -Wextra -Wshadow -o ~/haos/hk_mdns ~/haos/hk_mdns.c

# 执行环境自检
~/haos/haosctl doctor
```

早期从零手动配置 QEMU 的历史教程归档见 [legacy/docs/TUTORIAL.md](./legacy/docs/TUTORIAL.md)。

## 功能概览

- **概览**：主启停 / 重建重启 / 复位控制、HA 网页状态、QEMU 内存与宿主机资源卡片、未配置状态下的冷启动淡红引导提醒；支持在外观设置中拖拽排序和开关各面板，并提供可自定义的性能监控面板（CPU、QEMU 常驻/换出内存、宿主机内存/Swap、换出压力占比、服务与端口健康度、串口日志速率、存储与镜像趋势图）。
- **服务**：进入 HAOS 内部自动探测 mDNS 服务、补齐缺失的端口转发并重载局域网广播，支持查看当前已生效的服务列表。
- **日志**：基于字节偏移的增量串口与 mDNS 日志读取，后台线程着色、平滑全屏、回到底部快捷按钮、仅清屏不改动宿主机原始日志文件、FileProvider 安全分享。
- **设置**：QEMU 运行参数（内存、vCPU、CPU 型号、Swap、icount、线程模型）、开机自启 / 唤醒锁 / sshd 开关、端口转发编辑器、带实时状态胶囊的独立「环境安装与修复」卡片、「外观」（中英文切换、零重建原地深浅色过渡、内置 Noto Sans SC 与系统字体切换、字号缩放与首页排序）以及「高级设置」（环境自检、网络/DNS 诊断、电池白名单、幽灵进程限制、虚拟磁盘 `fstrim`、QEMU HMP 监控、原始 mDNS 服务表编辑）。

## 目录结构

```text
.
├── .github/workflows/           # CI 自动化测试与 Release 发布流水线
├── app/                         # Android 应用源码（Kotlin，Material 3，minSdk 28 / targetSdk 34）
│   ├── gradlew / gradle/        # Gradle Wrapper
│   └── app/src/test/            # Android JVM 单元测试（CoreLogicTest.kt）
├── termux/                      # 编译期自动同步打入 APK assets/termux/ 的控制脚本
│   ├── haosctl                  # Termux 侧统一控制入口（Bash，v3.1.0）
│   ├── haosctl_cfg.py           # 配置校验与原子读写助手
│   ├── haosctl_install.py       # 可断点续跑的 S0-S7 安装状态机
│   ├── haos_bridge.py           # 非 Root 模式 127.0.0.1 认证桥接守护进程
│   ├── hk_mdns.c                # RFC 6762/6763 局域网 mDNS 响应器（C，v3）
│   └── hk_mdns.services.txt     # 默认 mDNS 服务表模板
├── tests/
│   └── test_backend.py          # 后端自动化回归测试（25 项）
├── docs/
│   ├── en/                      # 英文契约与维护文档
│   └── zh/                      # 简体中文契约与维护文档
├── legacy/                      # 已归档的早期历史脚本与文档（不再参与运行时调用）
├── config.example.json          # app.config.json 配置示例
├── hk_mdns.services.example.txt # mDNS 服务表示例
├── CHANGELOG.md                 # 英文变更日志
└── CHANGELOG.zh-CN.md           # 简体中文变更日志
```

## 构建与测试

构建 APK 时 Gradle 会自动执行 `syncTermuxAssets`，将 `termux/*` 连同 SHA-256 `manifest.json` 打入 `assets/termux/`。

```bash
# 1. 后端回归测试（需要 clang 与 python3）
python3 -m unittest -v tests/test_backend.py

# 2. Android JVM 单元测试（需要 JDK 17 与 Android SDK 34）
cd app && ./gradlew testDebugUnitTest

# 3. 构建 Debug APK（包名 com.haos.ctl.debug，可与正式版共存）
./gradlew assembleDebug

# 4. 构建 Release APK（启用 R8 裁剪，包名 com.haos.ctl）
#    如需自动签名请设置环境变量：
#    RELEASE_KEYSTORE_PATH / RELEASE_KEYSTORE_PASSWORD / RELEASE_KEY_ALIAS / RELEASE_KEY_PASSWORD
./gradlew assembleRelease
```

## 运维与安全约束

- 禁止两个 QEMU 实例同时写入同一磁盘镜像（`haosctl` 使用 `flock` 互斥锁保护生命周期与串口操作，并在拉起后台进程前显式关闭锁 FD）。
- 禁止按原始偏移搜索覆写 `grubenv`（统一经由 `mtools` 按路径读写 `::/EFI/BOOT/grubenv`）。
- QEMU Monitor 与 `haos_bridge.py` 仅允许监听 `127.0.0.1`，禁止暴露到局域网。
- 破坏性 CLI 命令（`stop`、`restart`、`reset`、`ports remove`、`mdns stop`、`swap off`、`protect off`、`sshd stop` 及危险 HMP 命令）受确认闸保护，需显式传入 `--confirm <token>`。
- Termux `sshd` 默认仅允许密钥登录（`PasswordAuthentication=no`、`KbdInteractiveAuthentication=no`）。

## 文档索引

- 接口契约：[docs/zh/TERMUX_CONTRACT.md](./docs/zh/TERMUX_CONTRACT.md) | [English](./docs/en/TERMUX_CONTRACT.md)
- 后端维护：[docs/zh/BACKEND_MAINTENANCE.md](./docs/zh/BACKEND_MAINTENANCE.md) | [English](./docs/en/BACKEND_MAINTENANCE.md)
- 前端维护：[docs/zh/FRONTEND_MAINTENANCE.md](./docs/zh/FRONTEND_MAINTENANCE.md) | [English](./docs/en/FRONTEND_MAINTENANCE.md)
- 变更日志：[CHANGELOG.zh-CN.md](./CHANGELOG.zh-CN.md) | [English](./CHANGELOG.md)
- 历史归档：[legacy/README.md](./legacy/README.md)
- 字体许可：内置 Noto Sans SC 遵循 SIL Open Font License 1.1（见 [OFL.txt](./app/app/src/main/assets/fonts/OFL.txt)）

## 致谢

- 感谢 [KSHRN](https://github.com/KSHRN) 对 v3.1 Termux 控制层、非 Root 桥接守护进程、S0-S7 安装引擎与 Material 3 前端架构的重要贡献。
- 感谢 Google Antigravity 在开发整合、调试排错、双语本地化与发布自动化过程中的协助。
