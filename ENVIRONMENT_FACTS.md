# ENVIRONMENT_FACTS（实测校正，2026-12-11）

> 由接手模型在手机上实测确认；用于修正 HANDOFF / TERMUX_CONTRACT 里与真实环境不符的地方。
> 结论：**架构与方向没错，错的是几个工具/命令假设**。

---

## 1. 工具清单（Termux root）

**有**
- `netstat`（toybox）、`toybox`
- `python3` 3.14
- `tmux`、`clang`/`gcc`、`make`
- `mtools`：`mtype`/`mcopy`/`mdir`
- `timeout`、`setsid`、`nohup`
- `curl`、`ip`、`iptables`、`su`
- `qemu-system-aarch64`、`qemu-img`
- `pidof`、`pgrep`、`pkill`

**没有**
- `ss`
- `jq`
- `busybox`
- `ldd`（诊断时注意）

**影响**
- 端口检查用 `netstat -ltn` / `netstat -lun`，或 `/proc/net/tcp{,6}` 回退；**不要写 `ss`**。
- JSON 需要手工拼（`haosctl` 已实现 `jstr/jbool/jnum`）。

---

## 2. `df` 的坑

- `df -k /data` **只输出一行**（没有单独的 header 行），挂载点显示为
  `/vendor/overlay/BluetoothHIDEnabler`（Magisk overlay）。
- **不能**按挂载点过滤，也不能假设 `NR==2`。
- 正确写法：
  ```bash
  df -Pk /data | tail -1 | awk '{print int($4/1024)}'
  ```
- 交接里的 `reference/_reboot_watch.sh` 用了 `NR==2`，会得到空值；已在参考副本中修正。

---

## 3. `netstat` 的坑

- `netstat -c` 是**连续模式**，永不退出。
- 曾把参数拼成 `-ltcpn`，导致 `haosctl status` 挂死。
- 只用 `netstat -ltn` / `netstat -lun`，并套 `timeout`。

---

## 4. `pgrep -f` 的坑

- `pgrep -f qemu-system-aarch64` 会匹配到**调用者自己的 shell**（例如 `su -c "pgrep -f ..."` 或包含该字符串的脚本命令）。
- `haosctl` 改为扫描 `/proc/*/cmdline`，取 `argv[0]` 的 basename 比较：
  ```bash
  for p in /proc/[0-9]*; do
    IFS= read -r -d '' first < "$p/cmdline" || continue
    [ "${first##*/}" = "qemu-system-aarch64" ] && echo "${p#/proc/}"
  done
  ```
- 同理 `hk_mdns` 也用 argv0 扫描。
- 交接里的 `reference/_launch_fresh.sh`、`_status_fresh.sh`、`_reboot_watch.sh` 仍用 `pgrep -f`；**复用时要替换**，否则可能误杀/误判。

---

## 5. 当前运行实例 vs 启动脚本

- **运行中的 QEMU**（pid 6777）命令行里的 hostfwd 只有：
  - `8123→8123`、`4357→4357`、`1883→1883`
- `21064→21064`、`21065→21065` 是后来用 **monitor `hostfwd_add`** 加的（运行时有，命令行里没有）。
- `8124→80` **没有生效**：`curl 127.0.0.1:8124` = 000；它只写在 `_launch_fresh.sh` 里，**下次重启 QEMU 才会生效**。
- 因此：
  - 查“运行时真实转发”用 monitor `info usernet`（`haosctl` 的 `ports_source="monitor"`）。
  - 查“配置/下次启动”用 `_launch_fresh.sh` / `app.config.json`。
  - App 展示时应标 `ports_source`（monitor/config/default）。

---

## 6. `haosctl status` 耗时与轮询

- 实测约 **2.7s**：monitor 读到 0.6s 静默 + curl + `mtype`。
- App 轮询建议 **≥5s**；不要 1s 轮询。

---

## 7. 交接文档中已确认的修正

| 位置 | 原写法 | 实际 |
|---|---|---|
| HANDOFF 参考命令 | `ss -ltn` | 无 `ss`；用 `netstat -ltn` / `/proc/net/tcp` |
| HANDOFF 状态命令 | `ss -ltn` | 同上 |
| TERMUX_CONTRACT 状态实现 | `pgrep -f qemu-system-aarch64` | 扫描 `/proc/*/cmdline` 的 argv0 basename |
| TERMUX_CONTRACT 端口检查 | `ss -ltn / netstat` | 只用 `netstat`，必要时 `/proc/net/tcp` |
| TERMUX_CONTRACT `system` | `df -k /data` | `df -Pk /data | tail -1` |
| HANDOFF/APP_SPEC 8124 | 容易读成“已生效” | 明确“仅在启动脚本，下次重启生效；当前实例没有” |
| 参考脚本 `_reboot_watch.sh` | `df ... NR==2` | `tail -1` |

---

## 8. 仍然准确、无需修改的部分

- 架构：Termux + QEMU slirp + HAOS；App 只做 Termux 前端。
- `-icount shift=3` + `thread=single` 解决“TCG 自旋”。
- 内存/swap/LMKD 结论；`hk_mdns` C 响应器（2.3 MB）。
- HomeKit 21064/21065、配对状态、mDNS 代理方案。
- macvlan/4addr/passt 的结论。
- 启动/停止用 QEMU monitor（`system_reset`/`quit`），不要依赖 guest `reboot`。
- 禁止事项（删 qcow2、虚拟盘缩容、双 QEMU、全端口直通等）。

---

## 9. 对接手模型的建议

- 继续用你 step 1 的实现：
  - `ports[]` 取 monitor 运行时真实转发（`ports_source="monitor"`）是对的；
  - `monitor` 在 step 1 只放行 `info`/`help` 是正确且必要的安全措施；
  - `status` 约 2.7s，App 轮询 ≥5s。
- step 2 开始会真正操作 QEMU，先让用户明确同意（你已标注，正确）。
- 复用 `_launch_fresh.sh` 时，把其中的 `pgrep -f qemu-system-aarch64` 换成 argv0 扫描，避免误杀调用者。
- 若 `hk_mdns.services.txt` 尚未生成，`mdns.services=2 / services_source=builtin` 是预期行为；step 3 改 C 时再切到 file。
