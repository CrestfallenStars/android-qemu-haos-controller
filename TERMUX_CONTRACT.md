# TERMUX_CONTRACT

> App 与 Termux 的稳定接口。实现 App 前，先在手机上把这一层跑通。
> 路径统一为 `/data/data/com.termux/files/home/haos`（下称 `$H`）。

---

## 1. 目录与权限

```
$H/
├─ haosctl                     # 新增：App 调用的唯一入口（可执行）
├─ app.config.json             # 新增：业务配置（单一事实源）
├─ hk_mdns.services.txt        # 新增：mDNS 服务表（App 可编辑）
├─ hk_mdns                     # 现有 C 响应器（改为读 services.txt）
├─ hk_mdns.c                   # 源码
├─ hk_mdns.log
├─ haos_fresh.img              # 当前镜像
├─ work/ser.in work/ser.out    # 串口管道
├─ serial_fresh.log
└─ ...
```

- `haosctl` 必须可执行；shebang 用 Termux bash：
  `#!/data/data/com.termux/files/usr/bin/bash`
- 脚本顶部自设环境（因为 `su -c` 可能没有 Termux 环境）：
  ```bash
  export HOME=/data/data/com.termux/files/home
  export PREFIX=/data/data/com.termux/files/usr
  export PATH="$PREFIX/bin:$PATH"
  cd "$HOME/haos" || exit 1
  ```
- App 以 root 调用（推荐）：
  ```kotlin
  ProcessBuilder("su", "-c", "$H/haosctl status --json")
  ```
  或先设置环境：
  `su -c "HOME=$HOME PATH=$PREFIX/bin:$PATH $H/haosctl status --json"`

---

## 2. `haosctl` 命令

所有命令：成功 exit 0；失败非 0；**stdout 只输出 JSON 或文本结果**，错误写 stderr。

### 2.1 状态
```
haosctl status [--json]
```
`--json` 示例：
```json
{
  "ok": true,
  "version": 1,
  "qemu": { "running": true, "pid": 6777, "elapsed_sec": 35340, "rss_mb": 1124, "swap_mb": 1485, "mem_max_mb": 2048, "cpu_pct": 86 },
  "ha": { "ui_http": 200 },
  "ports": [
    { "proto": "tcp", "host": 8123, "guest": 8123, "listening": true },
    { "proto": "tcp", "host": 21064, "guest": 21064, "listening": true }
  ],
  "mdns": { "running": true, "pid": 28537, "rss_kb": 2316, "services": 2 },
  "system": {
    "mem_available_mb": 751,
    "swap_total_mb": 3071,
    "swap_free_mb": 1158,
    "disk_free_mb": 5632,
    "image_mb": 9685
  },
  "boot": { "rounds": 3, "reboots": 1, "a_try": 0 },
  "sshd": { "running": true },
  "ss": { "running": true, "vpn_port_1080": false },
  "logs": { "serial_size": 1568183 }
}
```
实现要点：
- `qemu`: **不要用 `pgrep -f qemu-system-aarch64`**（会匹配调用者 shell）；扫 `/proc/*/cmdline`，比较 `argv[0]` 的 basename。再用 `ps -o etime=,rss=,pcpu=`、`/proc/<pid>/status`。
  - `qemu.swap_mb` 取 `/proc/<pid>/status` 的 `VmSwap:`（kB→MB）；未运行时 0。
    它表示 QEMU 进程被换出的匿名内存，数值大通常意味着 TCG/HA 更容易卡顿。
  - `qemu.mem_max_mb`（2.8.0 起）：guest 配置内存上限。优先解析运行中进程 `cmdline` 的 `-m`，
    取不到再看 `app.config.json` 的 `memory_mb`，最后回退 2048；
    App 用它把常驻内存/换出内存显示成 `已用 / 上限 MB`。
- `ha.ui_http`: `curl -s -o /dev/null -w '%{http_code}' --max-time 3 http://127.0.0.1:8123/`（2026.4.1）；若 000，再试 `http://127.0.0.1:8124/`（2026.12.2 的 80 端口转发）。
- `ports[]`: 优先 QEMU monitor `info usernet` 的 `HOST_FORWARD`（运行时真实转发），并输出 `ports_source="monitor"`；拿不到时回退 `app.config.json`（`config`）或内置默认（`default`）。
  - listening 检查：**没有 `ss`**；用 `netstat -ltn` / `-lun`，必要时 `/proc/net/tcp{,6}`；**不要用 `netstat -c`**（连续模式，永不退出）。
- `mdns`: 扫 `/proc/*/cmdline` 的 argv0 basename == `hk_mdns`；`/proc/<pid>/status` VmRSS；服务数 = `hk_mdns.services.txt` 非注释行数；文件不存在时返回 `2` 且 `services_source="builtin"`。
- `system`: `/proc/meminfo`（`mem_available_mb`、`mem_total_mb`、SwapTotal、SwapFree，kB→MB）；磁盘用 `df -Pk /data | tail -1`（**不要按挂载点过滤，也不要 `NR==2`**，因为 `df -k /data` 只输出一行且挂载点是 Magisk overlay）；`du -m image`；`lan_ip` 从 `ip -4 addr show wlan0`。
- `boot`: `grep -ac 'Linux version' serial_fresh.log`、`grep -ac 'reboot: Restarting system'`、
  `mtype ... grubenv` 读 A_TRY；**`guest_uptime_sec` 取串口日志最后一行的内核时间戳**，
  它是 HAOS guest 自身的运行时长，随 guest 重启（system_reset / reboot）归零，
  与 QEMU 进程 `qemu.elapsed_sec` 不同（后者不随 guest 重启变化，App 不用于展示）。
- `sshd`: `pidof sshd`，回退 argv0 扫描。
- `ss`: 扫 argv0（或 `pgrep -f '[c]om.github.shadowsocks'`，低风险）；`netstat -ltn | grep 1080`。

补充字段与约定（step 1 已实现，可直接用）：
- `ports_source`: `monitor` | `config` | `default`。
- `qemu.count`、`qemu.threads`、`qemu.oom_score_adj`、`qemu.swap_mb`。
- `ha.ui_port`。
- `mdns.oom_score_adj`、`mdns.services_source`。
- `system.swap_file_active`、`system.lan_ip`。
- `sshd.pid`。
- `tmux.haos`、`tmux.mon`。
- `status` 实测约 **2.7s**（monitor 0.6s 静默 + curl + mtype）；App 轮询建议 **≥5s**。
- **没有 `jq`**：JSON 手工拼装（或 App 端解析）；**没有 `ss` / `busybox`**。
- `monitor` 在 step 1 只放行只读 HMP（`info*` / `help*`）；`system_reset`、`hostfwd_*` 等放到 step 2，且需用户明确同意。

### 2.2 启停
```
haosctl start [--no-mdns] [--no-sshd]
haosctl stop [--force]
haosctl restart [--force]
haosctl reset                # QEMU monitor system_reset（强制复位）
```
`start`：
- 若已有 QEMU：直接返回 `{"ok":true,"already_running":true,"pid":...}`。
- 确保 swap（若 `swap_mb>0` 且未 swapon）。
- 防御性重置 `A_TRY=0`（用 `_launch_fresh.sh` 里的 mtools/python 片段）。
- 按 `app.config.json` 构造 QEMU 参数；用 **tmux**（或 setsid）启动，立即返回：
  - tmux 会话 `haos`：QEMU 前台，stdout 追加 `serial_fresh.log`。
  - tmux 会话 `mon`：30s 采样（可选）。
- QEMU 启动 2s 后：`su -c "echo -1000 > /proc/$QPID/oom_score_adj"`。
- 启动 `hk_mdns`（若启用）；启动 `sshd`（若 `start_sshd`）。
- 返回 JSON：`{ok, pid, ports, mdns_pid}`。

`stop`：
- 优先 `system_powerdown`，等待最多 60s；
- 超时或 `--force` 则 `quit`（直接退出 QEMU）；
- `tmux kill-session -t haos`、`-t mon`；
- 停 `hk_mdns`（可选，配置）；
- **不要**默认停 sshd（App 可能靠它调试；配置里可改）。
- 返回 `{ok, stopped:true}`。

`restart`：
- 默认 `system_reset`（已知在 TCG 下比有序关机可靠）；`--force` 同；
- 若 QEMU 不在则 `start`。

`reset`：仅 `system_reset`。

### 2.3 日志
```
haosctl logs serial [N]   # 默认 200
haosctl logs qemu [N]     # 若 QEMU 输出在 serial 里，则同 serial
haosctl logs mdns [N]
haosctl logs tail <serial|mdns> <offset> <lines>
```
`logs` 输出纯文本（不包 JSON），App 直接显示。

`logs tail` 用于**增量读取**，输出 JSON：
- `offset < 0` 或超过文件大小 → 返回最近 `lines` 行的基线（`reset=true`）；
- 否则只返回 `offset` 之后新增的内容，并给出新的 `offset`；
- `truncated=true` 表示单次增量超过 128KB，已只保留最新一段；
- 字段：`{ok,source,offset,size,from,reset,truncated,text}`。
App 首次/重新加载取基线，之后每次只追加增量。

### 2.4 QEMU monitor
```
haosctl monitor "info usernet"
haosctl monitor "hostfwd_add net0 tcp::1883-:1883"
haosctl monitor "hostfwd_remove net0 tcp::1883"
```
- 连接 `127.0.0.1:4444`（bash `/dev/tcp`），发送命令 + `\r\n`，读取最多 2s。
- 不暴露 monitor 到 LAN（`-monitor tcp:127.0.0.1:4444`）。

### 2.5 端口
```
haosctl ports list
haosctl ports add tcp 1883 1883 [--persist]
haosctl ports remove tcp 1883 [--persist]
```
- 不持久化时：仅 monitor 运行时添加/删除。
- `--persist`：写回 `app.config.json`（下次启动生效）。
- 添加前检查宿主端口占用；冲突返回 exit 5。

### 2.6 mDNS
```
haosctl mdns start
haosctl mdns stop
haosctl mdns reload
haosctl mdns status
haosctl mdns autodetect [--dry-run]
```
- `autodetect`：**全自动**。经 guest 串口进入 HA 容器，先枚举 `_services._dns-sd._udp.local.`，
  再逐类型浏览本机所有 mDNS 服务（`_hap._tcp`、`_home-assistant._tcp` 必含）。
  只保留 advertised address 属于本机（手机 LAN IP / guest slirp `10.0.2.x` / 已知内部 id）的实例，
  排除 LAN 上其它设备；对每个服务按 `(proto, guest_port)` 复用或自动补 hostfwd
  （运行时 + `app.config.json` 持久化；冲突/特权端口会换到高段宿主端口），
  维护 `hk_mdns.services.txt` 的 managed 块（HomeKit 11 字段、其它类型 4 字段通用格式，
  TXT 中 guest IP:端口会改写为 LAN IP:映射端口），校验通过后 reload。
  可用 `HAOSCTL_MDNS_BLOCK="_type1._tcp.local.,_type2._udp.local."` 追加排除类型。
  手工条目保留；未发现服务时不改动原表。
  输出 JSON：`{ok,lan_ip,detected,services[],needs_fwd[],kept_manual,applied,reloaded,added_ports[]}`。
  `--dry-run` 只探测并打印，不写文件、不 reload。
- `start`：`nohup ./hk_mdns > hk_mdns.log 2>&1 &`；启动后 `oom_score_adj=-1000`。
- `reload`：stop → start（重新读 `hk_mdns.services.txt`）。
- `status`：pid/RSS/服务数。
- 5353 被占时返回错误信息（不要杀 Android mdnsd）。

### 2.7 swap / 保护 / sshd
```
haosctl swap status|on|off
haosctl protect on|off
haosctl sshd start|stop|status
```
- `swap on`：若 `/data/local/tmp/swapfile` 不存在，`dd if=/dev/zero bs=1M count=<swap_mb>`（固定大小，不增长）、`chmod 600`、`mkswap`、`swapon`；已存在则只 `swapon`。
- `swap off`：`swapoff /data/local/tmp/swapfile`；不删文件（App 可提供删除）。
- `protect on`：对 `com.termux`、`sshd`、QEMU 写 `-1000`；`off`：恢复 0/100（或 Android 会自行调整）。
- `sshd start`：优先 Termux 的 sshd；若 Termux UI 不可用，用 `_start_sshd.sh` 的 root 方式。

### 2.8 配置
```
haosctl config get
haosctl config set           # 从 stdin 读 JSON，校验后原子写入
```
- 写入用临时文件 + `mv`，避免半截文件。
- 校验：必需字段、数值范围、镜像存在、端口 1–65535。
- 不把 JSON 拼进 shell 命令行；App 用 stdin 传。

### 2.9 自检
```
haosctl doctor
```
检查并输出：Termux 路径、qemu 二进制、镜像、mtools、root、swap、5353、4444、端口、hk_mdns、sshd、磁盘余量。
App 用纯文本显示。

### 2.10 虚拟磁盘
```
haosctl disk info
haosctl disk trim
```
- `info`：`qemu-img info` + `du` + `df`，输出 `format/virtual_mb/allocated_mb/host_free_mb/discard`。
- `trim`：`guest_ensure_shell` → guest `fstrim -av` → `sync`，再测 `du`；在线执行，不停止 QEMU。
  QEMU drive 已带 `discard=unmap`，guest 丢弃的块会由 QEMU 打洞释放宿主文件。
- 实测（2026-12-12）：raw 32 GiB 虚拟、9.5 GiB 实际；guest fstrim 丢弃 22 GiB
  （`/mnt/data: 22 GiB trimmed`），但宿主实际占用 9707 MB 未变、回收 0 MB。
  原因：稀疏镜像的空闲块本来就没有分配，只有**先删除 guest 内的数据**再 fstrim 才会缩小镜像。
- 串口可能被其它会话占用；`trim` 会失败，不会损坏数据。

### 2.11 网络与解析诊断
```
haosctl diag network [--deep]
```
- **快速模式（默认）**：宿主只读，不写 guest，不依赖串口空闲。
  - 分析最近 1 MB `serial_fresh.log`：SERVFAIL / 超时 / NXDOMAIN / PTR / 内部名称分类，
    提取 Top 名称；
  - 识别 `custom_components/<组件>` 错误（Haier 只是其中之一）；
  - 从 `getprop` 读取手机当前 DNS，并实测 `example.com`。
- **深入模式（`--deep`）**：通过 guest 串口执行只读命令：
  - `ha dns info`、`/etc/resolv.conf`、`docker ps`；
  - `docker exec homeassistant python3` 内解析 `homeassistant` / `supervisor` / `example.com`；
  - 所有 `ha` 命令加 `</dev/null`；`guest_run_block` 逐行 30 ms 发送，避免吞输入/丢字符。
- 输出：`SUMMARY|` + `FINDING|tone|title|detail|hint` + `SECTION|` / `DETAIL|`；
  App 按绿/蓝/琥珀/红和「建议」渲染，可展开原始数据。
- 实测：上游 `8.8.4.4` / `119.29.29.29` / `223.5.5.5` 正常；guest 内
  `homeassistant=172.30.32.1`、`supervisor=172.30.32.2`；PTR 6k+ 条失败指向
  CoreDNS 把反查转发到 `1.0.0.1:853`（DoT）超时。

---

## 3. `app.config.json` 示例

见 `config.example.json`。要点：
- `image`、`memory_mb`、`smp`、`cpu`、`icount`、`accel`、`tb_size`。
- `monitor_port`、`serial_log`。
- `ports[]`：`{proto, host, guest, enabled}`。
- `mdns_services_file`。
- `swap_mb`、`protect`、`autostart`、`keep_awake`、`start_sshd`。
- `mode`: `"slirp"`（本阶段固定；后续可加 `"tap"`）。
- `allow_duplicate_qemu`: false。

---

## 4. `hk_mdns` 改造要求（必须）

当前 `hk_mdns.c` 硬编码两个 HomeKit 桥。为了 App 能加服务，改成**读 TSV**：

### 4.1 文件格式
`hk_mdns.services.txt`（`|` 分隔，`#` 注释）。两种行格式按字段数区分：
```
# HomeKit（11 字段）
type|instance|port|md|id|c#|s#|ff|ci|sf|sh
_hap._tcp.local.|HASS Bridge EXAMPLE1._hap._tcp.local.|21064|HASS Bridge|AA:BB:CC:DD:EE:FF|50|1|0|2|0|EXAMPLE_TXT_1
# 通用（4 字段；txt 为 k=v&k2=v2，键值按 %XX 转义，可省略 = 表示无值 TXT）
type|instance|port|txt
_home-assistant._tcp.local.|Home._home-assistant._tcp.local.|8123|base_url=http%3A%2F%2F192.168.1.100%3A8123&location_name=Home
```
- `type` 和 `instance` 带结尾点。
- `_services._dns-sd._udp.local.` 的 PTR 查询会返回所有已配置类型（类型枚举）。
- 未来非 HomeKit 服务可加 `_http._tcp.local.` 等；TXT 字段不同则按协议调整。
- 每行一个服务；最多 32 个；行长 ≤ 1024。

### 4.2 C 端改动
- 启动参数：`hk_mdns [-c services.txt] [-i 192.168.1.100] [-s server.local.] [-d]`。
- 读 TSV → `service_t services[N]`（type、instance、port、TXT 键值）。
- 通用应答：
  - 查询 `type` + PTR → 该类型所有实例的 PTR + SRV/TXT/A additionals。
  - 查询 `instance` + SRV/TXT/A → 对应记录。
  - 任意类型 ANY → 合理组合。
- 公告：所有服务的 PTR/SRV/TXT + 一个共享 A。
- 保持：`INADDR_ANY:5353` bind、`IP_ADD_MEMBERSHIP`、`IP_MULTICAST_IF`、TTL 255、60s 重播。
- 兼容默认：无 `-c` 时读 `$HOME/haos/hk_mdns.services.txt`；不存在则用内置两条。
- 调试：`-d` 打印查询/应答；默认安静。
- 编译：`clang -O2 -Wall -o hk_mdns hk_mdns.c`。

### 4.3 注意
- TXT 的 `c#`/`s#` 是抓取时的值；HA 里增删 HomeKit 实体后会变，需要更新文件并 reload。
- A 记录目前固定为手机 LAN IP；若手机 IP 变化，需重启 `hk_mdns`（或加 `-i`）。
- 不要试图转发 SSDP/广播；本组件只做 mDNS。

---

## 5. App 调用示例（Kotlin 伪代码）

```kotlin
fun haosctl(vararg args: String): Result<String> {
    val cmd = mutableListOf("su", "-c", "$H/haosctl")
    cmd += args
    val p = ProcessBuilder(cmd).redirectErrorStream(false).start()
    val out = p.inputStream.bufferedReader().readText()
    val err = p.errorStream.bufferedReader().readText()
    val rc = p.waitFor()
    return if (rc == 0) Result.success(out) else Result.failure(Exception("rc=$rc $err"))
}

// status
val json = haosctl("status", "--json").getOrThrow()

// start
haosctl("start")

// stop
haosctl("stop")

// config set（stdin 传 JSON）
val p = ProcessBuilder("su", "-c", "$H/haosctl config set").start()
p.outputStream.use { it.write(jsonBytes) }

// mDNS reload
haosctl("mdns", "reload")
```

**安全**：不要把用户输入直接拼进 `su -c` 字符串；命令/参数走固定白名单，配置走 stdin。

---

## 6. 退出码

| code | 含义 |
|---|---|
| 0 | 成功 |
| 1 | 通用失败 |
| 2 | 参数错误 |
| 3 | QEMU/服务未运行 |
| 4 | 需要 root |
| 5 | 端口冲突 |
| 6 | 镜像/文件缺失 |
| 7 | 磁盘不足 |
| 8 | monitor 不可达 |

---

## 7. 实现顺序（Termux 侧）

1. `haosctl status --json`（只读，最容易验证）。
2. `start/stop/restart/reset`（复用 `_launch_fresh.sh` 的参数与 tmux 方式）。
3. `logs`、`monitor`。
4. `swap/protect/sshd`。
5. `config get/set` + `app.config.json`。
6. `hk_mdns` 读 TSV + `mdns reload`。
7. `ports add/remove`（运行时 + persist）。
8. `doctor`。

每步都在手机 shell 里验证；再开始写 App。
