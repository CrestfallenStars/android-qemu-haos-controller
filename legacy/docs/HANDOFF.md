# HANDOFF：Android GUI 管理 Termux + QEMU + HAOS

> 面向接手模型/开发者。目标：在 **不打包/不自编译 QEMU** 的前提下，做一个简单的 Android App，通过 Termux 现成环境管理 HAOS 的启动、保活、设置、日志和 HomeKit mDNS。
>
> 生成时间：2026-12-11（设备/宿主本地时间）
> 工作区：`N:\Apps\WORKSPACE`
> 主要目录：`N:\Apps\WORKSPACE\termux-automation`（PC 侧脚本与工具）、`N:\Apps\WORKSPACE\android-haos-app`（本文档与 App 规格）

---

## 0. 先读什么

0. `TUTORIAL.md`：**从零复现的完整教程**（普通 Android 设备、Termux + QEMU + 完整 HAOS）。
1. 本文档（完整背景 + 现状 + 约束 + App 设计）。
2. `APP_SPEC.md`：App 功能/架构/权限/里程碑。
3. `TERMUX_CONTRACT.md`：App 与 Termux 的脚本/JSON 契约（建议直接照此实现）。
4. `config.example.json`：配置示例。
5. `CURRENT_STATE.md`：交接时的实时快照。
6. `ENVIRONMENT_FACTS.md`：**实测环境事实与对本交接的校正（先看这个）**。
7. 关键现有代码：
   - `termux-automation/_launch_fresh.sh`：当前 QEMU 启动脚本（最权威）。
   - `termux-automation/hk_mdns.c`：HomeKit 的 C 版 mDNS 响应器（当前在用）。
   - `termux-automation/hk_mdns_proxy.py`：Python/zeroconf 版（回退用，当前未运行）。
   - `termux-automation/termux.ps1`：PC 通过 SSH 驱动手机的脚本。
   - `termux-automation/HANDOFF.md`：DeepSeek 最早的历史交接（部分结论已被修正，见第 4 节）。

---

## 1. 一句话现状

- 手机（root，Android 9）上通过 Termux + QEMU 跑着 **HAOS**，当前 **HA Core 2026.4.1**、Supervisor 2026.12.2、Docker/containerd 正常。
- **HA Web UI：`http://192.168.1.100:8123/` 返回 200**。
- 两个 HomeKit Bridge 在 guest 内运行（端口 21064/21065）；由于 QEMU 用户态 NAT 挡住 guest 的 mDNS，手机侧跑了一个 **2.3 MB 的 C 语言 mDNS 响应器**，把两个桥以 `192.168.1.100:21064/21065` 重新广播到局域网，Apple Home 可发现。
- 当前 QEMU pid 6777，运行约 9h49m，RSS ~1.15 GB，CPU ~86%；宿主剩余磁盘 5.5 GB；swap 2 GB（文件）+ Android zram 1 GB。
- 用户现在要做的：一个**简单的 Android GUI**，只与 Termux 交互（启动/停止/状态/设置/日志/保活/mDNS），**不打包 QEMU**。

---

## 2. 硬件与网络

| 项 | 值 |
|---|---|
| 手机 | Pixel XL（props 被改），实际平台 sdm710，ARM64，3.76 GB RAM |
| Android | 9 / SDK 28，Magisk root（`su -c` 直接 uid=0，无弹窗） |
| 内核 | 4.9.194，无 KVM，只能 TCG |
| Wi-Fi | 192.168.1.100/24，网关 192.168.1.1（Huawei EchoLife ONT/光猫路由） |
| adb 序列号 | `device-serial` |
| adb 路径 | `N:\rea-tools\android\platform-tools\adb.exe` |
| Termux 包 | `com.termux`，uid 10697，SSH 端口 8022 |
| Termux HOME | `/data/data/com.termux/files/home` |
| HAOS 目录 | `~/haos`（= `/data/data/com.termux/files/home/haos`） |
| PC | 192.168.1.90（脚本宿主） |
| 旧 HA 实例 | 192.168.1.34（同 instance ID，当前 HTTP 000 不可达；若上线会与 mDNS/云端冲突） |
| iPad | 192.168.1.105（会查询 `_hap`，Apple Home 侧设备） |

---

## 3. 接入方式（给开发者/调试用）

### 3.1 SSH（当前有效）

PC 侧工作区 `N:\Apps\WORKSPACE\termux-automation`：

```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass -Force
cd N:\Apps\WORKSPACE\termux-automation
.\termux.ps1 status
.\termux.ps1 run .\_status_fresh.sh
```

- `config.json` 当前为 **user=root**（工作区副本；`C:\Users\user\Documents\deepseek-harness\...` 的原始副本是 u0_axxx）。
- 密钥：`keys/id_ed25519`（无口令）+ `keys/known_hosts`。
- 注意：手机重启后 sshd 不会自动启动；需要用 adb 兜底：
  ```powershell
  N:\rea-tools\android\platform-tools\adb.exe -s device-serial push .\_start_sshd.sh /data/local/tmp/start_sshd.sh
  adb -s device-serial shell chmod 755 /data/local/tmp/start_sshd.sh
  adb -s device-serial shell su -c /data/local/tmp/start_sshd.sh
  ```
  `_start_sshd.sh` 以 root 启动 Termux 的 sshd（`-o StrictModes=no -o PermitRootLogin=yes`），因为 Termux UI 可能被锁屏/被杀。

### 3.2 QEMU monitor

- 监听：`tcp:127.0.0.1:4444`（手机本地）。
- 连接（手机上）：
  ```bash
  exec 3<>/dev/tcp/127.0.0.1/4444
  printf 'info usernet\r\n' >&3
  timeout 3 cat <&3
  ```
- 常用 HMP：
  - `info usernet`（看 hostfwd）
  - `system_reset`（强制复位，解决 guest 关机卡住）
  - `hostfwd_add net0 tcp::<host>-:<guest>`
  - `hostfwd_remove net0 tcp::<host>`（注意 remove 不带 guest 端）

### 3.3 guest 串口

- QEMU 使用 `-chardev pipe,id=ser0,path=~/haos/work/ser`，配合 `work/ser.in` / `work/ser.out`。
- 输入：向 `~/haos/work/ser.in` 写一行；输出追加到 `~/haos/serial_fresh.log`。
- 登录：串口提示 `homeassistant login:` 时发送 `root`（无密码）得到 guest root shell。
- guest 登录后的 cwd 是 `/`，脚本里用绝对路径；不要假设 `~` 是 Termux 的 home。
- 常用：`_guest_send.sh`、`_show_tail.sh`、`_status_fresh.sh`。

### 3.4 HA Web

- `http://192.168.1.100:8123/`（当前 2026.4.1）。
- 注意：**2026.12.2 的核心监听 80**，8123 只是跳转；2026.4.1 监听 8123。
- `_launch_fresh.sh` 里同时写了 `8123→8123` 和 `8124→80`；但**当前运行实例没有 8124**（未生效），8123 是当前 UI。`8124→80` 要下次重启 QEMU 才会生效。

### 3.5 实测环境事实（必读，2026-12-11 校正）

- **没有** `ss`、`jq`、`busybox`；**有** `netstat`、`python3`、`tmux`、`clang`、`mtools`、`timeout`、`toybox`、`ip`、`curl`。
- `df -k /data` **只输出一行**，挂载点是 Magisk overlay（`/vendor/overlay/BluetoothHIDEnabler`）。不要按挂载点过滤，也不要假设 `NR==2`；用 `df -Pk /data | tail -1`。
- `netstat -c` 是**连续模式**，永不退出；只用 `netstat -ltn` / `-lun`，并套 `timeout`。
- `pgrep -f qemu-system-aarch64` 会匹配到**调用者自己的 shell**；正确做法是扫 `/proc/*/cmdline`，比较 `argv[0]` 的 basename。
- **当前运行实例**的 QEMU 命令行 hostfwd 只有 `8123/4357/1883`；`21064/21065` 是 monitor 运行时加的；`8124` 未生效。
- `haosctl status` 实测约 **2.7s**；App 轮询建议 **≥5s**。
- 详细实测与修正见 `ENVIRONMENT_FACTS.md`。

---

## 4. 当前架构

```
Android (root)
└─ Termux (bash, tmux, sshd, clang, python3)
   └─ tmux session "haos"
      └─ qemu-system-aarch64 (pid 6777)
         ├─ -M virt,gic-version=2
         ├─ -accel tcg,thread=single,tb-size=512
         ├─ -cpu cortex-a76 -smp 1 -m 2048
         ├─ -icount shift=3
         ├─ pflash: efi_code.img (ro) / efi_vars.img
         ├─ virtio-blk: haos_fresh.img (raw, discard=unmap)
         ├─ virtio-net: user net；运行实例 hostfwd 8123/4357/1883 + monitor 加的 21064/21065（8124 仅启动脚本，下次生效）
         ├─ chardev pipe: work/ser(.in/.out) → serial_fresh.log
         └─ monitor tcp:127.0.0.1:4444
   └─ tmux session "mon": ~30s 采样 monitor_fresh.log
   └─ hk_mdns (C, pid 28537, RSS ~2.3MB, adj -1000)
   └─ sshd (root, 8022)
```

- guest：HAOS，systemd，Docker/containerd，Supervisor，HA Core。
- guest 网络：10.0.2.15（slirp NAT）；guest 的 mDNS 只在 10.0.2.15 上广播，LAN 看不到。
- LAN 侧访问：只有 QEMU `hostfwd` 的端口可达（8123、21064、21065、4357、1883）。
- HAOS 内部：`hassio` 网桥 172.30.32.1/23，Docker 172.30.232.1/23。

---

## 5. 关键文件与镜像

`~/haos`（手机 Termux）：

| 文件 | 用途 |
|---|---|
| `haos_fresh.img` | **当前工作镜像**，32 GiB 虚拟，实际约 9.7 GB |
| `haos.qcow2` | 原始 HAOS 镜像，**不要动**（422 MB 实际） |
| `haos12b.img` | 旧的 12 GiB 实验镜像（649 MB 实际），可删但未删 |
| `efi_code.img` / `efi_vars.img` | UEFI 固件/变量，各 64 MB |
| `serial_fresh.log` | 当前 QEMU 串口日志（本轮） |
| `monitor_fresh.log` | 30s 采样：pid/log 大小/guest 时间/镜像大小/内存 |
| `work/ser.in` `work/ser.out` | 可交互串口管道 |
| `hk_mdns` / `hk_mdns.c` | 当前 C 版 HomeKit mDNS 响应器/源码 |
| `hk_mdns_proxy.py` | Python 回退版（未运行） |
| `hk_mdns.log` | C 响应器日志 |
| `ss_adj_orig*.txt` | 曾用于恢复 shadowsocks 优先级的记录 |

分区（`haos_fresh.img`，GPT）：

| # | 名称 | 大小 | 内容 |
|---|---|---|---|
| 1 | hassos-boot | 32 MiB | FAT：cmdline.txt、EFI/BOOT/bootaa64.efi、grub.cfg、grubenv |
| 2 | hassos-kernel0 | 24 MiB | squashfs（Image） |
| 3 | hassos-system0 | 256 MiB | erofs 只读根 |
| 4/5 | kernel1/system1 | 24/256 MiB | 空（slot B） |
| 6 | bootstate | 8 MiB | 无文件系统 |
| 7 | overlay | 96 MiB | ext4，label hassos-overlay |
| 8 | data | ~31 GiB | ext4，label hassos-data |

引导链：UEFI → GRUB（EFI/BOOT/bootaa64.efi）→ `linux (hd0,gpt2)/Image` + cmdline.txt。

`cmdline.txt` 当前内容（FAT 分区内）：

```
console=ttyAMA0 systemd.log_color=0 systemd.show_status=1 systemd.log_target=console systemd.journald.forward_to_console=1 nokaslr
```

`grubenv` 关键项：`A_OK=1`、`A_TRY`（启动时自增，HAOS 启动成功后自动归 0）、`MACHINE_ID=130d0e40418d43d6866d46bf055fdba3`。

**重要**：不要按内容搜索 grubenv；用 mtools 按路径写。详细历史坑见 `termux-automation/HANDOFF.md` 第 9/10 节（qcow2 偏移、字符串搜索毁 GRUB 等）。

---

## 6. 已确认的事实/排查结论（避免重复劳动）

### 6.1 “TCG 自旋”不是 QEMU 的随机 bug
- 现象：随机卡死、CPU 100%、IRQ 屏蔽、PC 固定、控制台饿死。
- 真相：宿主调度导致 guest 的虚拟时钟跳变，arch timer 中断风暴；`-icount shift=3` + `thread=single` 后消失。
- 本机最佳参数：`cortex-a76` + `gic-version=2` + `thread=single` + `smp 1` + `tb-size=512` + `-icount shift=3` + `-m 2048`。
- 纯下载/解包时 CPU 100% 不一定是自旋：看 `du` 是否增长、RX 是否流动、containerd CPU。

### 6.2 内存回收（LMKD）
- 宿主 3.76 GB；QEMU -m 2048 + Docker/HA 会把 MemAvailable 压到 ~100-200 MB。
- 之前 LMKD 杀掉 `com.termux`（连带 QEMU/sshd）。
- 解决：2 GB swapfile `/data/local/tmp/swapfile`（`dd` 预分配固定 2.0 GB，**不会增长**）+ 对 Termux/sshd/QEMU 设 `oom_score_adj=-1000`。
- swap 文件在手机重启后不会自动 swapon；App 启动时应检查/启用。

### 6.3 HAOS 备份恢复
- 备份 `a55da7c8` 仅 **45.6 MB**；恢复本身只读 ~52 MB、写 ~442 MB。
- 备份来自 HA 2026.4.1；Supervisor 为了匹配它，重新下载/解包了 `qemuarm-64-homeassistant:2026.4.1`（约 2.5 GB 磁盘增长、耗时约 1 小时）。
- 日志：`Partial-Restore a55da7c8 done`；`supervisor_config` 阶段因备份里没有 supervisor tar 而跳过。
- 结论：备份小 ≠ 恢复快；核心镜像版本切换会触发整包下载。Docker 层内容寻址，断线重试会复用已有层（不会从 0 开始）。

### 6.4 核心端口随版本变化
- 2026.12.2：核心监听 **80**，8123 是跳转（Location 到 80）。
- 2026.4.1：核心监听 **8123**。
- 因此启动脚本同时转发 `8123→8123` 和 `8124→80`；**当前运行实例只生效了 8123**，8124 要下次重启 QEMU 才可用。

### 6.5 重启/关机
- guest 内 `reboot` 的有序关机在 TCG 下可能 >5 分钟不结束；我们最终用 QEMU monitor `system_reset` 强制复位，之后启动正常。
- `A_TRY` 强制复位后到 2，**启动成功后自动归 0**，不会因多次重启掉 rescue。
- 强制复位后 HA 数据库提示 “could not validate sqlite3 shutdown cleanly”，属预期；HA 会结束未完成会话。
- 每次启动前（防御性）把 `A_TRY` 置 0；`_launch_fresh.sh` 已内置这个逻辑（当传入 cmdline 参数时）。

### 6.6 HomeKit（重点）
- 两个桥（都在 guest 内运行）：
  - `HASS Bridge`：端口 **21064**，`id=AA:BB:CC:DD:EE:FF`，`sh=EXAMPLE_TXT_1`，`c#=50`，`s#=1`，`ci=2`，`ff=0`，`sf=0`，`md=HASS Bridge`
  - `HASS Bridge EXAMPLE`：端口 **21065**，`id=AA:BB:CC:DD:EE:FF`，`sh=EXAMPLE_TXT_2`，`c#=14`，`s#=1`，`ci=2`，`ff=0`，`sf=0`，`md=HASS Bridge EXAMPLE`
- 配对状态在 guest 的 `/config/.storage/homekit.<entry_id>.state`（`.aids`/`.iids` 也在），**不需要重新配对**（前提是 Apple Home 里的配对还在）。
- 但 guest 的 mDNS 广播地址是 **10.0.2.15**（slirp），LAN 看不到；从 PC 做 mDNS 查询只看到 Yeelight 灯泡，没有 HASS Bridge。
- 已做的修复：
  - QEMU 转发 `21064`、`21065`（运行时 monitor + 启动脚本持久化）。
  - 手机侧 `hk_mdns`（C，RSS 2.3 MB）在 `wlan0` 上以相同服务名/TXT 重新广播，SRV/A 指向 `192.168.1.100:21064/21065`。
  - 验证：PC 的 `_hap._tcp.local` 查询能看到两个桥；iPad 也在查询 `_hap`。
- 这也是 QEMU 用户态 NAT 的根本限制：**mDNS 是组播**，端口转发/单播不解决发现。
- 不能走的路（已实测）：
  - macvlan on wlan0：`RTNETLINK: Operation not supported`（Qualcomm icnss/qcacld 驱动）。
  - `wlan0` 桥进 `br0`：需要 4-address/WDS，客户端驱动和 AP（Huawei EchoLife ONT）通常都不支持。
  - `passt`：仍是用户态 L4 转发，man page 明确 **IGMP/MLD proxying 未实现**，组播不转发；不是桥接方案。
- 真正“全网暴露”的选项：
  1. **TAP + 同网段 proxy ARP + mdns-repeater**（已确认 `/dev/tun` 可创建 TAP；需 root 配置转发/ARP/iptables；中继 1-2 MB C 程序）。
  2. **USB 以太网 + 真桥接**（最干净，需要硬件）。
- 当前选择：保持 **slirp + 端口转发 + C mDNS 响应器**；App 阶段不要改这个架构。

### 6.7 其他观察
- 每次启动有 `etc-hostname.mount` / `etc-hosts.mount: Read-only file system` 警告；HA 仍正常，暂未处理。
- systemd-timesyncd 经常超时（NTP），guest 时钟会跳；恢复后时区变为 +08:00。
- HA 日志里偶有 aiohttp 客户端 traceback（当前非致命，需观察）。
- HA 日志报 “Discovered another Home Assistant instance with the same instance ID ... 192.168.1.34”；旧设备目前不可达，若上线建议停掉。
- shadowsocks：曾因 LMKD 杀掉子进程；`1080` 当前**没有监听**（App 进程 9592/20495 存在，但 VPN 未连）；保护已解除，Android 会把 adj 调成 700。

---

## 7. 当前实时快照（2026-12-11 16:01 本地）

| 项 | 值 |
|---|---|
| QEMU | pid **6777**，运行 9:49:00，RSS ~1.15 GB，CPU ~86% |
| HA UI | `http://192.168.1.100:8123/` → **200** |
| 端口 | 8123 / 21064 / 21065 TCP 均可达 |
| HA | Core **2026.4.1**，Supervisor 2026.12.2，Docker/containerd 正常 |
| mDNS | `hk_mdns` pid **28537**，RSS **2316 KB**，adj **-1000**，Python 代理未运行 |
| 启动轮数 | rounds=3，reboots=1（日志累计） |
| A_TRY | 0（上次成功启动后归零） |
| 内存 | MemAvailable ~751 MB；SwapTotal 3.0 GB，SwapFree ~1.16 GB |
| 磁盘 | /data 剩余 **5.5 GB**；镜像实际 **9.685 GB** |
| 串口日志 | `serial_fresh.log`，约 1.57 MB |
| shadowsocks | 9592/20495 存在，adj 700，**1080 无监听** |

---

## 8. App 目标（本阶段）

做一个 **简单的 Android GUI**，只与 Termux 交互，不打包 QEMU：

- 启动/停止/重启 QEMU（调用 Termux 的 `haosctl` 脚本）。
- 状态：QEMU pid/运行时长、HA UI 200、端口、内存/磁盘/swap、A_TRY、日志尾部。
- 设置：镜像路径、内存、CPU、icount、smp、端口转发、mDNS 服务表、自启、保活、swap、OOM 保护、monitor。
- 保活：前台服务 + 通知 + WakeLock + WifiLock + MulticastLock + 电池白名单；开机自启。
- mDNS：管理 `hk_mdns`（启动/停止/reload），编辑服务表；不重写 mDNS 逻辑（除非后期试验 NsdManager）。
- 日志：串口/QEMU/mDNS/服务日志查看与分享。
- 高级：QEMU monitor 命令（`system_reset`、`hostfwd_add/remove`）。

**不做**：自编译/打包 QEMU、TAP 全暴露（可作为后续可选模式）、修改镜像分区/GRUB。

详见 `APP_SPEC.md` 与 `TERMUX_CONTRACT.md`。

---

## 9. 给接手模型的第一批动作

1. 读 `APP_SPEC.md`、`TERMUX_CONTRACT.md`、`config.example.json`。
2. 在手机上实现/验证 `haosctl`（Termux 侧），先用 shell 跑通 `status/start/stop/restart/logs/mdns reload`。
3. 把 `hk_mdns.c` 改成读取 `hk_mdns.services.json`（服务表），保持默认两个 HomeKit 桥；重编译并验证 LAN mDNS。
4. 搭 Android App 骨架（Kotlin，minSdk 28），先做前台服务 + 调用 `haosctl status --json` + 启动/停止 + 日志。
5. 加 BootReceiver、电池白名单、Wake/Wifi/Multicast lock。
6. 加设置页（配置 JSON 读写）与 mDNS 服务编辑。
7. 真机测试：冷启动、重启、锁屏、内存压力、Wi-Fi 切换、Apple Home 发现、HA UI 200。

---

## 10. 禁止/高风险操作

- 不要删除 `haos.qcow2`（唯一可信原始镜像）。
- 不要对 `haos_fresh.img` 做虚拟盘分区级缩容；只做镜像内清理 + `fstrim` + 离线 `qemu-img convert` 压实。
- 不要同时启动第二个 QEMU 写同一镜像。
- 不要依赖 guest 的 `reboot`（会卡）；停止/重启用 QEMU monitor。
- 不要按内容搜索修改 grubenv；用 mtools 按路径。
- 不要“全端口直通”；端口冲突 + 不解决 mDNS，且有安全风险。
- 不要在手机内存紧张时再跑 Python/zeroconf；用 C 响应器。
- 不要把旧 HA 实例（192.168.1.34）和本机同时开着同一 instance ID。

---

## 11. 参考命令速查

```bash
# 手机侧（root）
cd ~/haos
# 不要用 pgrep -f（会匹配调用者）；扫 /proc cmdline 的 argv0
for p in /proc/[0-9]*; do IFS= read -r -d '' a < "$p/cmdline" 2>/dev/null || continue; [ "${a##*/}" = qemu-system-aarch64 ] && echo "${p#/proc/}"; done
netstat -ltn | grep -E '8123|21064|21065|4444'   # 没有 ss
cat /proc/swaps
df -Pk /data | tail -1                          # 不要按挂载点过滤
tail -n 50 serial_fresh.log

# QEMU monitor
exec 3<>/dev/tcp/127.0.0.1/4444
printf 'info usernet\r\n' >&3
timeout 3 cat <&3

# guest 串口登录
printf 'root\n' > work/ser.in
tail -n 20 serial_fresh.log

# mDNS 验证（PC）
powershell -File N:\Apps\WORKSPACE\termux-automation\_mdns_query.ps1
```

---

## 12. 材料索引

| 材料 | 路径 |
|---|---|
| 从零教程 | `N:\Apps\WORKSPACE\android-haos-app\TUTORIAL.md` |
| 本交接 | `N:\Apps\WORKSPACE\android-haos-app\HANDOFF.md` |
| 实测环境与修正 | `N:\Apps\WORKSPACE\android-haos-app\ENVIRONMENT_FACTS.md` |
| App 规格 | `N:\Apps\WORKSPACE\android-haos-app\APP_SPEC.md` |
| Termux 契约 | `N:\Apps\WORKSPACE\android-haos-app\TERMUX_CONTRACT.md` |
| 配置示例 | `N:\Apps\WORKSPACE\android-haos-app\config.example.json` |
| 实时快照 | `N:\Apps\WORKSPACE\android-haos-app\CURRENT_STATE.md` |
| 现有启动脚本 | `N:\Apps\WORKSPACE\termux-automation\_launch_fresh.sh` |
| mDNS C 源码 | `N:\Apps\WORKSPACE\termux-automation\hk_mdns.c` |
| mDNS Python 回退 | `N:\Apps\WORKSPACE\termux-automation\hk_mdns_proxy.py` |
| 状态/监控脚本 | `_status_fresh.sh`、`_reboot_watch.sh`、`_host_disk.sh`、`_progress20.sh`、`_show_tail.sh` |
| guest 探针 | `_guest_*.sh`（串口发送/读取，登录 root 后使用） |
| 端口/重启操作 | `_repoint_8123*.sh`、`_forward_hk*.sh`、`_force_reset.sh` |
| 内存/保护 | `_setup_mem.sh`、`_protect_ss*.sh`、`_restore_ss*.sh` |
| 历史交接（DeepSeek） | `N:\Apps\WORKSPACE\termux-automation\HANDOFF.md` |
