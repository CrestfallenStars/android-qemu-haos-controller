# Android QEMU HAOS Controller

一个轻量的 **Android GUI + Termux 控制层**，用于管理在已 Root Android 设备（Termux + QEMU `aarch64`）上运行的 **Home Assistant OS (HAOS)** 虚拟机及局域网 mDNS/HomeKit 服务发现。

> **设计原则**：Android App 仅作为薄控制前端，不打包、不内置 QEMU 二进制，所有核心逻辑通过 Termux 侧单一入口 `haosctl` 执行，配置集中保存在 `app.config.json`。

---

## 核心特性

- **现代 Material 3 界面**：浅色 / 深色双主题（跨重建快照交叉淡入过渡）、紧致顶栏与状态胶囊、Material 3 胶囊底栏、KPI 指标卡片与内存/Swap 进度条。
- **完整的生命周期控制**：启动、优雅关机 / 强制停止、配置生效式完整重启（重建 QEMU 进程）、快速热复位（`system_reset`）、开机自启、防双 QEMU `flock` 互斥锁。
- **局域网 mDNS / HomeKit 广播（`hk_mdns` v3）**：极简 C 实现，支持 11 字段 HomeKit 与 4 字段通用 DNS-SD 服务表、MTU 拆包、RFC 6762 QU 位与单播/组播合规应答、防反射放大去重、退出 Goodbye（TTL=0）广播、原子校验替换（`haosctl mdns set`）与容器内自动探测。
- **增量日志与后台高亮**：按字节偏移增量拉取串口 / mDNS 日志，后台线程语法着色、平滑全屏过渡动画、FileProvider 安全分享。
- **Android 9–14 完整适配**：`minSdk 28` / `targetSdk 34`，内置 Android 12+ 幽灵进程限制（Phantom Process Killer）自动检测与一键解除（`haosctl phantom disable` & 高级工具页）。
- **诊断与维护工具**：环境自检（`doctor`）、快速/深入 DNS 网络诊断（`diag network [--deep]`）、在线 `fstrim` 稀疏镜像空间回收、端口转发编辑器与受确认闸保护的 QEMU Monitor（HMP）。

---

## 目录结构

```text
.
├── app/                         # Android 应用源码（Kotlin + Material 3，targetSdk 34）
├── termux/
│   ├── haosctl                  # Termux 侧唯一控制入口（Bash，v3.0.0）
│   ├── haosctl_cfg.py           # 配置校验与原子读写助手（无 jq 依赖）
│   ├── hk_mdns.c                # RFC 6762/6763 局域网 mDNS 响应器源码（C）
│   └── hk_mdns.services.txt     # 示例服务表
├── scripts/
│   └── start_haos_generic.sh    # 独立通用 QEMU 启动参考脚本
├── tests/
│   └── test_backend.py          # C / Python / Bash 后端自动化回归测试
├── config.example.json          # app.config.json 配置模板
├── hk_mdns.services.example.txt # mDNS 服务表模板
├── TERMUX_CONTRACT.md           # App 与 Termux 的 CLI/JSON 契约文档
└── CHANGELOG.md                 # 版本变更记录
```

---

## 快速部署

### 1. 前置条件

- 已 Root（Magisk / KernelSU）的 Android 9+（API 28+）设备
- 已安装 [Termux](https://termux.dev/)，并在 Termux 中安装依赖：
  ```bash
  pkg update && pkg install -y qemu-system-aarch64-headless qemu-utils tmux curl net-tools mtools python clang openssh
  ```
- 已准备 `~/haos/haos.img`（raw 稀疏镜像）、`~/haos/efi_code.img` 与 `~/haos/efi_vars.img`

### 2. 部署 Termux 控制层

```bash
mkdir -p ~/haos
cp termux/haosctl termux/haosctl_cfg.py termux/hk_mdns.c ~/haos/
cp config.example.json ~/haos/app.config.json
cp hk_mdns.services.example.txt ~/haos/hk_mdns.services.txt
chmod +x ~/haos/haosctl ~/haos/haosctl_cfg.py

# 编译 mDNS 响应器
clang -O2 -Wall -Wextra -Wshadow -o ~/haos/hk_mdns ~/haos/hk_mdns.c

# 初始化并校验配置
su -c "/data/data/com.termux/files/home/haos/haosctl doctor"
```

### 3. 构建 Android APK

项目内置 Gradle Wrapper，支持开箱构建与环境变量签名：

```bash
cd app

# 运行单元测试
./gradlew testDebugUnitTest

# 构建 Debug APK
./gradlew assembleDebug

# 构建 Release APK（开启 R8 压缩与资源裁剪）
# 如需自动签名，设置环境变量：
#   RELEASE_KEYSTORE_PATH / RELEASE_KEYSTORE_PASSWORD / RELEASE_KEY_ALIAS / RELEASE_KEY_PASSWORD
./gradlew assembleRelease
```

---

## 安全与运维红线

- **不要**同时运行两个 QEMU 写入同一镜像（`haosctl` 已通过 `flock` 互斥锁防护）。
- **不要**对原始镜像执行字节搜索覆写 `grubenv`（已改为通过 `mtools` 按路径读写）。
- **不要**将 QEMU Monitor 暴露到局域网（仅允许 `tcp:127.0.0.1:<port>`）。
- 破坏性命令（`stop` / `restart` / `reset` / `ports remove` / `mdns stop` / `swap off` / `protect off` / `sshd stop`）默认受确认闸保护，需显式传 `--confirm <token>`。
- `sshd` 默认仅允许密钥登录（`PermitRootLogin=prohibit-password`、`PasswordAuthentication=no`）。

---

## 测试

```bash
# 后端回归测试（编译 hk_mdns.c + 校验 haosctl_cfg.py + 测试 haosctl）
python3 -m unittest -v tests/test_backend.py

# Android JVM 单元测试
cd app && ./gradlew testDebugUnitTest
```

## License

[MIT](./LICENSE)
