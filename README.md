# Android HAOS 控制器（Termux 前端）— 交接材料索引

> 目标：一个简单的 Android GUI，**只与 Termux 交互**，管理现有 QEMU + HAOS。
> **本阶段不打包、不自编译 QEMU。**
> 设备：Pixel XL / Android 9 / Magisk root / Termux 已就绪。

> **公开脱敏版说明**：仓库中的局域网 IP、MAC、HomeKit ID、设备序列号和本机路径均为占位符。
> 首页状态会从 `haosctl status` 读取真实局域网 IP；代码里的 `192.168.1.100` 只是状态不可用时的占位回退，
> 请按需替换为你手机的局域网 IP。软件功能与构建方式不变。
>
> **Public sanitized release:** LAN IPs, MAC addresses, HomeKit IDs, device serials and local
> paths are placeholders. The app normally reads the real phone IP from `haosctl status`;
> `192.168.1.100` is only a fallback. Functionality and build steps are unchanged.

## 文档

1. **[TUTORIAL.md](./TUTORIAL.md)** — **从零复现的完整教程**（普通 Android 设备、Termux + QEMU + 完整 HAOS）。
2. **[HANDOFF.md](./HANDOFF.md)** — 完整背景、架构、现状、全部排查结论、风险与禁止操作。
3. **[APP_SPEC.md](./APP_SPEC.md)** — App 的目标/架构/页面/权限/里程碑/测试。
4. **[TERMUX_CONTRACT.md](./TERMUX_CONTRACT.md)** — `haosctl` 命令、JSON 输出、配置、`hk_mdns` TSV 改造。
5. **[CURRENT_STATE.md](./CURRENT_STATE.md)** — 交接时的实时快照与复查命令。
6. **[ENVIRONMENT_FACTS.md](./ENVIRONMENT_FACTS.md)** — **实测环境事实与对本交接的校正（先看）**。
7. **[config.example.json](./config.example.json)** — 配置示例。
8. **[hk_mdns.services.example.txt](./hk_mdns.services.example.txt)** — mDNS 服务表示例。
9. **[scripts/start_haos_generic.sh](./scripts/start_haos_generic.sh)** — 通用启动脚本模板。

## 现有代码/脚本

- 启动：`C:\workspace\termux-automation\_launch_fresh.sh`
- 状态/监控：`_status_fresh.sh`、`_reboot_watch.sh`、`_host_disk.sh`、`_progress20.sh`、`_show_tail.sh`
- 内存/保护：`_setup_mem.sh`、`_protect_ss*.sh`、`_restore_ss*.sh`
- 端口/复位：`_repoint_8123*.sh`、`_forward_hk*.sh`、`_force_reset.sh`
- mDNS：`hk_mdns.c`（当前 C 版，2.3 MB）、`hk_mdns_proxy.py`（Python 回退）
- mDNS 验证：`_mdns_query.ps1`
- 历史交接：`termux-automation/HANDOFF.md`（部分结论已被修正）

## 接手第一步

1. 读 `HANDOFF.md` 第 1–7 节，建立环境认知。
2. 读 `TERMUX_CONTRACT.md`，在手机上实现 `haosctl`（先 `status --json`）。
3. 把 `hk_mdns.c` 改成读 `hk_mdns.services.txt`（见契约第 4 节）。
4. 按 `APP_SPEC.md` 的 M1→M5 做 App。

## 关键约束（务必先看）

- **不要**打包/编译 QEMU；App 只调用 Termux。
- **不要**删除 `haos.qcow2`。
- **不要**对镜像做分区级缩容；只做清理 + fstrim + `qemu-img convert`。
- **不要**同时跑两个 QEMU 写同一镜像。
- **不要**依赖 guest `reboot`（会卡）；用 monitor `system_reset`。
- **不要**按内容搜索修改 grubenv；用 mtools 按路径。
- **不要**“全端口直通”；不解决 mDNS 且有冲突/安全问题。
- HomeKit 发现依赖 mDNS；当前方案是 `hk_mdns` + 21064/21065 转发。

## 日常访问

- HA UI：`http://192.168.1.100:8123/`
- QEMU monitor：手机上 `127.0.0.1:4444`
- SSH：root@192.168.1.100:8022（密钥 `keys/id_ed25519`）
- 串口：向 `~/haos/work/ser.in` 写，读 `~/haos/serial_fresh.log`
