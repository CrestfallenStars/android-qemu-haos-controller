# CURRENT_STATE（交接快照）

> 时间：2026-12-11 16:01（宿主本地）
> 这是交接时的实时状态；接手后先重新跑一遍第 2 节的命令确认。

---

## 1. 快照

| 项 | 值 |
|---|---|
| 手机 | Pixel XL / Android 9 / Magisk root / Wi-Fi 192.168.1.100 |
| QEMU | pid **6777**，运行 **9:49:00**，RSS ~1.15 GB，CPU ~86% |
| QEMU 参数 | `-M virt,gic-version=2 -accel tcg,thread=single,tb-size=512 -cpu cortex-a76 -smp 1 -m 2048 -icount shift=3` |
| 镜像 | `~/haos/haos_fresh.img`，实际 **9.685 GB**（32 GiB 虚拟） |
| 串口 | `~/haos/serial_fresh.log`，约 **1.57 MB** |
| HA UI | `http://192.168.1.100:8123/` → **200** |
| 端口 | 8123 / 21064 / 21065 TCP 可达 |
| HA | Core **2026.4.1**，Supervisor 2026.12.2，Docker/containerd 正常 |
| mDNS | `hk_mdns` pid **28537**，RSS **2316 KB**，adj **-1000**；Python 代理未运行 |
| mDNS 服务 | 2 条（HASS Bridge 21064、HASS Bridge EXAMPLE 21065） |
| 启动轮数 | rounds=3，reboots=1（日志累计） |
| A_TRY | 0（上次成功启动后归零） |
| 内存 | MemAvailable ~**751 MB**；SwapTotal 3.0 GB，SwapFree ~**1.16 GB** |
| 磁盘 | /data 剩余 **5.5 GB**（89% 已用） |
| sshd | root 登录，端口 8022 |
| shadowsocks | 进程 9592/20495，adj 700；**1080 无监听**（VPN 未连） |
| 旧 HA | 192.168.1.34，HTTP 000（不可达，但 instance ID 与本机相同） |

---

## 2. 重新确认（PC 侧）

```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass -Force
cd N:\Apps\WORKSPACE\termux-automation

.\termux.ps1 run .\_host_disk.sh
.\termux.ps1 run .\_status_fresh.sh
.\termux.ps1 run .\_final_hk.sh
.\termux.ps1 run .\_ss_final.sh

# 端口/UI
foreach($p in 8123,21064,21065){ "{0}={1}" -f $p, (Test-NetConnection 192.168.1.100 -Port $p -WarningAction SilentlyContinue).TcpTestSucceeded }
curl.exe -s -o NUL -w "ui=%{http_code}`n" --max-time 10 http://192.168.1.100:8123/

# LAN mDNS（应看到两个 HASS Bridge）
powershell -File .\_mdns_query.ps1
```

手机侧（root SSH 或串口 root）：

```bash
# 不要用 pgrep -f（会匹配调用者）；扫 argv0
for p in /proc/[0-9]*; do IFS= read -r -d '' a < "$p/cmdline" 2>/dev/null || continue; c=${a##*/}; [ "$c" = qemu-system-aarch64 ] && echo "qemu ${p#/proc/}"; [ "$c" = hk_mdns ] && echo "mdns ${p#/proc/}"; done
netstat -ltn | grep -E '8123|21064|21065|4444'   # 无 ss
cat /proc/swaps
df -Pk /data | tail -1
```

---

## 3. 当前运行中的端口转发（QEMU 运行时 + 启动脚本）

- 运行时（已 `info usernet` 验证）：`8123→8123`、`21064→21064`、`21065→21065`、`4357→4357`、`1883→1883`。
  - QEMU **命令行**里只有 8123/4357/1883；21064/21065 是 monitor 运行时加的。
- 启动脚本 `_launch_fresh.sh` 还包含 `8124→80`（兼容 2026.12.2 的核心端口 80）；**当前实例未生效**（`curl 127.0.0.1:8124` = 000），下次重启 QEMU 才可用。

---

## 4. 已知问题 / 观察项

1. **HomeKit mDNS 记录是静态的**：TXT 里的 `c#`/`s#`/`sh` 变化后需更新 `hk_mdns.services.txt` 并 `mdns reload`。
2. **`/etc/hostname`、`/etc/hosts` bind mount 失败**（Read-only file system）每次启动都出现；HA 仍正常，暂未修。
3. **NTP 超时**：`systemd-timesyncd` 常超时，guest 时钟会跳；恢复后时区为 +08:00。
4. **HA 日志偶发 aiohttp traceback**（当前非致命，需观察）。
5. **同 instance ID 的旧 HA**（192.168.1.34）若上线会冲突；建议停掉。
6. **shadowsocks 1080 未监听**：进程在但 VPN 未连；需要用户在 App 里点连接。
7. **宿主磁盘 5.5 GB**：镜像 9.7 GB；如需瘦身：删除不再使用的核心镜像/add-on、guest `fstrim`、离线 `qemu-img convert`；不要做虚拟盘缩容。
8. **有序重启会卡**：guest `reboot` 在 TCG 下可能 >5 分钟；用 QEMU `system_reset`。
9. **`A_TRY` 自动归零**已验证；启动脚本仍建议防御性重置。
10. **Termux 可能被 LMKD 杀**：当前有 swap + 保护；App 阶段用前台服务替代。

---

## 5. 交接时的进程/文件

- tmux：`haos`（QEMU）、`mon`（采样）。
- `~/haos/monitor_fresh.log`：30s 采样。
- `~/haos/work/ser.in`/`ser.out`：串口管道。
- `~/haos/hk_mdns`/`hk_mdns.log`：mDNS。
- `~/haos/serial_fresh.log`：串口全量。
- `~/haos/haos_fresh.img`：工作镜像。
- `~/haos/haos.qcow2`：原始镜像，勿动。
