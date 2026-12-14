<div align="center">

<h1>Home Assistant OS Android Manager</h1>

<p><strong>在不支持 KVM 的较老或闲置 Android 手机 / 平板上，简化部署完整版 Home Assistant OS（HAOS），含 Supervisor 与加载项商店。</strong><br/>
Termux + QEMU（aarch64）· Root / 非 Root 双模式 · 内置 mDNS 局域网广播透传 · 一键安装向导</p>

<p>
  <a href="https://github.com/CrestfallenStars/home-assistant-os-android-manager/releases"><img alt="最新版本" src="https://img.shields.io/github/v/release/CrestfallenStars/home-assistant-os-android-manager?include_prereleases&sort=semver&label=release"></a>
  <a href="https://github.com/CrestfallenStars/home-assistant-os-android-manager/actions/workflows/ci.yml"><img alt="CI" src="https://img.shields.io/github/actions/workflow/status/CrestfallenStars/home-assistant-os-android-manager/ci.yml?branch=main&label=CI"></a>
  <a href="./LICENSE"><img alt="License: Apache-2.0" src="https://img.shields.io/badge/License-Apache--2.0-blue"></a>
  <img alt="Android 9+ arm64-v8a" src="https://img.shields.io/badge/Android-9%2B%20%C2%B7%20arm64--v8a-3DDC84?logo=android&logoColor=white">
  <img alt="Home Assistant OS" src="https://img.shields.io/badge/Home%20Assistant%20OS-Supervisor%20%2B%20Add--ons-18BCF2?logo=homeassistant&logoColor=white">
  <img alt="Termux + QEMU" src="https://img.shields.io/badge/runtime-Termux%20%2B%20QEMU%20TCG-555555">
  <img alt="Root 或非 Root" src="https://img.shields.io/badge/mode-Root%20%7C%20Non--Root-6E56CF">
</p>

<p><a href="./README.md">English</a> · <b>简体中文</b></p>

</div>

---

**Home Assistant OS Android Manager** 可以把较老或闲置的安卓手机、平板（即使**不支持 KVM**）变成一台自托管智能家居主机，运行**官方完整版 Home Assistant OS**——完整包含 Supervisor、加载项商店、原生备份与标准 HAOS/Core 更新，无需额外购置树莓派或迷你主机。

项目由两层轻量组件构成：

- **HAOS 控制器**：Kotlin / Material 3 安卓应用，提供一键向导部署、虚拟机控制、状态监控、性能趋势图与实时日志。
- **Termux 控制层**：`haosctl` v3.1 及配套脚本，负责 QEMU 生命周期、镜像下载与准备、配置校验、端口转发和 `hk_mdns` 局域网广播；全部业务配置集中在单一 `app.config.json` 中。

App 不打包、也不自行编译 QEMU；QEMU、UEFI 固件与工具均直接来自 Termux 官方软件包。

### 核心亮点

- **完整版 Home Assistant OS（无需 KVM，老旧设备可用）**：运行官方完整版 HAOS，包含 Supervisor、加载项商店、标准 HAOS/Core 更新与原生备份，并针对 4 GB 档老旧设备自动调优内存与 QEMU TCG 缓存（`memory_mb=1536–2048`、`tb-size=256`）。
- **Root / 非 Root 双模式**：非 Root 模式通过 Termux `RUN_COMMAND` 与本机鉴权桥接（`127.0.0.1:18443`）运行（可选配合 Shizuku 一键保活）；Root 模式额外提供宿主 Swap 与 OOM 防杀保护。
- **一键式 S0–S7 安装与接管向导**：只读通道探测 → 环境体检 → 自动拉取最新 `haos_generic-aarch64` 正式版（或接管已有 `haos.img`）→ 可断点续跑的后台部署 → 实时启动里程碑跟踪。
- **内置 mDNS 局域网广播透传（`hk_mdns` + 自动探测并应用）**：突破 QEMU 用户态 NAT 隔离，通过 `hk_mdns`（RFC 6762/6763）与一键「自动探测并应用」将 HAOS 内部 mDNS 服务广播透传到手机 Wi-Fi 局域网，让 HA Companion 以及你在 HA 中自行启用的 mDNS 集成（如 HomeKit Bridge）可直接被局域网自动发现。

> [!NOTE]
> **运行预期与实测设备**
> - **项目定位**：面向**不支持 KVM 的较老安卓设备**提供简化的完整版 HAOS 一键部署方案。由于采用 QEMU TCG 软件模拟，首次初始化（30–90 分钟，含自动扩容与 Supervisor 拉取 Core）和冷启动（10–20 分钟）需要一定耐心；但**启动完成后，日常自动化、仪表盘及各类加载项 / 集成长期运行通常稳定可靠**。
> - **实测设备**：主力开发与长期运行验证设备为 **4 GB RAM 骁龙 710（SDM710）** 手机，并在 **三星 Galaxy S10（Exynos）** 上做过基础验证；受限于手头设备数量，尚未覆盖更多机型，欢迎社区反馈体验或提交机型适配。

## 目录

- [工作原理](#工作原理)
- [如何选择：非 Root vs Root](#如何选择非-root-vs-root)
- [运行前提](#运行前提)
- [快速上手（安装向导）](#快速上手安装向导)
- [手动 / 命令行安装](#手动--命令行安装)
- [功能概览](#功能概览)
- [适用边界与常见替代](#适用边界与常见替代)
- [常见问题与排障](#常见问题与排障)
- [安全与隐私](#安全与隐私)
- [构建与测试](#构建与测试)
- [文档索引](#文档索引)
- [开源协议](#开源协议)

## 工作原理

```mermaid
flowchart LR
    subgraph Phone["Android 设备（arm64）"]
        App["HAOS 控制器 App（界面 + 前台服务）"]
        subgraph Termux["Termux"]
            Bridge["haos_bridge.py 监听 127.0.0.1:18443"]
            Ctl["haosctl"]
            QEMU["QEMU aarch64 TCG 运行 Home Assistant OS"]
            MDNS["hk_mdns 响应器"]
        end
    end
    LAN["局域网设备：浏览器、HA Companion、苹果家庭"]

    App -- "Root 模式：su -c" --> Ctl
    App -- "非 Root 模式：RUN_COMMAND + Bearer Token" --> Bridge
    Bridge --> Ctl
    Ctl --> QEMU
    Ctl --> MDNS
    LAN -- "端口转发 8123、21064 ..." --> QEMU
    MDNS -. "组播 224.0.0.251:5353" .-> LAN
```

HAOS 运行在 QEMU 用户态（slirp）网络中。局域网设备通过手机 Wi-Fi IP 上的转发端口访问它，内置 `hk_mdns` 负责将 HAOS 内部的 mDNS 服务广播（如 HA 网页以及你在 HA 中自行启用的 HomeKit Bridge 等服务）透传到局域网。

## 如何选择：非 Root vs Root

向导会先以**只读方式**探测可用通道（不弹 `su` 框、不申请权限），由你选定模式后再申请对应授权。

| | **非 Root**（Termux 桥接） | **非 Root + Shizuku**（Android 11+） | **Root**（Magisk / KernelSU / APatch） |
|---|---|---|---|
| 是否需要解锁 / Root | 不需要 | 不需要 | 需要 |
| 一次性配置 | 在 Termux 开启 `allow-external-apps = true` + 授予 `RUN_COMMAND` | 同左，并保持 Shizuku 运行 | 授予本应用 `su` |
| 启停 / 重启、日志、安装器、mDNS | ✓ | ✓ | ✓ |
| 宿主 Swap 与 OOM 防杀（`oom_score_adj`） | — | — | ✓（默认 2 GB Swap） |
| Android 12+ 幽灵进程限制 | 手动（开发者选项 / ADB） | 一键解除 | 一键解除 |
| 本应用 + Termux 电池白名单 | 手动 | 一键（两者同时） | 手动 |
| 内存建议 | 6 GB+ 更宽裕；4 GB 设备仅警告不拦截，可尝试轻量配置 | 同非 Root | 4 GB 自动配 2 GB Swap 可长期稳跑 |
| 适合人群 | 不想折腾 Root 的普通手机用户 | Android 11+ 未 Root、希望省心保活的用户 | 已 Root 设备及 4 GB 档老旧手机 |

非 Root 模式下，Termux `RUN_COMMAND` 仅用于冷启动 `haos_bridge.py`；后续所有通信走 `127.0.0.1:18443`，使用 `0600` 权限 256-bit Bearer Token 鉴权、子命令白名单与 `shell=False` 约束。

## 运行前提

| 项目 | 要求 |
|---|---|
| Android | Android 9（API 28）及以上，**arm64-v8a**（App 的 targetSdk 为 34） |
| Termux | 从 [F-Droid](https://f-droid.org/packages/com.termux/) 或 [GitHub Releases](https://github.com/termux/termux-app/releases) 安装（**不要**使用已停更的 Google Play 版），装好后先打开一次完成初始化。Root 与非 Root 模式**均依赖** Termux。 |
| 内存 | 安装器对 `≤ 4400 MB` 设备会自动调优（`memory_mb=1536–2048`、`tb-size=256`）。**Root 模式**：4 GB 设备自动配 2 GB Swap 即可长期稳跑。**非 Root 模式**：6 GB+ 更宽裕；4 GB 设备（内核通常上报约 3.6–3.8 GB，高于 3500 MB 拦截线）仅提示警告而非拦截，可尝试轻量配置。 |
| 可用存储 | **全新安装**：建议 ≥ 16 GB，最低 10 GB（完整运行后通常占用约 9–12 GB）。**接管已有镜像**：最低仅需约 1.5 GB 可用空间。 |
| 网络与供电 | 手机需与局域网设备处于同一 Wi-Fi；建议长期插电运行。 |

> [!IMPORTANT]
> **Android 12+ 后台保活清单**（防止系统在后台回收 Termux / QEMU）：
> 1. 将 **HAOS 控制器与 Termux 都**加入电池优化白名单（本应用可在「设置 → 高级设置 → 电池优化白名单」申请，Termux 在系统应用设置中放行，或用 Shizuku 一键配置两者）。
> 2. 解除**幽灵进程（子进程）限制**：Android 14+ 打开「开发者选项 → 停用子进程限制」；Android 12–13 可在电脑上执行一次 ADB 命令（见[常见问题](#常见问题与排障)）；Root 或 Shizuku 可在 App 内一键解除。
> 3. 在带自启动管理的系统（MIUI/HyperOS、EMUI、ColorOS 等）中允许 HAOS 控制器与 Termux 自启动，并避免点击 Termux 通知栏上的 **Exit**。

## 快速上手（安装向导）

1. **安装 Termux**（F-Droid 或 GitHub Releases 版）并至少打开一次。
2. **安装 HAOS 控制器**：从 [Releases](https://github.com/CrestfallenStars/home-assistant-os-android-manager/releases) 下载 `haos-controller-<版本>.apk`（`-debug.apk` 包名为 `com.haos.ctl.debug`，可与正式版共存）。
3. **打开 App**，五步可视化向导会自动启动：

   | 步骤 | 内容 |
   |---|---|
   | **1 · 模式** | 选择非 Root 或 Root。选非 Root 时，先在 Termux 执行下方命令，再授予 `RUN_COMMAND` 权限；Android 11+ 可选连接 Shizuku 一键完成保活配置。 |
   | **2 · 体检** | 只读预检 CPU 架构、Android 版本、内存、可用存储与已有安装。检测到已有 `haos.img` 时可选择**接管现有环境**、**仅升级脚本**或**备份后重装**，绝不静默覆盖。 |
   | **3 · 镜像** | 自动下载最新官方 `haos_generic-aarch64` 正式版（可填 GitHub 下载加速前缀或自定义直链），或导入本地 `.qcow2.xz` / `.img.xz` / `.raw.xz` / `.qcow2` / `.img` / `.raw` 文件；内存与 Swap 自动按设备推荐。 |
   | **4 · 部署** | 经 SHA-256 校验部署内置 Termux 脚本，随后在 Termux 独立后台会话中执行可断点续跑的安装流水线，中断后可从已下载部分续传。 |
   | **5 · 启动** | 实时跟踪串口启动里程碑（UEFI → 内核 → 首次扩容 → Supervisor → 就绪）直至 Home Assistant 返回 HTTP 200。 |

   非 Root 模式需要在 Termux 中执行一次的命令（向导内也支持一键复制）：

   ```bash
   mkdir -p ~/.termux && (grep -q '^allow-external-apps *= *true' ~/.termux/termux.properties 2>/dev/null || echo 'allow-external-apps = true' >> ~/.termux/termux.properties) && termux-reload-settings
   ```

4. **打开 Home Assistant**：在局域网任意设备访问 `http://<手机局域网 IP>:8123`（或在 App 中点「打开 HA 网页」），完成 HA 初始引导。

> [!TIP]
> - **下载加速前缀**：「镜像源 / 下载加速前缀」用于填写 GitHub 下载代理（如 `https://gh-proxy.com/`），请勿填入 Termux APT 源；默认 APT 源不可达时，安装器会自动回退清华（TUNA）与中科大（USTC）镜像。
> - **导入本地镜像**：先在 Termux 中执行一次 `termux-setup-storage` 获取存储读取权限，再在文件选择器通过「内部存储」选择文件，或手动输入路径（如 `/sdcard/Download/haos_generic-aarch64-<版本>.qcow2.xz`）。
> - **开机自启**：开启「开机自动启动 HAOS」后由本应用直接完成（`BootReceiver` → 前台服务 → `haosctl start`），**无需安装 Termux:Boot**；安装后请至少手动打开一次应用以便系统投递开机广播。

## 手动 / 命令行安装

<details>
<summary><b>完全在 Termux 命令行中安装与管理（无需 App）</b></summary>

命令行方式与 App 向导共用同一套可断点续跑的 S0–S7 安装引擎（运行在名为 `haos_install` 的后台 `tmux` 会话中）。

```bash
# 1. 安装基础依赖（QEMU、mtools、tmux、clang 等会在 S2 自动安装）
pkg update && pkg upgrade -y
pkg install -y git python

# 2. 复制控制脚本到 ~/haos
git clone https://github.com/CrestfallenStars/home-assistant-os-android-manager.git
cd home-assistant-os-android-manager
mkdir -p ~/haos
cp termux/haosctl termux/haosctl_cfg.py termux/haosctl_install.py termux/haos_bridge.py termux/hk_mdns.c ~/haos/
chmod 755 ~/haos/haosctl ~/haos/haosctl_cfg.py ~/haos/haosctl_install.py ~/haos/haos_bridge.py

# 3. 先执行环境体检，再启动后台安装
~/haos/haosctl install preflight
~/haos/haosctl install start
~/haos/haosctl install status                  # 查看阶段与下载进度（JSON）
tail -n 200 ~/haos/work/install.log            # 查看最近安装日志（或 tail -f 实时跟踪）
```

`install start` 常用参数：

| 参数 | 说明 |
|---|---|
| `--mirror <前缀>` | 镜像下载用的 GitHub 加速前缀 |
| `--image-url <URL>` / `--image-file <路径>` | 使用自定义直链或本地镜像替代最新正式版 |
| `--mem-mb <N>` / `--swap-mb <N>` | 覆盖自动推荐的虚拟机内存 / Swap |
| `--existing-policy takeover\|scripts_only\|backup_reinstall` | 已存在 `haos.img` 时必须显式指定 |
| `--resume` | 从中断处断点续跑 |
| `--no-boot` | 完成准备工作但不自动启动 HAOS |

日常管理命令：

```bash
~/haos/haosctl status                         # 可读状态（加 --json 输出 JSON）
~/haos/haosctl start
~/haos/haosctl stop --confirm stop-qemu       # 优先 ACPI 优雅关机
~/haos/haosctl restart --confirm stop-qemu    # 按最新 app.config.json 重建 QEMU
~/haos/haosctl logs serial 200
~/haos/haosctl doctor                         # 依赖、固件、配置与磁盘自检
```

`app.config.json` 在首次安装时自动生成，并根据本机自适应 CPU 型号、TCG 缓存大小与空闲 monitor 端口。完整字段与退出码见 [`config.example.json`](./config.example.json) 与 [CLI / JSON 接口契约](./docs/zh/TERMUX_CONTRACT.md)。

</details>

## 功能概览

| 页面 | 功能 |
|---|---|
| **概览** | 启停、重启（按最新配置重建 QEMU）、复位、HA 网页实时状态、QEMU 内存 / Swap 与宿主资源，以及可自定义拖拽排序与开关的暗色画布性能监控趋势图。 |
| **服务** | **自动探测并应用**会扫描 HAOS 内部广播的 mDNS 服务（如 HomeKit Bridge），自动补齐端口转发并重载局域网广播。 |
| **日志** | 按字节偏移增量读取串口与 mDNS 日志，支持后台语法着色、全屏切换、回到底部按钮、仅清屏（不改动宿主原文件）与 FileProvider 分享。 |
| **设置** | QEMU 参数（`memory_mb`、`smp`、`cpu`、`swap_mb`、`icount`、`accel`）；启动与保活开关；端口转发编辑器；**环境安装与修复**；**外观**（语言、主题、字体、字号缩放、概览排序）；**高级设置**（环境自检、快速 / 深入网络与 DNS 诊断、电池白名单、Android 12+ 子进程限制、虚拟磁盘**回收未使用空间**、QEMU HMP monitor、原始 mDNS 服务表）。 |

默认端口转发：`8123`（HA 网页）、`8124 → 80`、`21064–21065`（预留给 HA 可选的 HomeKit Bridge 集成）、`4357`（Supervisor observer），以及默认关闭的 `1883`（MQTT）。

## 适用边界与常见替代

| 场景 | 运行机制与推荐实践 |
|---|---|
| **软件模拟性能** | 基于 QEMU TCG 模拟，首次初始化与冷启动较慢，但启动完成后日常自动化、仪表盘与各类加载项 / 集成通常稳定流畅；重度本地 AI 或视频转码建议使用专用主机。 |
| **网络与局域网发现** | HAOS 运行在 QEMU 用户态 NAT（IPv4）后。**内置 `hk_mdns` 已解决 HAOS 出站 mDNS 服务广播向局域网的透传**（覆盖 HA 网页以及你在 HA 内启用的 HomeKit Bridge 等依赖 mDNS 的服务）；其他局域网集成（ESPHome、Hue、米家、MQTT 等）按 IP 或 MQTT 接入即可稳定使用。 |
| **USB / 蓝牙外设** | 不直通手机本机 USB 与蓝牙，推荐使用 HA 生态成熟的网络替代方案：PoE/Wi-Fi 网络型 Zigbee 协调器、ESPHome 蓝牙代理或远端 Zigbee2MQTT。 |
| **备份与固定 IP** | 建议在路由器中为手机绑定 **DHCP 固定 IP**，并在 HAOS 内使用原生 SMB/NFS 网络存储或云端备份插件定期做异地备份。 |

## 常见问题与排障

<details>
<summary><b>首次启动为什么需要较长时间？</b></summary>

在 QEMU TCG 软件模拟下，首次启动需要完成 HAOS 数据分区自动扩容、重启一次，并由 Supervisor 拉取解包 Home Assistant Core，**30–90 分钟**属正常现象（之后常规启动约 **10–20 分钟**）。可在向导「启动」步骤查看阶段进度，或在 **日志** 页查看实时串口输出。若串口日志提示进入 rescue / emergency 救援模式，确认设置中已开启「启动前自动重置 A_TRY 计数」，然后点击 **重启**。

</details>

<details>
<summary><b>Android 12+ 后台运行一段时间后被系统停掉</b></summary>

请按[运行前提](#运行前提)完成电池白名单与子进程限制配置。Android 12–13 在无 Root 且无 Shizuku 时，可通过电脑 ADB 执行一次解除命令：

```bash
adb shell "/system/bin/device_config set_sync_disabled_for_tests persistent"
adb shell "/system/bin/device_config put activity_manager max_phantom_processes 2147483647"
adb shell settings put global settings_enable_monitor_phantom_procs false
```

可在「设置 → 高级设置 → Android 12+ 子进程限制」随时查看生效状态。

</details>

<details>
<summary><b>如何访问加载项（Add-on）端口或解决端口冲突？</b></summary>

- **加载项与依赖 mDNS 的服务（如 HomeKit Bridge）**：对在 HAOS 内广播 mDNS 的服务，直接运行「服务 → 自动探测并应用」即可自动补齐端口转发并将 mDNS 广播透传到局域网；其他加载项（如 MQTT `1883`、Zigbee2MQTT 等）在「设置 → 端口转发」添加或启用规则后重启 HAOS 生效。
- **启动报端口冲突（退出码 5）**：说明手机上其他应用占用了某个宿主端口（如 `21064` 或 `4357`）。在「设置 → 端口转发」中仅修改该条规则的**宿主端口**（保持 guest 端口不变）后重试。请勿修改 `8123` 宿主端口，以免影响内置 HA 网页就绪探测。

</details>

<details>
<summary><b>手机切换 Wi-Fi 或 IP 变化后客户端连不上 / 搜不到</b></summary>

- 请确认手机与客户端处于同一 Wi-Fi / VLAN，且路由器未开启 AP / 客户端隔离。
- `hk_mdns` 启动时会绑定当时的手机 IP；IP 变化后请在「设置 → 高级设置 → 仅重载 mDNS」（或命令行 `haosctl mdns reload`）重载一次。在路由器为手机设置 DHCP 固定 IP 可一劳永逸。
- 长期运行后若想释放镜像空间，可在 HAOS 运行时执行「设置 → 高级设置 → 虚拟磁盘 → 回收未使用空间」。

</details>

## 安全与隐私

- **纯本地控制、零遥测**：HAOS 控制器与 Termux 间的所有通信均在设备本机完成，应用不收集也不上传任何遥测数据。
- **加固的非 Root 桥接**：`haos_bridge.py` 仅绑定 `127.0.0.1:18443`，强制 `0600` 权限 256-bit Bearer Token 常量时间校验、严格 `haosctl` 子命令白名单与 `shell=False` 执行约束。
- **确认闸与原子写入**：破坏性命令均需显式 `--confirm <token>`，配置与 mDNS 服务表先完整校验再原子替换。

更多底层传输架构、运维约束与安全细节（如 `monitor`、`sshd`、`flock` 互斥隔离等），请参阅 [docs/zh/BACKEND_MAINTENANCE.md](./docs/zh/BACKEND_MAINTENANCE.md) 与 [docs/zh/TERMUX_CONTRACT.md](./docs/zh/TERMUX_CONTRACT.md)。

## 构建与测试

构建 APK 时 Gradle 会自动执行 `syncTermuxAssets`，将 `termux/*` 与 SHA-256 `manifest.json` 打入 `assets/termux/`。

```bash
# 后端回归测试（需要 clang 与 python3）
python3 -m unittest -v tests/test_backend.py

# Android JVM 单元测试与 APK 构建（需要 JDK 17 与 Android SDK 34）
cd app
./gradlew testDebugUnitTest
./gradlew assembleDebug      # 包名 com.haos.ctl.debug
./gradlew assembleRelease    # 包名 com.haos.ctl，启用 R8
# 可选签名环境变量：RELEASE_KEYSTORE_PATH / RELEASE_KEYSTORE_PASSWORD / RELEASE_KEY_ALIAS / RELEASE_KEY_PASSWORD
```

<details>
<summary><b>目录结构</b></summary>

```text
.
├── .github/workflows/           # CI 测试与打 tag 触发的 GitHub Release 构建
├── app/                         # Android 应用（Kotlin，Material 3，minSdk 28 / targetSdk 34）
├── termux/                      # Termux 控制层，构建时自动打入 APK
│   ├── haosctl                  # Bash 统一控制入口（v3.1.0）
│   ├── haosctl_cfg.py           # 配置校验与原子读写
│   ├── haosctl_install.py       # 可断点续跑的 S0–S7 安装引擎
│   ├── haos_bridge.py           # 非 Root 模式本机 Bearer Token 桥接
│   ├── hk_mdns.c                # RFC 6762/6763 mDNS 局域网广播透传响应器（C）
│   └── hk_mdns.services.txt     # 默认 mDNS 服务表
├── tests/test_backend.py        # 后端回归测试（25 项）
├── docs/en · docs/zh            # 接口契约与维护文档
├── config.example.json          # app.config.json 示例
├── hk_mdns.services.example.txt # mDNS 服务表示例
├── legacy/                      # 1.0 之前的历史脚本与笔记归档（运行时不使用）
├── LICENSE · NOTICE             # Apache-2.0 协议与第三方署名
└── CHANGELOG.md · CHANGELOG.zh-CN.md
```

</details>

## 文档索引

| 主题 | 中文 | English |
|---|---|---|
| CLI / JSON 接口契约 | [TERMUX_CONTRACT](./docs/zh/TERMUX_CONTRACT.md) | [TERMUX_CONTRACT](./docs/en/TERMUX_CONTRACT.md) |
| 后端维护手册 | [BACKEND_MAINTENANCE](./docs/zh/BACKEND_MAINTENANCE.md) | [BACKEND_MAINTENANCE](./docs/en/BACKEND_MAINTENANCE.md) |
| 前端维护手册 | [FRONTEND_MAINTENANCE](./docs/zh/FRONTEND_MAINTENANCE.md) | [FRONTEND_MAINTENANCE](./docs/en/FRONTEND_MAINTENANCE.md) |
| 变更日志 | [CHANGELOG.zh-CN.md](./CHANGELOG.zh-CN.md) | [CHANGELOG.md](./CHANGELOG.md) |
| 历史归档（仅供参考，不是教程） | [legacy/README.md](./legacy/README.md) | — |

## 致谢

- 感谢 [KSHRN](https://github.com/KSHRN) 对 v3.1 Termux 控制层、非 Root 桥接、S0–S7 安装引擎和 Material 3 前端架构的重要贡献。
- 感谢 Google Antigravity 在开发整合、调试排错、双语本地化和发布自动化方面的协助。

## 开源协议

- 本项目代码采用 **[Apache License 2.0](./LICENSE)** 开源，版权与第三方署名见 **[NOTICE](./NOTICE)**。
- 内置中文字体（`Noto Sans SC`）单独遵循 **[SIL Open Font License 1.1](./app/app/src/main/assets/fonts/OFL.txt)**。

<div align="center"><sub>本项目为独立社区项目，与 Home Assistant 官方无隶属或背书关系；「Home Assistant」商标归其所有者所有。</sub></div>
