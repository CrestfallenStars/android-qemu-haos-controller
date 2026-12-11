# 教程：在普通 Android 设备上用 Termux + QEMU 运行完整 HAOS

> 目标：从零开始，在一台 **arm64、无 KVM** 的 Android 手机上，用 Termux + QEMU（TCG）运行**完整版 Home Assistant OS**（Supervisor + Add-on 商店），并完成首次启动、Web UI、保活、重启/备份，以及可选的 HomeKit 局域网发现。
>
> 这不是“理论可行”的清单，而是按本机实测流程整理的**可复现教程**。HAOS/QEMU 版本会变，文中标注了哪些地方需要按你的版本调整。
>
> 配套材料：`android-haos-app/` 下的 `HANDOFF.md`、`ENVIRONMENT_FACTS.md`、`TERMUX_CONTRACT.md`、`reference/`。

> **操作约定**：下面所有代码块都可以**整段复制到 Termux**执行；文件创建/修改优先由命令完成（`cat > file <<'EOF'`、`printf > file`、`python3 - <<'PY'`、`mcopy`）。
> 必须手工的地方会明确给出 **路径 + 具体操作**。核心路径中只有三处：
> 1. 可选的 HomeKit `hk_mdns.c` 常量修改（第 10.2 节，路径和字段已写清）；
> 2. HAOS 首次 onboarding（浏览器操作）；
> 3. 在 Apple Home 里删除旧 iPad 的旧配件（App 内操作）。
> 高级 TAP 模式、以及自动挑选镜像失败时的 URL 备选，见对应章节。

---

## 0. 实测基线与预期

| 项 | 实测值（可作参考） |
|---|---|
| 手机 | Pixel XL（props 被改），实际 sdm710，ARM64，3.76 GB RAM |
| Android | 9 / SDK 28，Magisk root |
| 虚拟化 | 无 KVM，纯 TCG 软件模拟 |
| Termux | F-Droid/GitHub 版；QEMU 11.1.4；`qemu-img`、`mtools`、`tmux` |
| HAOS | 18.4 系列镜像；首次启动的 HA Core 2026.12.2（恢复备份后为 2026.4.1） |
| QEMU 参数 | `-M virt,gic-version=2 -accel tcg,thread=single,tb-size=512 -cpu cortex-a76 -smp 1 -m 2048 -icount shift=3` |
| guest 磁盘 | 32 GiB 虚拟；实际约 9–10 GB（HA + Supervisor + 镜像） |
| 首次启动到 multi-user | guest 时间约 2.5–4 分钟；真实时间约 7–15 分钟 |
| Supervisor/核心镜像下载+解包 | 在 TCG 下约 **30–90 分钟**（取决于网络/版本） |
| Web UI | `http://<手机IP>:8123/`（2026.4.1）或经 `8124→80`（2026.12.2） |
| 宿主内存 | 2 GB guest + 2 GB swapfile；MemAvailable 常在 100–700 MB |
| 宿主存储 | 建议至少 **16 GB 空闲**；实际镜像会增长到 ~10 GB |

**诚实的预期**
- TCG 单核模拟很慢：首次启动、拉镜像、升级都要等；不要用“卡了 2 分钟”判断失败。
- 4 GB 内存是下限；6–8 GB 会舒服很多。3 GB 设备建议 `-m 1536` 并接受更高的 guest OOM 风险。
- **强烈建议 root（Magisk）**：swap、`oom_score_adj`、TAP/桥接都需要 root；无 root 可以跑 QEMU 用户网络，但保活和内存压力下更脆弱。
- 完整 HAOS ≠ 只跑一个 HA Core 容器；Supervisor、Docker、Add-on 都要能起来，才算成功。

---

## 1. 前置条件

### 硬件
- arm64 Android 手机/平板（不支持 32 位）。
- RAM ≥ 4 GB（推荐 6–8 GB）。
- 空闲存储 ≥ 16 GB（镜像实际会增长；见第 3 节）。
- Wi-Fi 与手机在同一局域网；能访问互联网（拉 HA 镜像/容器）。

### 软件
- Termux（从 F-Droid 或 GitHub Releases 安装；Play Store 版本过旧）。
- 可选：Termux:Boot（开机自启）、OpenSSH（PC 远程调试）、adb（救援）。
- root：Magisk（推荐）；没有 root 也能启动 QEMU，但第 8/10 节的高级能力受限。

### 不需要
- 不需要 KVM、不需要解锁引导、不需要自定义内核、不需要 USB 直通。
- 不需要在手机上编译 QEMU（Termux 包已提供）。

---

## 2. Termux 准备

打开 Termux，执行：

```bash
pkg update
pkg install qemu-system-aarch64-headless qemu-utils mtools tmux openssh curl python clang xz-utils
```

> 包名以 `pkg search qemu` 为准；关键是拿到 `qemu-system-aarch64` 和 `qemu-img`。
> `clang` 只在第 10 节编译 mDNS 响应器时需要；只跑 HAOS 可以不装。

验证：

```bash
qemu-system-aarch64 --version
qemu-img --version
command -v mtype mcopy mdir
tmux -V
ls "$PREFIX/share/qemu/" | grep -i edk2
```

保活基础（root）：

```bash
termux-wake-lock
su -c "dumpsys deviceidle disable"
```

可选 SSH（PC 调试）：

```bash
pkg install openssh
sshd
# 默认端口 8022；把 PC 公钥写入 ~/.ssh/authorized_keys
```

Android 电池优化：在系统设置里把 Termux 设为“不优化/允许后台”。有 root 时可设：

```bash
su -c "cmd deviceidle whitelist +com.termux"
```

---

## 3. 获取并准备 HAOS 镜像

### 3.1 下载正确的镜像

在 Termux 里直接运行下面整段；它会从 GitHub Releases 自动挑一个 aarch64 的 QEMU/UTM 资产并下载：

```bash
mkdir -p ~/haos && cd ~/haos
URL=$(python3 - <<'PY'
import json, urllib.request
d = json.load(urllib.request.urlopen('https://api.github.com/repos/home-assistant/operating-system/releases/latest'))
for a in d['assets']:
    n = a['name']
    if 'aarch64' in n and (n.endswith('.qcow2.xz') or n.endswith('.img.xz') or n.endswith('.qcow2')):
        print(a['browser_download_url'])
        break
PY
)
echo "URL=$URL"
curl -LO "$URL"
# 如果是 .xz，解压
for f in haos_*.xz; do [ -e "$f" ] && xz -dk "$f"; done
ls -lh haos_*
```

- **不要**用 x86_64 的 `haos_ova-*.qcow2`；要 aarch64 的 generic 镜像。
- 如果自动选中的资产不是你想要的形式（qcow2/img），打开 release 页面复制链接，手动 `URL='...'` 再执行 `curl -LO "$URL"`；后续步骤不变。

### 3.2 转成 raw 稀疏镜像

```bash
cd ~/haos
SRC=$(ls haos_*.qcow2 haos_*.img 2>/dev/null | head -1)
echo "SRC=$SRC"
qemu-img info "$SRC"
qemu-img convert -O raw -S 4k "$SRC" haos.raw
qemu-img info haos.raw
du -h haos.raw
```

- 必须用 `qemu-img convert`，**不要**把 qcow2 文件的前 N 字节直接拷贝当 guest 数据（qcow2 的宿主偏移与 guest 偏移无关）。
- `haos.raw` 表观 32 GiB，实际约 400–600 MB；之后会随 guest 写入增长。
- 原始下载文件保留不动，作为“唯一可信源”。

### 3.3 存储规划（重要）

- HAOS 的 data 分区是 31 GiB 虚拟；QEMU 用 `discard=unmap`，guest 实际写多少，宿主才长多少。
- 运行完整 HA + 若干 add-on 后，宿主实际占用常见在 **9–12 GB**。
- 因此：**至少留 16 GB 空闲**；运行期间监控 `df -Pk /data`。
- **不建议**为了省空间去缩虚拟盘（改 GPT + ext4），风险高；优先清理旧镜像/add-on、guest 内 `fstrim`，离线 `qemu-img convert` 压实。

---

## 4. 准备 UEFI 固件与引导文件

### 4.1 UEFI 固件

```bash
cd ~/haos
cp "$PREFIX/share/qemu/edk2-aarch64-code.fd" efi_code.img
# vars 用 64 MiB；有 edk2-aarch64-vars.fd 就复制，没有就创建全零 64 MiB
if [ -f "$PREFIX/share/qemu/edk2-aarch64-vars.fd" ]; then
  cp "$PREFIX/share/qemu/edk2-aarch64-vars.fd" efi_vars.img
else
  dd if=/dev/zero of=efi_vars.img bs=1M count=64
fi
```

### 4.2 cmdline.txt（关键）

HAOS 默认写的是 `console=ttyS0 console=tty0`；在 QEMU `virt` 上 aarch64 的串口是 **ttyAMA0**，`ttyS0` 不存在。把它改成：

```text
console=ttyAMA0 systemd.log_color=0 systemd.show_status=1 systemd.log_target=console systemd.journald.forward_to_console=1 nokaslr
```

HAOS 的 boot 分区是 FAT，起点 1 MiB。先确认：

```bash
mdir -i "haos.raw@@1048576" ::/
mcopy -o -i "haos.raw@@1048576" ::/cmdline.txt cmdline.orig.txt
printf '%s\n' 'console=ttyAMA0 systemd.log_color=0 systemd.show_status=1 systemd.log_target=console systemd.journald.forward_to_console=1 nokaslr' > cmdline.txt
mcopy -o -i "haos.raw@@1048576" cmdline.txt ::/cmdline.txt
mtype -i "haos.raw@@1048576" ::/cmdline.txt
```

### 4.3 grubenv（A_TRY）

GRUB 每次启动把 `A_TRY` 自增；到 3 就只进 rescue。启动成功后 HAOS 会把它归 0，但**实验前建议防御性重置**。

```bash
mcopy -o -i "haos.raw@@1048576" ::/EFI/BOOT/grubenv grubenv
python3 - <<'PY'
from pathlib import Path
import re
p = Path('grubenv')
b = p.read_bytes()
b2, n = re.subn(rb'A_TRY=\d', b'A_TRY=0', b)
assert n == 1, f'A_TRY not found exactly once: {n}'
assert len(b2) == 1024, f'grubenv must stay 1024 bytes: {len(b2)}'
p.write_bytes(b2)
print('A_TRY=0 written')
PY
mcopy -o -i "haos.raw@@1048576" grubenv ::/EFI/BOOT/grubenv
```

- **不要**按内容搜索整个镜像去找 grubenv；`bootaa64.efi` 二进制里也有同样的字符串，会写坏引导器。用 mtools 按路径。
- `MACHINE_ID` 保持镜像原样；HAOS 首次启动会自己写。

---

## 5. 启动 QEMU

### 5.1 启动脚本

直接复制下面整段命令到 Termux，它会创建 `~/haos/start_haos.sh`：

```bash
cat > ~/haos/start_haos.sh <<'SCRIPT'
#!/data/data/com.termux/files/usr/bin/bash
set -u
cd ~/haos || exit 1

IMG=haos.raw
LOG=serial.log
PIPE=work/ser

termux-wake-lock 2>/dev/null || true
su -c "dumpsys deviceidle disable" >/dev/null 2>&1 || true
su -c "sync; echo 3 > /proc/sys/vm/drop_caches" >/dev/null 2>&1 || true

mkdir -p work
: > "$LOG"
rm -f "$PIPE.in" "$PIPE.out"
mkfifo "$PIPE.in" "$PIPE.out"
cat "$PIPE.out" >> "$LOG" &
PUMP=$!

qemu-system-aarch64 \
  -M virt,gic-version=2 \
  -accel tcg,thread=single,tb-size=512 \
  -cpu cortex-a76 -smp 1 -m 2048 \
  -icount shift=3 \
  -drive if=pflash,format=raw,readonly=on,file=efi_code.img \
  -drive if=pflash,format=raw,file=efi_vars.img \
  -drive file="$IMG",format=raw,if=none,id=hd0,cache=writeback,discard=unmap \
  -device virtio-blk-pci,drive=hd0,bootindex=0 \
  -device virtio-rng-pci \
  -netdev user,id=net0,hostfwd=tcp::8123-:8123,hostfwd=tcp::8124-:80,hostfwd=tcp::21064-:21064,hostfwd=tcp::21065-:21065 \
  -device virtio-net-pci,netdev=net0,romfile="" \
  -chardev pipe,id=ser0,path="$PIPE" \
  -serial chardev:ser0 \
  -display none \
  -monitor tcp:127.0.0.1:4444,server,nowait >> "$LOG" 2>&1 &

QPID=$!
sleep 2
su -c "echo -1000 > /proc/$QPID/oom_score_adj" 2>/dev/null || true
wait $QPID
kill $PUMP 2>/dev/null || true
SCRIPT
chmod +x ~/haos/start_haos.sh
```

启动（放 tmux，脱离 SSH/终端）：

```bash
mkdir -p ~/haos/work
tmux new-session -d -s haos "bash ~/haos/start_haos.sh"
```

### 5.2 参数解释（为什么是这些）

- `-M virt,gic-version=2`：QEMU 的 arm64 virt 机器；GICv2 在本机比 v3 稳定。
- `-accel tcg,thread=single,tb-size=512`：纯软件模拟；单线程 + `icount` 配合，避免宿主调度造成的虚拟时钟跳变。
- `-cpu cortex-a76`：比 a53 多走一些指令（本机实测更好）；没有 LSE 等扩展时也能兼容。
- `-smp 1`：单 vCPU；多核在 TCG 下收益小、复杂度高。
- `-m 2048`：HAOS + Supervisor + Docker 的建议下限；小内存设备见第 8 节。
- `-icount shift=3`：**关键**。让 guest 时间随指令数推进，避免“定时器中断风暴/随机卡死”；代价是 guest 时间比真实时间慢。
- `pflash`：UEFI code（只读）+ vars（可写）。
- `virtio-blk`：`cache=writeback,discard=unmap`，让 guest 的 TRIM 能还给宿主。
- `virtio-rng`：给 guest 提供熵，避免启动卡住。
- `-netdev user`：用户态 NAT；`hostfwd` 把宿主端口转到 guest。
  - `8123→8123`：HA 2026.4.x 的 Web UI。
  - `8124→80`：HA 2026.12.x 的核心监听 80（8123 只是跳转）；备用入口。
  - `21064/21065`：HomeKit Bridge（如果你用 HomeKit）。
- `-device virtio-net-pci,...,romfile=""`：避免 iPXE ROM 干扰启动。
- `chardev pipe` + `serial`：可交互串口；输出追加到 `serial.log`。
- `-display none`：无图形；用串口/Web UI。
- `monitor tcp:127.0.0.1:4444`：仅本机可连，用于 `system_reset`、`hostfwd_add`。

---

## 6. 首次启动与串口

### 6.1 看日志

```bash
tail -f ~/haos/serial.log
```

正常顺序：UEFI → GRUB → kernel → systemd → `Reached target Multi-User System` → `Welcome to Home Assistant` / `homeassistant login:`。

### 6.2 串口登录 guest

当出现 `homeassistant login:` 时，向管道写：

```bash
printf 'root\n' > ~/haos/work/ser.in
```

然后 `tail -n 30 ~/haos/serial.log`，应看到 guest root shell（`#`）。guest 登录后的 cwd 是 `/`，脚本里用绝对路径。

### 6.3 首次启动的“重启”是正常的

HAOS 首次启动会准备数据分区，完成后**主动重启一次**；这不是崩溃。让它自己走完，不要重复启动 QEMU。

### 6.4 A_TRY 与 rescue

- GRUB 启动时 `A_TRY` 自增；成功启动后 HAOS 会归 0。
- 如果 `A_TRY=3`，只会进 `Slot A (rescue shell)`；此时停 QEMU，用第 4.3 节把 `A_TRY=0`，再启动。
- 每次实验前重置是防御性做法；正常使用不需要。

### 6.5 判断“是否真的在跑”

- 串口日志持续增长；
- 宿主机 `MemAvailable`/swap 有变化；
- `du -m haos.raw` 增长（不代表成功，但说明在写）；
- 最终判据：HA UI 返回 **HTTP 200**（不是端口监听）。

---

## 7. 访问 HA Web UI

### 7.1 先在本机验证

```bash
curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8123/
```

- 200：直接可用。
- 302 且 `Location: http://<host>/`（去端口）：说明核心监听 80，8123 是跳转；用 `http://<手机IP>:8124/`（前提是 `8124→80` 已生效）。
- 000：核心未起、端口未转发、或 QEMU 未运行。

### 7.2 从 PC 访问

```text
http://<手机IP>:8123/
# 若 302 到端口 80：
http://<手机IP>:8124/
```

在浏览器完成 onboarding（创建账号）或恢复旧设备备份。

### 7.3 端口转发的真相

- QEMU 的 `hostfwd` 是**单播**端口映射；不是把 guest 放进局域网。
- 查看运行时真实转发（QEMU monitor）：

```bash
exec 3<>/dev/tcp/127.0.0.1/4444
printf 'info usernet\r\n' >&3
timeout 3 cat <&3
```

- 启动脚本里的转发要等 QEMU 重启才生效；运行中用 monitor `hostfwd_add` 添加的只对当前实例有效。

---

## 8. 保活与内存（4 GB 设备的关键）

### 8.1 2 GB swapfile

```bash
su -c '
SWAP=/data/local/tmp/swapfile
if [ ! -f "$SWAP" ]; then
  dd if=/dev/zero of="$SWAP" bs=1M count=2048
  chmod 600 "$SWAP"
  mkswap "$SWAP"
fi
swapon "$SWAP" 2>/dev/null || true
cat /proc/swaps
'
free -m
```

- swapfile 是**预分配固定大小**，使用量增长不会让文件继续变大。
- 手机重启后不会自动 swapon；需要 App/启动脚本重新执行。

### 8.2 防 LMKD

- `termux-wake-lock`。
- `su -c "dumpsys deviceidle disable"`。
- QEMU 启动后：

```bash
su -c "echo -1000 > /proc/<qemu_pid>/oom_score_adj"
```

- Termux/sshd 也可设 `-1000`；但 Android 的 ActivityManager 可能再次改 App 的 adj。
- 实测：不保护时，`MemAvailable` 低到 ~100 MB 会把 `com.termux` 杀掉，连带 QEMU/sshd；保护 + swap 后稳定很多。

### 8.3 内存不够怎么办

- 优先：加 swap、减少后台 App、保护 QEMU/Termux。
- 次选：`-m 1536`（HA + Supervisor 可能更吃紧；注意 guest OOM）。
- 不建议：把 `-m` 降到 1 GB 以下跑完整 HAOS。

---

## 9. 停止、重启、备份、升级

### 9.1 停止/重启

不要在 guest 里等 `reboot`（TCG 下关机可能 >5 分钟）。用 QEMU monitor：

```bash
exec 3<>/dev/tcp/127.0.0.1/4444
printf 'system_reset\r\n' >&3   # 强制复位（重启）
# 或
printf 'quit\r\n' >&3           # 直接退出 QEMU
```

- `system_reset` 后 HAOS 会重新启动；`A_TRY` 自增，成功后归 0。
- 强制复位后 HA 可能提示数据库未正常关闭，属预期；HA 会结束未完成会话。

### 9.2 备份恢复

- HA 的备份包可能很小（几十 MB），但恢复时如果备份来自不同 HA Core 版本，Supervisor 会**重新下载对应核心镜像**（可能 1–2 GB），在 TCG 下耗时很长。
- Docker 层是内容寻址的；断线重试会复用已下载层，不会从 0 开始。
- 备份里通常不含 Docker 镜像；旧设备的“14 GB 实际占用”大部分是镜像/运行时，不在备份包里。

### 9.3 升级

- HA Core 升级 = 下载/解包新的核心镜像；在 TCG 下可能 30–90 分钟。
- 注意：2026.12.x 核心监听 **80**，旧版监听 **8123**；升级/降级后端口会变，确保 `8123→8123` 和 `8124→80` 都在。
- 升级前留足磁盘（镜像会多一份）；升级后旧的 core 镜像可能还在，可按需清理。

---

## 10. 网络与 HomeKit（可选/进阶）

### 10.1 为什么 HomeKit 默认不可用

- QEMU `user` 网络是 NAT：guest 是 `10.0.2.15`，LAN 看不到 guest 的 **mDNS 组播**（`224.0.0.251:5353`）。
- HomeKit 的发现（`_hap._tcp`）和地址解析都依赖 mDNS；端口转发只解决单播 TCP 可达，不解决“被发现”。
- SSDP/UPnP、部分广播发现同理。

### 10.2 方案 A：slirp + 端口转发 + mDNS 响应器（HomeKit 够用）

1. QEMU 转发 HomeKit 端口（本教程已含 `21064/21065`；以你的桥实际端口为准）。
2. 在 guest 里查出 HomeKit 桥的 mDNS 信息（`id`、`sh`、`c#`、`s#`、端口）：
   - 在 guest 的 serial root shell 里运行一个 zeroconf 浏览（HA 容器里有 `zeroconf`）：
     ```bash
     docker exec -i homeassistant python3 - <<'PY'
     from zeroconf import Zeroconf, ServiceBrowser
     import time
     class L:
         def add_service(self, zc, t, n):
             i = zc.get_service_info(t, n)
             if i:
                 print("NAME:", n, "PORT:", i.port, "ADDR:", i.parsed_addresses())
                 print("PROPS:", {k.decode(): (v.decode() if v else None) for k, v in i.properties.items()})
         def update_service(self, *a): pass
         def remove_service(self, *a): pass
     zc = Zeroconf(); ServiceBrowser(zc, "_hap._tcp.local.", L()); time.sleep(8); zc.close()
     PY
     ```
   - 记录 `NAME`/`PORT`/`id`/`sh`/`c#`/`s#`；把这些值填进 `hk_mdns.c` 的服务表。
3. 在手机 LAN 侧用一个小的 mDNS 响应器，以**相同的服务名/TXT**重新广播，SRV/A 指向 `<手机IP>:<端口>`。参考实现：`reference/hk_mdns.c`（C，约 2 MB RSS）。
4. 验证（PC）：

```powershell
# 向 224.0.0.251:5353 查询 _hap._tcp.local，应看到 HASS Bridge
# 可用 dns-sd / Bonjour / 或项目里的 _mdns_query.ps1
```

5. Apple Home 重新发现；配对状态在 guest 的 `.storage/homekit.*.state`，配对还在时通常能直接重连。

**手工步骤（可选，仅在使用 C 响应器时）**
- 路径：`~/haos/hk_mdns.c`
- 操作：先确保有编辑器（`pkg install nano`），然后 `nano ~/haos/hk_mdns.c`，找到 `static const bridge_t bridges[2] = { ... }`。每个 `{...}` 的字段顺序是：
  `name, md, id, c, s, ff, ci, sf, sh, port`。
  把第 2 步抓到的 `NAME`/`md`/`id`/`c#`/`s#`/`ff`/`ci`/`sf`/`sh`/`PORT` 对应替换进去。
- 保存（Ctrl-O、Enter、Ctrl-X），然后整段运行：
  ```bash
  cd ~/haos
  clang -O2 -Wall -o hk_mdns hk_mdns.c
  pkill -x hk_mdns 2>/dev/null || true
  nohup ./hk_mdns > hk_mdns.log 2>&1 &
  ```
- 如果服务多于两条，需要同时调整数组大小和 `build_packet`/公告里的循环；当前模板是 2 条。

**注意**：mDNS 响应器是静态广播；HA 里增删 HomeKit 实体导致 `c#`/`s#` 变化时，要更新记录并重启响应器。

### 10.3 方案 B：TAP + proxy ARP + mdns-repeater（全网暴露）

> 本节是**高级可选**，不是首次复现必需。它需要改 guest 网络配置；建议先完整跑通第 1–9 节，再考虑。涉及手工配置的地方会在文中标出。

适合“所有端口/所有发现协议都要暴露”。前提：
- 内核支持 TAP：`/dev/tun` 存在，`ip tuntap add dev tap0 mode tap` 成功（很多 Android 内核支持；本机已验证）。
  - 若 `ip tuntap` 提示找不到 `/dev/net/tun`：`mkdir -p /dev/net; ln -sf /dev/tun /dev/net/tun`。
- root 可配置 `ip_forward`、`proxy_arp`、路由、iptables。
- guest 用 `tap0`，分配一个 LAN 同网段 IP（如 `192.168.1.240/24`），网关/DNS 指向路由器；手机对 `.240` 做 proxy ARP。
  - HAOS 内路径（手工，GUI）：**Settings → System → Network → 选择 enp0s3/eth0 → IPv4 设为 static**，IP `192.168.1.240/24`，Gateway `192.168.1.1`，DNS `192.168.1.1`（以你的 HAOS 版本界面为准）。
- 手机上跑 `mdns-repeater tap0 wlan0`（C，约 1–2 MB）。
- 这样 guest 的所有端口和 mDNS 都在 LAN 上；不再需要逐端口 hostfwd/mDNS 响应器。

**代价/风险**：要改 guest 网络配置；Android 的 netd 可能重置 iptables；Wi-Fi 省电/组播需处理；切换期间可能短暂失联。保留串口/QEMU monitor 作为恢复通道。

### 10.4 方案 C：USB 以太网 + 真桥接（最稳）

- 手机支持 USB OTG 以太网（ASIX/RTL8153 等）时，得到 `eth0`。
- `br0` 里放 `eth0 + tap0`，guest 直接拿 LAN IP；mDNS、所有端口天然可用。
- 不需要 mDNS 响应器/proxy ARP，运行时组件最少；代价是需要一个 USB 网卡。

### 10.5 已确认不可行的路

- `macvlan` on `wlan0`：本机返回 `Operation not supported`。
- 把 `wlan0` 桥进 `br0`：Wi-Fi STA 的 4-address/WDS 限制；客户端驱动和 AP（常见家用路由/光猫）通常不支持。
- `passt`：仍是用户态 L4 转发，man page 明确 **IGMP/MLD proxying 未实现**；不解决 mDNS。
- 纯三层 VPN（WireGuard/Tailscale）：不承载 mDNS；需要 LAN 侧 reflector。
- “手机 IP 全端口直通”：只解决单播可达；不解决 mDNS 发现，且与手机自身服务冲突。

### 10.6 日志：`client attempted pair verify without being paired first`

这条 `ERROR` 来自 HomeKit 桥（`pyhap`）：某个控制器用**旧配对**来 pair-verify，但桥的 `paired clients` 列表里没有它；桥按安全策略拒绝。**不是桥坏了，也不影响已配对的控制器。**

先看日志（在手机 Termux，整段复制）：

```bash
grep -a 'pair verify without being paired first' ~/haos/serial.log | tail -n 5
# 或者在 guest 的 root shell 里：
# docker logs homeassistant --since 2h 2>&1 | grep 'pair verify' | tail -n 5
```

日志会给出客户端 IP、UUID 和桥当前的 `paired clients`。典型情况：
- 客户端是旧 iPad / 旧 Home 记录；其 UUID 不在 `paired clients` 里 → 旧配对。
- 本机累计约几百条，属于“偶尔重试”的日志噪音；每次 failed handshake 很便宜，**不影响 HAOS 性能**。只有持续高频刷屏才需要处理。

处理（简单方案）：
1. **旧 iPad 不再用于 HomeKit**：在它的 Home App 里删除该家庭/配件，或停用/关机；也可以在路由器/手机防火墙上临时封它的 IP 到 21064/21065。日志会停止。
2. **还要用旧 iPad**：在旧 iPad 上删除旧配件，再用 HA 的 HomeKit 二维码重新配对。iOS 太旧可能不支持当前 HAP；必要时换受支持的 Apple 家庭中枢。
3. **不要**因为这条错误去“Reset”整个 HomeKit 桥；那会让所有控制器重新配对。桥里本来就没有旧 iPad 的配对。

---

## 11. 复现检查清单

### 启动前
- [ ] `qemu-system-aarch64`、`qemu-img`、`mtools`、`tmux` 可用。
- [ ] `haos.raw` 存在；`efi_code.img`/`efi_vars.img` 存在。
- [ ] `cmdline.txt` = `console=ttyAMA0 ...`。
- [ ] `grubenv` `A_TRY=0`，大小 1024。
- [ ] 宿主空闲 ≥ 16 GB（最低 8 GB 不建议）。
- [ ] swap 已开（4 GB 设备）；`termux-wake-lock`。

### 启动后
- [ ] QEMU 进程在；`serial.log` 增长。
- [ ] 串口到 `Multi-User System` / `login:`。
- [ ] `curl http://127.0.0.1:8123/` = 200（或 8124 = 200）。
- [ ] Supervisor/HA Core 起来；Add-on 商店可用。
- [ ] `info usernet` 显示预期转发。
- [ ] 重启（`system_reset`）后能自行恢复；`A_TRY` 归 0。
- [ ] 内存/磁盘在安全范围；无 LMKD 杀 Termux。
- [ ] （可选）PC mDNS 能发现 HomeKit 桥；Apple Home 可用。

---

## 12. 常见故障排查

| 现象 | 可能原因 | 处理 |
|---|---|---|
| 串口无输出 | `console=ttyS0`（错） | 改 `cmdline.txt` 为 `ttyAMA0` |
| 卡在 UEFI/黑屏 | `efi_vars.img` 无效/大小不对 | 复制 `edk2-aarch64-vars.fd`，或重建 64 MiB 全零文件；确认 code/vars 都是 64 MiB；`bootindex=0` |
| 进 rescue shell | `A_TRY=3` | 停 QEMU，mtools 重置 `A_TRY=0` |
| 100% CPU、控制台饿死 | 无 `icount` 的定时器风暴 | `-icount shift=3` + `thread=single` |
| 日志长时间停但 CPU 100% | 可能在解包镜像（containerd） | 看 `du` 是否增长、monitor CPU；不要急着重启 |
| Termux/QEMU 消失 | LMKD 杀进程 | swap + `oom_score_adj=-1000` + wake lock |
| UI 000 | 核心未起/端口未转发 | 看 `serial.log`/supervisor；`info usernet`；试 8124 |
| 8123 302 到端口 80 | 新版核心监听 80 | 用 `8124→80`，或把 8123 转发到 guest 80 |
| 8124 000 | 只在启动脚本，未重启 | 重启 QEMU，或 monitor `hostfwd_add` |
| 关机卡住 | guest 有序关机在 TCG 下极慢 | 用 monitor `system_reset`/`quit` |
| 磁盘满 | 镜像增长/旧镜像 | 清理 add-on/旧 core 镜像；guest `fstrim`；离线 `qemu-img convert` |
| HomeKit 不可用 | slirp 挡 mDNS | 第 10 节：mDNS 响应器 + 端口转发，或 TAP/USB |
| 旧 HA 冲突 | 同 instance ID 的旧设备在线 | 停掉旧设备；避免两个同 ID 实例 |

---

## 13. 复现性与变体

- **Android 版本**：本教程在 Android 9 上验证；更高版本可能限制后台/执行，Termux 仍需前台/唤醒锁。
- **无 root**：QEMU 用户网络可跑，但 swap/oom/TAP 受限；保活更脆弱。建议至少用 root 做保活。
- **内存更小**：3 GB 设备用 `-m 1536` + swap，接受 guest OOM 风险；不建议跑大量 add-on。
- **QEMU 版本**：Termux 的 QEMU 版本会影响 `-icount`/`virt` 行为；以实际 `qemu-system-aarch64 --version` 为准。
- **HAOS 版本**：镜像/核心版本会变；端口 80 vs 8123 是最常见的差异；以 `curl`/日志为准。
- **网络**：不同 AP/路由器对组播/省电处理不同；HomeKit/TAP 需要按第 10 节验证。

---

## 14. 参考材料

| 材料 | 路径 |
|---|---|
| 完整背景/排查结论 | `android-haos-app/HANDOFF.md` |
| 实测环境与修正 | `android-haos-app/ENVIRONMENT_FACTS.md` |
| Termux/App 契约 | `android-haos-app/TERMUX_CONTRACT.md` |
| App 设计 | `android-haos-app/APP_SPEC.md` |
| 现有启动脚本 | `android-haos-app/reference/_launch_fresh.sh` |
| mDNS C 响应器 | `android-haos-app/reference/hk_mdns.c` |
| 历史交接（DeepSeek） | `termux-automation/HANDOFF.md` |

---

## 15. 最短路径（TL;DR）

1. Termux 装 QEMU/mtools/tmux。
2. 下载 aarch64 HAOS 镜像 → `qemu-img convert -O raw`。
3. 改 `cmdline.txt` 为 `console=ttyAMA0`；`grubenv` `A_TRY=0`。
4. 用 `start_haos.sh` 启动：`tcg,thread=single` + `-icount shift=3` + `cortex-a76` + `-m 2048` + `virtio` + `8123/8124` 转发。
5. 等首次启动（可能自动重启一次）；等 Supervisor/核心镜像下载完。
6. `curl :8123` 或 `:8124` 到 200；浏览器完成 onboarding/恢复备份。
7. 4 GB 设备加 2 GB swap + `oom_score_adj=-1000` + wake lock。
8. 停止/重启用 QEMU monitor；不要等 guest `reboot`。
9. HomeKit 需要额外处理 mDNS（响应器或 TAP/USB）。
