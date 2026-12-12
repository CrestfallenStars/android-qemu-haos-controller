# PROGRESS — 接手后的进展

> 接手时间：2026-12-11（手机本地 15:15）
> 目录约定：Termux 侧源码放 `android-haos-app/termux/`，一次性探针放 `android-haos-app/scripts/`。

## 已完成：契约 step 1（只读命令）

| 项 | 内容 |
|---|---|
| 源码 | `android-haos-app/termux/haosctl`（16450 字节，LF，root:root 0755） |
| 部署 | `~/haos/haosctl`（= `/data/data/com.termux/files/home/haos/haosctl`） |
| 版本 | `haosctl 1.0.1-step1`（1.0.0 之后落实了两条评审建议，见下） |
| 命令 | `status [--json]`、`logs <serial\|qemu\|mdns> [N]`、`monitor "<HMP>"`（仅 `info`/`help`）、`doctor` |
| 验证 | SSH（root）与 `adb shell su -c '<path> status --json'`（最小环境）两种调用均通过 |

`status --json` 实际输出（2026-12-11 15:15）：

```json
{"ok":true,"version":1,"haosctl":"1.0.1-step1","time":"2026-12-11 15:25:39 +0800",
 "qemu":{"running":true,"pid":6777,"count":1,"elapsed_sec":36177,"rss_mb":1125,"cpu_pct":86,"threads":6,"oom_score_adj":-1000},
 "ha":{"ui_http":200,"ui_port":8123},
 "ports":[{"proto":"tcp","host":21065,"guest":21065,"listening":true},{"proto":"tcp","host":21064,"guest":21064,"listening":true},
          {"proto":"tcp","host":8123,"guest":8123,"listening":true},{"proto":"tcp","host":4357,"guest":4357,"listening":true},
          {"proto":"tcp","host":1883,"guest":1883,"listening":true}],
 "ports_source":"monitor",
 "mdns":{"running":true,"pid":28537,"rss_kb":2248,"oom_score_adj":-1000,"services":2,"services_source":"builtin"},
 "system":{"mem_available_mb":716,"swap_total_mb":3071,"swap_free_mb":1155,"swap_file_active":true,"disk_free_mb":5698,"image_mb":9685,"lan_ip":"192.168.1.100"},
 "boot":{"rounds":3,"reboots":1,"a_try":0},
 "sshd":{"running":true,"pid":6498,"port":8022},
 "ss":{"running":true,"vpn_port_1080":false},
 "tmux":{"haos":true,"mon":true},
 "logs":{"serial_size":1614121}}
```

耗时约 2.7s（monitor 读到 0.6s 静默为止 + curl + mtype）。App 轮询建议 ≥5s。

## 评审建议的落实（v1.0.1-step1）

1. **`listen_set` 的 `/proc` 回退不再用 `strtonum`**（gawk 专有）。改为 awk 内手写 `hex2dec()`，POSIX awk 可用；自检 `1F5E=8030 / 1FA4=8100 / FFFF=65535 / ZZ=-1` 通过。
2. **`ss.running` 改为统一的 argv0 扫描**（`pids_by_argv0 com.github.shadowsocks`）。实测该 App 进程 argv0 就是 `com.github.shadowsocks`，后台进程是 `com.github.shadowsocks:bg`（精确匹配只认主进程，符合预期）。
3. 验证脚本 `scripts/_test_listen_fallback.sh`：对 8123/8124/21064/21065/4357/1883/4444/8022/1080/5353/1/65535 逐端口比对 netstat 路径与 `/proc` 回退路径，tcp、udp 均 `mismatch=0`。

## 新增环境事实：UDP 的“监听”口径

- `/proc/net/udp{,6}` **没有 `0A`(LISTEN)**：未连接套接字是 `07`，已连接是 `87`（tcp 才是 `0A`）。第一版回退用 `$4=="0A"` 过滤，导致 UDP 集合恒为空。
- `netstat -lun` 的口径更宽（UDP 无 LISTEN 概念，会把已连接套接字也算进去）。
- 现在两边统一为“**本机端口是否被占用**”：tcp 只认 `0A`，udp 认 `07` + `87`。实测两边 udp 都是 146 条，逐端口判断完全一致。
- 这一条尚未写进 `ENVIRONMENT_FACTS.md`，需要的话可以补进第 3 节。

## step 3 准备（零影响，已完成验证；**尚未切换**）

按你的要求，开发期间**不停、不重启 QEMU**。step 3 的全部准备工作已在不影响线上的前提下做完：

| 项 | 状态 |
|---|---|
| 新源码 | `termux/hk_mdns.c`（v2，19583 字节）→ 手机 `~/haos/hk_mdns_v2.c` |
| 编译产物 | `~/haos/hk_mdns_v2`（23408 字节，`clang -O2 -Wall` **无告警**） |
| 服务表 | `termux/hk_mdns.services.txt` → 手机 `~/haos/hk_mdns.services.txt`（2 条桥） |
| 线上 v1 | `hk_mdns`（pid **28537**，二进制 15912，源码 `hk_mdns.c`）**完全未动** |

验证记录：

- `-C` 检查模式（不绑定任何端口）：2 条服务 / 0 错误；显式 `-c`、默认路径 `$HOME/haos/hk_mdns.services.txt`、无 `HOME` 回退内置三条路径都正确。
- 负例：字段数不足 / 端口 `99999` / type 不以 `.` 结尾 → 逐行报错并**拒绝启动**（rc=1）；`-c` 指向不存在文件 → rc=2。
- **修了一个真 bug**：TSV 是 **11 个字段**（`type|instance|port|md|id|c#|s#|ff|ci|sf|sh`），第一版校验写成 12，导致全部行被拒。
- 功能验证：新版跑在 **5354**（与线上 5353 并存），PC 实测 PTR / SRV / TXT / A / ANY 全部正确，未服务类型（`_http._tcp`）保持沉默；与线上 5353 的应答 **逐字节一致**（654 字节，`scripts/_mdns_compare.ps1` 机器比对）。
- 测试实例已停止，线上仍是 v1。

新增环境事实（尚未写进 `ENVIRONMENT_FACTS.md`）：

- `/proc/net/udp{,6}` 的监听态是 `07`/`87`，**不是 `0A`**（只有 tcp 才是 `0A`）——haosctl 回退分支已修。
- **PC 上 `adb` 和 `brave` 也占着 5353**，会抢包；PC 侧 mDNS 查询偶发收不到属正常，需重试或改用临时端口（`scripts/_mdns_probe_reliability.ps1` 实测手机侧 v1 本身 5/5 正常）。

### 切换方案（需要你同意；只重启 `hk_mdns`，不动 QEMU/HA）

1. 备份：`cp hk_mdns hk_mdns.v1.bak`、`cp hk_mdns.c hk_mdns.c.v1.bak`
2. 安装：`cp hk_mdns_v2 hk_mdns`、`cp hk_mdns_v2.c hk_mdns.c`
3. 重启：停 28537 → `setsid nohup ./hk_mdns -c hk_mdns.services.txt > hk_mdns.log 2>&1 &` → 写 `oom_score_adj=-1000`
4. 验证：PC 查 5353（应与切换前逐字节一致）+ iPad 已知答案里仍有两个桥
5. 回滚：恢复 v1 二进制并重启

影响面：**mDNS 响应中断约 1 秒**；HA、QEMU、HomeKit 配对状态都不受影响。

> 注意：服务表文件已经存在，所以 `haosctl status` 现在会报 `mdns.services=2 / services_source="file"`，而线上二进制其实还是硬编码版——切换后二者才真正一致。

## step 3 已切换上线（2026-12-11 15:5x）

- 手机现在是 **v2**：`hk_mdns`（23408 字节）+ `hk_mdns.c`（19583 字节），单实例 pid 6550，
  参数 `-c hk_mdns.services.txt -i 192.168.1.100`，`oom_score_adj=-1000`。
- 回滚材料保留：`hk_mdns.v1.bak`、`hk_mdns.c.v1.bak`、`hk_mdns_v2`、`hk_mdns_v2.c`。
- PC 侧验证 9/9 通过（`scripts/_verify_mdns_live.ps1`）：654 字节、两条桥、SRV 21064/21065、TXT、A=192.168.1.100。
- `haosctl status` 现在报 `mdns.services=2 / services_source="file"`。

### 切换过程中踩到的坑（重要）

1. **`pgrep -x hk_mdns` 在这台 Termux 上返回空**（comm 明明是 `hk_mdns`）→ 脚本没杀老进程、也没检测到新进程，
   结果 **5353 上同时存在 3 个响应器**（`SO_REUSEADDR` 允许多个 bind）。已改为 argv0 扫描并清理成单实例。
   **结论：进程查找一律用 `/proc/*/cmdline` 的 argv0 basename，不要用 `pgrep -f` / `pgrep -x`。**
2. 回滚分支用 `cp -p` 还原了源码（保留时间戳，看起来像没动）——排障时别被 mtime 骗了。
3. 全程 **mDNS 没有中断**：被保留的 v2 实例一直在服务，清理只是杀掉了另外两个。

## step 2 已实现并验证（2026-12-11）

`haosctl` 升到 **2.0.0-step2**，新增 `start/stop/restart/reset`、`ports`、`mdns`、`swap/protect/sshd`、`config`。
同时部署 `haosctl_cfg.py`（手机上没有 `jq`，配置读写/校验/原子写入走 python3）与 `app.config.json`。

### 安全闸（关键设计）

会中断运行中服务的命令 **默认拒绝执行**，必须显式 `--confirm <token>` 或 `HAOSCTL_ALLOW_DESTRUCTIVE=1`，
否则 **exit 9**：

| 命令 | token |
|---|---|
| `stop` / `restart` / `reset` | `stop-qemu` |
| `monitor system_reset\|system_powerdown\|quit` | `stop-qemu` |
| `ports remove` / `monitor hostfwd_remove` | `remove-port` |
| `mdns stop` | `mdns-down` |
| `swap off` | `swap-off` |
| `protect off` | `protect-off` |
| `sshd stop` | `sshd-stop` |

### 验证结果（全程 QEMU 6777 / HA UI 200 未受影响）

- 11 个破坏性命令全部 rc=9，状态零变化。
- `start`（QEMU 在跑）→ `{"ok":true,"already_running":true,"pid":6777}`，**无任何副作用**。
- `start --dry-run` → 打印完整 argv（含 hostfwd、icount、monitor），不启动任何进程。
- `ports list`（运行时 + 配置）、`ports add` 真实 monitor 生效、端口冲突 → rc=5、
  `ports remove --confirm remove-port` 真实移除；增删后 HA/HomeKit 端口均正常。
- `mdns reload`：**先校验服务表**，不通过就完全不碰运行中的进程；通过后重启约 1 秒，PC 侧 9/9 通过。
- `config init/get/set/validate`：非法配置被拒（rc=2）且文件未被写坏；写入为临时文件 + `os.replace` 原子替换。
- `doctor` 22/22 OK。

### 电源路径（已由用户验证，不再待办）

`start` 的真实启动路径、`stop / restart / reset` 的实际效果已由用户自行验证通过，
不再作为待办项跟踪；`--dry-run` 仍保留，用于上线前审阅将要执行的 argv。

## 工具链与 App（2026-12-11）

**全部装在工作区内**，没有写系统目录、没有改全局环境变量：

```
N:\Apps\WORKSPACE\.toolchain\
├─ jdk-17\jdk-17.0.21.1+2      (JAVA_HOME)
├─ android-sdk\                 (ANDROID_HOME / ANDROID_SDK_ROOT)
│   ├─ cmdline-tools\latest\  platforms\android-34  build-tools\34.0.0  licenses\
├─ gradle\gradle-8.7\bin
├─ gradle-home\                 (GRADLE_USER_HOME)
├─ android-user-home\           (ANDROID_USER_HOME，debug keystore 也在这)
├─ downloads\                   (原始 zip，可删)
└─ env.ps1                      (每次构建前： . env.ps1)
```

- 构建：`Set-ExecutionPolicy -Scope Process Bypass; . N:\Apps\WORKSPACE\.toolchain\env.ps1; cd android-haos-app\app; gradle assembleDebug`
- 版本组合：JDK 17 + Gradle 8.7 + AGP 8.5.2 + Kotlin 1.9.24，compileSdk 34 / minSdk 28 / targetSdk 28。
- 产物：`android-haos-app\app\app\build\outputs\apk\debug\app-debug.apk`（约 7.2 MB），已 `adb install -r` 安装。

### App 结构（`android-haos-app\app`）

- `RootShell`：只有 `su -c`，参数走白名单字符集 + 单引号；JSON 走 stdin，不拼进命令行。
- `HaosCtl`：命令封装；破坏性操作（stop/restart/reset、hostfwd_remove）**必须带 `--confirm <token>`**，
  且 UI 上先弹确认框。
- `HaosService`：前台服务 + WakeLock/WifiLock/MulticastLock，10s 轮询（契约要求 ≥5s）。
  **不会自动重启 QEMU**；只有开机且 `app.config.json` 的 `autostart=true` 时才 `haosctl start`。
- `MainActivity / SettingsActivity / ServicesActivity / LogsActivity / AdvancedActivity` 五页。

### 当前卡点

- App 已装、已启动、前台服务与通知都正常（通知标题「HAOS 控制器」），
  但通知内容是「无法读取状态（检查 root / Termux）」。
- 原因：**Magisk 对 `com.haos.ctl`（uid 10700）的策略是 `policy=1`（拒绝）**——
  手机锁屏时弹窗无法应答，被自动拒绝。
- 解决二选一：
  1. 手机上解锁 → Magisk 管理器 → 超级用户 → `com.haos.ctl` 改为「允许」；
  2. 由我执行一条命令改策略（可随时在 Magisk 管理器里撤销）：
     `magisk --sqlite "UPDATE policies SET policy=2 WHERE uid=10700"`

## step 2 的前置注意事项（已记录，尚未执行）

- 复用 `_launch_fresh.sh` / `_status_fresh.sh` / `_reboot_watch.sh` 时，**必须把其中的 `pgrep -f` / `pkill -f qemu-system-aarch64` 换成 argv0 扫描**，否则可能误杀调用者自己的 shell（本次已实测会匹配到）。
- `stop/restart` 会真正停一次 HAOS（TCG 下约 10–20 分钟恢复），**开始前需要用户明确同意**。

## 与 TERMUX_CONTRACT.md 的差异 / 补充

- `ports[]` 取自 **QEMU monitor `info usernet` 的 HOST_FORWARD**（运行时真实转发），不是配置文件；拿不到时回退到内置默认表，并用 `ports_source` 标明来源。step 5 接入 `app.config.json` 后再加“已配置但未生效”的端口。
- 新增字段（契约未列，App 可直接用）：`qemu.count`、`qemu.threads`、`qemu.oom_score_adj`、`ha.ui_port`、`mdns.oom_score_adj`、`mdns.services_source`、`system.swap_file_active`、`system.lan_ip`、`sshd.pid`、`tmux.{haos,mon}`。
- `mdns.services` 在 `hk_mdns.services.txt` 存在前返回 `2` 且 `services_source="builtin"`（当前 C 响应器硬编码两条桥）。
- `monitor` 在 step 1 **只放行 `info` / `help`**，`system_reset`、`hostfwd_*` 等一律 exit 2，避免误触运行中的 QEMU。
- 手机上没有 `jq`，JSON 手工拼装；没有 `ss`，改用 `netstat` + `/proc/net/tcp{,6}` 回退。

## 环境事实（与交接文档不一致，务必注意）

1. **无 `ss` / `jq` / `busybox`**；有 `netstat`、`python3`、`tmux`、`clang`、`mtools`、`timeout`、`toybox`。
2. `df -k /data` 只输出一行，挂载点显示为 `/vendor/overlay/BluetoothHIDEnabler`（Magisk overlay），**不能按挂载点过滤**，取最后一行。
3. **当前运行的 QEMU 命令行里 hostfwd 只有 8123 / 4357 / 1883**；21064、21065 是运行时用 monitor 加的；**8124→80 没有生效**（`curl 127.0.0.1:8124` = 000）。交接文档里“启动脚本已含 8124”与运行实例不符，下次重启才按新脚本生效。
4. `netstat -c` 是**连续模式**（永不退出）。曾因拼接出 `-ltcpn` 把 `haosctl status` 挂死，已修。
5. `pgrep -f qemu-system-aarch64` 会匹配到调用者自己的 shell；`haosctl` 改为扫 `/proc/*/cmdline` 按 argv[0] basename 判定。
6. monitor 可连续多次连接，`read -t 0.6` 循环读取正常；所有 monitor 连接仍套了 `timeout` 兜底。

## 接手时未改动的东西

QEMU pid 6777、hk_mdns pid 28537、HA UI 200、镜像、grubenv、tmux 会话、swap、任何现有脚本——全部保持原样。step 1 只新增了 `~/haos/haosctl` 一个文件。

## 下一步

- step 2：`start / stop / restart / reset`、`ports add|remove`、`mdns start|stop|reload`、`swap / protect / sshd`、`config get|set`。
  **会真正操作运行中的 QEMU，开始前需要用户明确同意。**
- step 3：`hk_mdns.c` 改读 `hk_mdns.services.txt`（契约第 4 节），重编译 + 验证 LAN mDNS。
- step 4+：Android App（M2→M5）。

## mDNS 自动探测（2026-12-11 22:19）

- `haosctl` 升到 **2.1.0-autodetect**，新增 `mdns autodetect [--dry-run]`。
- 数据源：guest 串口 → `docker exec -i homeassistant python3` 内 zeroconf 浏览 `_hap._tcp.local.`。
- 过滤规则：只保留 advertised address 属于本机的服务（手机 LAN IP / guest slirp / 已知内部 id），
  实测正确排除了 LAN 上的两个 Yeelight 灯泡。
- 端口规则：优先沿用运行时 hostfwd；缺失时自动 `hostfwd_add` 并持久化到 `app.config.json`。
- 写入规则：只替换 `hk_mdns.services.txt` 的 `>>> hk_mdns autodetect <<<` managed 块，
  手工条目保留；候选表先过 `hk_mdns -C` 才替换；未发现服务时不动原表。
- App：服务页新增「自动探测并应用（无需手工编辑）」按钮（`HaosCtl.mdnsAutodetect()`，超时 120s）。
- 实测：App 点按钮 → 探测 2 条桥、写入、reload（hk_mdns pid 变更），PC 侧 9/9 校验通过；
  `hk_mdns.services.txt.bak-autodetect` 为自动生成的备份。

### 扩展：所有 mDNS 服务 + 端口转发（22:4x）

- `haosctl` → **2.2.0-autodetect-all**：先枚举 `_services._dns-sd._udp.local.`，再逐类型浏览；
  不再限定 `_hap`。
- `hk_mdns` → **v3**：TSV 支持 4 字段通用行 `type|instance|port|txt`（TXT 百分号转义，
  无值键允许省略 `=`）；新增 `_services._dns-sd._udp.local.` PTR 类型枚举；旧 11 字段 HomeKit 行不変。
- 端口：按 `(proto,guest_port)` 复用运行时 hostfwd，缺失时自动 `hostfwd_add`（tcp/udp）
  并持久化；特权端口/冲突自动换高段宿主端口。
- TXT 改写：`10.0.2.15:8123` 等 guest 地址会替换为 `192.168.1.100:映射端口`。
- 实测（2026-12-11 22:4x）：内部服务 3 条（2×`_hap` + 1×`_home-assistant`），
  LAN 侧 `_services` 枚举返回两种类型、`_home-assistant` SRV/TXT 正确、HomeKit 654 字节 9/9、
  HA UI 200；LAN 上的 AirPlay/Yeelight 等外部实例被地址过滤排除。
- 排除类型：可用 `HAOSCTL_MDNS_BLOCK="_ssh._tcp.local.,..."` 追加。
- 注意：mDNS 只提供 SRV 一个端口；没有 mDNS 公告的服务无法自动推断，需静态条目。

## App UI 整合（0.2.0，2026-12-11 23:1x）

- 从 5 个独立 Activity 改为**单 MainActivity + 底部四栏**：概览 / 服务 / 日志 / 设置；
  高级工具并入设置，旧 Activity 与布局已删除。
- `StatusStore`：唯一轮询源（10s），前台服务与所有页面共享同一份 `status --json` 快照，
  不再每页重复轮询；通知也由同一快照驱动。
- `Actions`：会改状态的操作串行（start/stop/restart/reset、autodetect、reload、config set、monitor）；
  日志/配置/服务表/自检走独立只读通道，长任务不会卡住整页。
- 概览：状态大卡（运行态/HA 200/pid/uptime）+ 主操作，端口/资源/mDNS 分卡；
  mDNS 自动探测放到概览与服务页两处入口。
- 服务：自动探测、已广播服务摘要、端口转发表、可折叠的手动 TSV 编辑器。
- 设置：内存/vCPU/CPU/icount/加速/swap 改为下拉选择；端口改成列表（开关+删除+添加对话框）；
  保存/保存并重启；高级工具（doctor、电池白名单、HMP monitor）。
- 支持 `am start -n com.haos.ctl/.MainActivity --ei tab N` 直达页面（快捷方式/调试）。
- 真机验证：四页切换正常（视图可见性 + 日志 `select tab`），各页数据读取 rc=0；
  概览显示 `运行中 / HA 200 / pid 6777 / 端口可达 / mDNS 3 条`；设置项回显
  `2048 / 1 / cortex-a76 / shift=3 / 单线程 / swap 2048`；无崩溃。
- 注意：自动探测依赖 guest 串口；若其它会话正占用串口会失败（本次实测 rc=1），
  服务表不会被破坏，稍后重试即可。

### 日志页优化（23:3x）

- 「200」等选项改为「最近 100/200/500/1000 行」，并补上「日志类型 / 显示行数」标签。
- 新增自动刷新开关 + 间隔选择（3/5/10 秒，默认 5 秒）；切到其它页面自动暂停、
  回来立即恢复；信息栏显示最后刷新时间、字符数与「自动 5 秒」。
- 日志视图每次刷新后自动滚到最新；关闭自动刷新时信息栏不再残留自动标记。
- 实测：开启后每 5 秒读取一次（23:37:44/49/54 与 23:38:06/11），
  切走后 7 秒 0 次读取，切回立即恢复；无崩溃。

## 增量日志 + 首页状态细化（0.3.0，2026-12-12 00:0x）

- `haosctl` → **2.3.1-logtail**：新增 `logs tail <serial|mdns> <offset> <lines>`，
  返回 JSON（offset/size/reset/truncated/text），首次取基线、之后按字节偏移只返回新增内容；
  单次增量上限 128KB，超过时保留最新一段并标记 truncated。
- App 日志页：首次/「重新加载」取基线；「增量刷新」与自动刷新只追加增量；
  超过 120K 字符自动裁剪；信息栏显示 `+N 字符 / 共 M 字符 / 时间 / 自动间隔`。
- 首页状态细化：已停止 / 启动中（30 分钟内 UI 未就绪）/ 运行中 / 异常（HTTP 非 2xx/3xx）/
  UI 未响应（连续 3 次 curl 失败，避免单次超时误报）；运行时长显示在状态标题旁。
- 状态信息集中为 2×3 栏：PID / CPU / 内存 / HA UI / sshd / A_TRY；
  顶部栏只显示阶段徽标 + 「更新于 HH:mm:ss」。
- `haosctl status` 的 HA UI curl 超时 3s→5s，降低低内存时的误报。
- 实测：基线 200 行 → 追加标记后「增量刷新」返回 `+20394 字符` 且文本包含标记；
  「重新加载」回到「初始 200 行」；自动刷新日志显示每 5 秒 `增量日志`。

### 日志栏滚动与样式（0.3.2）

- 修复「刷新后跳回顶部」：默认「跟随最新输出」，刷新后停在底部。
- 用户手动上滑自动暂停跟随，刷新保留阅读位置，并显示「↓ 最新」按钮；
  点按钮回到末尾并恢复跟随。
- 日志区改为深色终端面板（等宽、行距、浅色文字），新增跟随开关与回到最新按钮。
- 实测：跟随时刷新前后 `jump_visible=False`（仍在底部，info 从 +79 更新到 +139 字符）；
  上滑后 `follow=false / jump_visible=True`，刷新位置不变；点「↓ 最新」恢复 `follow=true`。
- 首页实测：`运行中 / 已运行 18h52m / PID 6777 / CPU 77% / 内存 1709MB / HA 200 /
  sshd 运行 / A_TRY 0`，顶部「更新于 00:04:12」。

## 首页状态/资源整理 + guest uptime（0.3.1，2026-12-12 01:1x）

- 运行时长改用 **guest 内核时间戳**（`boot.guest_uptime_sec`），不再用 QEMU 进程 etime。
  实测：QEMU elapsed 68678s（19h），guest uptime 723s（12m），HAOS 重启后显示 12m。
- 首页结构：操作按钮卡 / 运行状态卡 / 宿主资源卡 / mDNS 卡 分开；
  运行指标不再和按钮混在一张卡，也不在状态标题旁显示时长。
- 运行状态卡：HAOS 运行、PID、CPU、QEMU 内存、HA UI、sshd；「每 10 秒」+ 手动刷新。
- 首页移除端口转发卡；端口只在服务/设置页维护。
- 两个内存条目明确区分：`QEMU 内存`（进程 RSS）与 `宿主内存`（可用/总量 + swap），
  status JSON 新增 `system.mem_total_mb`。
- `haosctl` → **2.4.0-guest-uptime**；HA UI curl 超时 5s；单次超时不再误报 UI 未响应
  （连续 3 次才切换状态）。
- 实测：运行状态卡 `HAOS 运行 12m / PID 6777 / CPU 77% / QEMU 内存 1584MB / HA UI 200 /
  sshd 运行`；宿主内存 `可用 492 / 总 3673MB`；刷新按钮更新顶部「更新于」。

## UI 去重与文案清洗（0.3.3，2026-12-12 02:3x）

- 首页去掉 mDNS 功能面板；mDNS 探测/重载只保留在服务页（服务页新增「重载 mDNS」）。
- 日志去掉「跟随最新」开关，默认逻辑：刷新停在底部；手动上滑自动暂停并显示
  「↓ 回到最新」按钮；刷新保留位置；滚回底部自动恢复跟随。按钮放大为 254×94px 胶囊。
- 首页：状态标题旁不再显示时长；运行指标独立成「运行状态」卡（HAOS 运行时长、QEMU PID/CPU/
  内存、HA 网页、SSH）；「每 10 秒」说明与「立即刷新」按钮分离；首页不再显示端口/mDNS 面板。
- 文案清洗：
  - 「打开 HA」→「打开 HA 网页」，并说明用系统浏览器打开；
  - 「重启」→「重启 HAOS」；资源项改为「手机内存 / 磁盘 / 局域网 IP」；
  - 运行时长改用中文单位（分钟/小时）；guest uptime 随 HAOS 重启归零；
  - 设置页标签补单位（内存 MB、swap MB、smp 等），说明「保存到配置 / 重新载入配置 /
    保存并重启」各自作用；端口行加「启用」，删除增加确认弹窗；
  - 服务页/日志页按钮与说明具体化（重新载入服务表、保存并重载 mDNS、重新加载基线等）。
- 实测：首页无 mDNS/端口卡；服务页重载可用；日志上滑显示「↓ 回到最新」、滚到底部自动隐藏；
  端口删除弹出「删除端口转发」确认；设置底部文案完整可读。

## 二级页与设置收口（0.4.0，2026-12-12 03:4x）

- 设置页不再内嵌端口编辑和高级工具：
  - 运行参数卡右上新增「恢复默认」，恢复 2048 / 1 / cortex-a76 / shift=3 / 单线程 / 2048；
    只影响运行参数，端口与启动开关不变。实测先把内存改成 1024，再恢复为 2048。
  - 端口转发卡只保留摘要（共 6 条 / 5 条启用）和「管理端口转发」入口。
  - 新增「高级设置（不常用）」入口。
- 新增 `PortsActivity`：默认只读（没有删除按钮），右上「编辑」后才出现启停开关、删除、添加；
  删除二次确认；取消/保存；保存写 `app.config.json`，提示重启 QEMU 生效。
  设置页保存时会先读取磁盘上的最新 `ports`，避免旧 cfg 覆盖端口页的修改。
- 新增 `AdvancedActivity`：环境自检、电池优化白名单、QEMU monitor。
  常用命令下拉带中文说明，只填入输入框；危险命令二次确认；
  monitor 输出清理串口控制序列（`[K[D`）后再显示。
- 状态栏从 `primaryDark` 蓝改为 `surface` 白 + `windowLightStatusBar`（深色图标），
  导航栏同步白色；根因是主题显式写死 `android:statusBarColor=@color/primaryDark`。
- 版本 0.4.0 / versionCode 7；真机验证：设置入口、端口页只读/编辑/删除确认、取消返回、
  高级页 doctor 22/22 OK、`info usernet` 执行、恢复默认、状态栏截图。
- 未测试：任何 start/stop/restart/reset（按用户要求暂不验证电源路径）。
- 内存清理功能评估：未实现。`am kill-all` 可能连 Termux/QEMU 一起杀，且 Android 本身会回收后台；
  建议保持 OOM 保护 + swap，不提供全杀按钮。

## 服务页收敛 + 可读监控（0.4.1，2026-12-12 04:1x）

### swap 实测（只读）

- QEMU pid 6777：`VmRSS 1,361,528 kB`（1.30 GiB）、`VmSwap 1,403,724 kB`（1.34 GiB）、
  `VmSize 3,468,492 kB`、36 threads。
- `/proc/meminfo`：`MemTotal 3,761,320 kB`、`MemAvailable 538,620 kB`、`MemFree 56,540 kB`、
  `Cached 584,912 kB`、`SwapTotal 3,145,720 kB`、`SwapFree 1,298,172 kB`。
- `/proc/swaps`：zram0 已用 1,047,772 / 1,048,572 kB（几乎满）；
  `/data/local/tmp/swapfile` 已用 797,388 / 2,097,148 kB。
- 合计 swap 已用 **1,847,548 kB（1.76 GiB）**，QEMU 占 **1,403,724 kB（约 76%）**。
- 结论：**不能“杀后台后 swapoff”**。swapoff 需要把约 1.8 GB 换回内存；当前 MemAvailable 只有
  0.53 GB，杀掉其他应用也释放不出 1.3 GB+，会 OOM；QEMU 的 1.34 GB 换出也不会因杀应用自动消失。
  有效手段是降低 guest 内存（如 2048→1536）或调整 zram/swap；需要重启 QEMU，未执行。

### UI

- 服务页：自动探测说明补「什么时候用」/时长/限制；显示 live mDNS 状态；
  服务列表翻译为 HomeKit 桥 / Home Assistant 等，TXT 只显示键名。
- 服务页移除端口转发表（与端口页重复）和手动 TSV 编辑器；
  原始编辑器、仅重载、保存并重载移到高级设置。
- 首页运行状态第三行：mDNS 广播 / 端口可达数 / 手机 swap 已用总量；
  新增健康提示（swap ≥1GB 红字、内存低、HA 非 2xx）。
- 端口页显示可读服务名；新增 `Labels` 目录（端口/类型/HTTP/TXT/GB），未命中回退原始值。
- 版本 **0.4.1 / versionCode 8**；真机验证：服务页详细说明与可读列表、首页健康行与红字提示、
  高级页 mDNS 编辑器载入、端口页标签。
- 未测试：保存服务表/仅重载（避免打断广播）、任何电源路径。

### swap 字段、三档指示与端口卡片（同 0.4.1）

- `haosctl` → **2.4.1-swap**：新增 `qemu.swap_mb`（读 `/proc/<pid>/status` 的 `VmSwap:`）；
  文本输出也加 `swap=...MB`。已部署，备份 `~/haos/haosctl.bak-2.4.0`。
  实测 `status --json` 返回 `"swap_mb":1485`（随后约 1509），与 smaps 的 Swap 一致。
- App `Status` 解析 `qemu.swap_mb`；首页第三行显示「QEMU swap」精确 MB，
  「手机资源」卡单独显示「手机 swap 已用/总量」。
- 首页内存指示改为三档：`内存宽松`（绿）/ `状况一般`（琥珀）/ `内存紧张`（红）。
  判定：可用内存 <12% 或 swap≥60% 或 QEMU swap≥768MB → 紧张；<25% 或 swap≥30% 或 ≥256MB → 一般；
  其余宽松。指示仅在 QEMU 运行时显示。
- 设置页新增「界面显示」开关：关闭后只保留数值与三档判定以外的提示（实际是隐藏整行指示），
  存 SharedPreferences `ui/show_memory_indicator`，立即生效，不写入 app.config.json。
- 端口页规则改为白底圆角卡片：可读服务名 + 协议/端口映射 + 启用/停用胶囊；
  编辑模式显示开关与红色「删除」胶囊。真机验证只读/编辑均正常。
- 启动与保活文案细化：开机自启依赖 Termux:Boot、保持唤醒明确为 CPU 唤醒锁、sshd 默认 8022、
  A_TRY 为失败计数（关闭保留，3 次救援）。
- 底栏服务图标改为分享/广播图标，设置保留扳手/偏好图标，已区分。
- 真机验证：QEMU swap 1509MB 显示、三档红字与精确量、开关隐藏/恢复、端口卡片只读/编辑、
  启动/保活文案、底栏图标。
- 未测试：保存端口/服务表、任何电源路径。

## 虚拟磁盘回收 + Haier/DNS 调研（0.4.2，2026-12-12 05:1x）

### 虚拟磁盘

- `haosctl` → **2.5.0-disk**：新增 `disk info` / `disk trim`；备份 `haosctl.bak-2.4.1`。
- `disk info` 实测：`raw`、虚拟 32768 MB（32 GiB）、实际 9707 MB、手机剩余 5640 MB、`discard=true`。
- `disk trim` 实测：guest `fstrim -av` 在 `/mnt/data` 丢弃 22 GiB、`/tmp` 14.8 MiB、
  `/mnt/overlay` 83.9 MiB、`/mnt/boot` 31.1 MiB；但宿主实际占用仍 9707 MB，回收 0 MB。
- 原因：镜像本来就是 **raw 稀疏文件**，22 GiB 空闲区在宿主从未分配；9.5 GiB 基本都是
  guest 真实数据（`/mnt/data` 8.8G used + root/overlay/boot）。只有**先删除 guest 数据**，
  再 fstrim，QEMU 的 `discard=unmap` 才会把新释放的块打洞、缩小宿主文件。
- App 0.4.2 高级设置新增「虚拟磁盘」卡：格式/虚拟/实际/手机剩余/discard + 刷新 + 回收按钮；
  结果会按上述事实提示“0 回收 = 空闲块本来就是稀疏空洞”。
- 未做离线 `qemu-img convert`：镜像已稀疏，收益很低且需停机；不做。

### Debug Haier / DNS

- 工作区确实有 `Debug Haier Plugin` 会话，但其 scratchpad 为空，聊天内容不在本地文件里。
- HAOS 侧检查：
  - `custom_components/haier` 是 Home Assistant 集成；另有 `hacs`、`ha_file_explorer`、`tcl`、`xiaomi_miot`。
  - 没有 `custom_components/dns`；DNS 在 Supervisor 层：
    - `/mnt/data/supervisor/dns.json`：`servers=["dns://223.5.5.5","dns://119.29.29.29"]`、fallback。
    - `/mnt/data/supervisor/dns/coredns.json`：同样 servers + `locals=["dns://10.0.2.3"]`、debug=false。
    - `/mnt/data/supervisor/dns/hosts`：标准容器网络条目（hassio/supervisor/homeassistant/dns/observer 等）。
  - 因此“修复 DNS 的组件”实际是 **Supervisor CoreDNS 配置**（新增了 `10.0.2.3` 本地解析），不是 App 可独立管理的 custom component。
- 建议：**不加入完整配置工具**。Haier 集成配置在 HA（config flow/entities）；DNS 配置在 Supervisor，
  在 App 里复制一套编辑器会与 Supervisor 抢写、且需要重启 DNS 插件。若需要，只做只读诊断
  （上游/locals/hosts 数量、最近错误）或“重启 DNS 插件”，不做 JSON 编辑。

## 网络诊断 + Git 版本管理（0.4.3，2026-12-12 05:5x）

### 网络与插件诊断

- `haosctl` → **2.6.0-diag**：新增 `diag network`（宿主侧只读，不写 guest）。
  - 统计最近 300 KB `serial_fresh.log`：`DNS_ERRORS`（`hassio_dns[pid]`）、`PTR_ERRORS`、`HAIER_HITS`。
  - `collect` HA UI / QEMU / mDNS / 端口可达数。
  - 输出 `SUMMARY|...`，App 用绿/琥珀/红显示。
- 实测：`DNS_ERRORS 1382`、`PTR_ERRORS 1205`、`HAIER_HITS 1`；最近错误是
  `PTR IN 10.x.in-addr.arpa ... SERVFAIL 30s`；`HA_UI 200 / QEMU 6777 / mDNS 3 / PORTS 5/5`。
  结论：“注意：DNS 反向解析错误 1205 条，检查 coredns/locals/上游”。
- 首版尝试在 guest 内跑 `docker logs`/DNS 查询，但串口同时被 Debug Haier 会话和 PTR 日志风暴打断，
  多行 Python/heredoc 留下 `>` 续行；改为**宿主侧日志诊断**后稳定，且串口忙时也能用。
- App 0.4.3 高级设置新增「网络与插件诊断」卡：运行按钮、彩色结论、可选中报告；不修改 guest。

### Git

- 在 `android-haos-app` 初始化 Git 仓库；便携 MinGit 2.56.1 装在
  `.toolchain/git`（不写系统 PATH，`env.ps1` 会前置 `git\cmd`）。
- `.gitignore` 排除 `app/app/build`、`.gradle`、`local.properties`、APK、Termux 二进制/备份；
  `.gitattributes` 强制 shell/Python/Kotlin/XML/JSON/MD 使用 LF，避免 `haosctl` 在手机上出现 CRLF。
- 基线提交：`b94dc32 Baseline: HAOS controller 0.4.2`。
- 本次诊断/文档/版本作为第二个提交（见 `git log --oneline`）。

## 0.5.0：界面设置 + 诊断重做 + 设置页分区（2026-12-12 06:2x）

### 界面设置（新 AppearanceActivity）

- 主题：跟随系统 / 浅色 / 深色；AppCompat DayNight + `values-night` 颜色；
  状态栏/导航栏图标随主题切换（`@bool/light_system_bars`）。
- 字体：内置 `res/font/noto_sans_sc.ttf`（Noto Sans SC 可变字体，OFL，17.7 MB）。
  `app_font.xml` 指定 `android:fontVariationSettings="'wght' 400"`。
  **关键坑**：该字体 fvar 的默认 `wght=100`（Thin），不指定变体轴时界面会非常细；
  只在主题里写 `fontVariationSettings` 不生效，必须写在 `<font>` 资源上。
- 字体缩放：`follow_system_font_scale` 默认 `true`，所以 App 内字号跟随系统
  `fontScale`；关闭后用滑条独立调整 `80%–140%`，通过 `Configuration.fontScale`
  在 `attachBaseContext` 覆盖。各页通过 `BaseActivity` 生效。
- 二级页返回键：统一为 40dp 圆形 `ImageButton` + `ic_arrow_back` 矢量图标
  （界面设置 / 高级设置 / 端口转发共用 `bg_back_button`）。
- 首页运行状态字体：`CardValue` 原为 `monospace`，会无视应用字体；已移除
  `fontFamily`，改走主题的应用字体（日志/诊断等代码区仍保留 monospace）。
- 验证：深色/浅色切换、状态栏图标、字体开关来回、字体缩放 80%–140%、
  字体预览（中简/繁/英/法/德/西/俄/希/日/韩/越）、三个二级页返回键均正常，
  无 AndroidRuntime 崩溃。真机验证后已恢复为系统主题/系统缩放/内置字体。

### TODO：字重分层

- [ ] 优化界面字重以提高文本可读性：当前除标题/状态等少数 `bold` 外，
  大多数正文/标签/数值共用 `wght 400`，这是初始设计未考虑字重层级导致的，
  不是字体本身没有多档字重。后续应按层级分别使用常规/中粗/粗字重，
  并在可变字体上验证 `android:textStyle` 与 `fontVariationSettings` 的组合效果。

### 设置页分区

- 顶部「HAOS 运行配置」：运行参数 / 启动与保活 / 端口转发，随后是「保存运行配置」卡。
- 按钮改名并重排：「保存配置（不重启）」「放弃修改并重新读取」「保存并重启 HAOS」；
  明确说明只作用于 HAOS 配置，界面设置立即生效。
- 底部新增「应用与工具」分区（界面设置、高级设置）；以后 App 级设置继续加在这里，
  不再与 HAOS 运行配置混排。

### 网络与解析诊断重做（haosctl 2.7.0-diag2）

- 快速诊断：宿主只读；按 SERVFAIL / 超时 / NXDOMAIN / PTR / 内部名称 / 自定义集成分类，
  提取 Top 名称；探测手机当前 DNS 上游（getprop）并实测 `example.com`。
- 深入诊断（`--deep`）：串口读取 `ha dns info`、`/etc/resolv.conf`、容器状态，
  并在 homeassistant 容器内用 `socket.gethostbyname` 解析
  `homeassistant` / `supervisor` / `example.com`。
- 输出结构化 `FINDING|tone|title|detail|hint` + `SECTION|DETAIL|`；
  App 按颜色/建议渲染，可展开原始数据。
- 实测发现：PTR 失败 6k+ 条的根因是 CoreDNS 把反查转发到 `1.0.0.1:853`（DoT）超时；
  新增「CoreDNS DoT 上游超时」告警，PTR 提示指向该告警。
  上游 8.8.4.4 / 119.29.29.29 / 223.5.5.5 正常；
  guest 内 `homeassistant=172.30.32.1`、`supervisor=172.30.32.2` 正常。
- 串口修复：`ha dns info` 会吞掉串口后续输入，所有 `ha` 命令加 `</dev/null`；
  `guest_run_block` 改为逐行 30ms 发送，避免长命令丢字符/丢行。
- 描述改为「网络与解析诊断」，明确不是 Haier 专用，可排查内部名称解析/插件/集成问题。

### 构建/部署

- 0.5.0 / versionCode 11；APK 17.8 MB（字体占主要体积）。
- 已部署到手机：`~/haos/haosctl`（备份 `haosctl.bak-2.6.0`），并 `adb install -r`。
- HA UI 200、QEMU pid 6777 全程未受影响。

## 0.5.1：回滚 0.5.0 后重做（2026-12-12 08:5x）

### 为什么回滚

上一个提交 `793c949`「Compact runtime parameters and add font weight hierarchy」被判定不可接受：
运行参数卡的双列网格过挤，字重分层的实现方式也有疑虑。处理方式：

```bash
git branch -f discarded/font-weights-compact 793c949   # 保留，可随时找回
git tag -f discarded-0.5.1 793c949
git reset --hard db45efb                               # 回到 0.5.0 发布版
```

重新构建 0.5.0 并 `adb install -r`，确认手机回到上一版，然后按新方案重做两件事。

### 踩到的坑：手机与 PC 时区差 1 小时

`dumpsys package com.haos.ctl` 的 `lastUpdateTime` 是**手机本地时间（+08:00）**，
PC 是 +09:00。手机上显示 `07:03` 实际对应 PC 的 `08:03` 构建，
**不能**据此判断「新包没装上」。核对构建时间要用 `adb pull` 下来的 APK 大小/时间，或直接 `adb install` 的返回。

### 重做一：字重分层（四个独立字体族）

被舍弃版的写法是 `textStyle="bold"` **叠加** `fontVariationSettings`，两者会互相干扰
（合成粗体压在变体轴上），粗细不可控。新方案改为**每个字重一个字体族，全程不用 `textStyle`**：

| 文件 | 字重 | 用途 |
|---|---|---|
| `res/font/app_font.xml` | 400 | 正文/说明（主题默认） |
| `res/font/app_font_500.xml` | 500 | 字段标签、字段数值、按钮、设置行、底栏 |
| `res/font/app_font_600.xml` | 600 | 卡片标题、分区小标题、胶囊徽标、强调数值 |
| `res/font/app_font_700.xml` | 700 | 应用标题、二级页标题、首页状态词 |

- 四个 XML 都指向同一个 `noto_sans_sc.ttf`，只钉死 `wght` 变体轴，APK 不变大。
- `themes.xml` 新增/改写样式：`AppTitle` 20sp/700、`PageTitle` 18sp/700、`StatusTitle` 22sp/700、
  `CardTitle` 15sp/600、`SectionHeader` 12sp/600、`PillText` 12sp/600、`CardLabel`/`CardValue` 13sp/500、
  `CardValueStrong` 13sp/600；四个按钮样式统一 500。
- 布局里 11 处 `android:textStyle="bold"` 全部替换成对应 `fontFamily`。
- 只改字重、不动字号，避免文字换行与卡片高度连带走样；日志/诊断的等宽区保持系统 monospace。
- 字体 `fvar` 实测：`wght` 轴 **100–900，默认 100**（所以正文必须显式钉 400，否则极细）。

### 重做二：运行参数卡（单列设置行）

- 7 行「标签 + 180dp Spinner」→ **6 行单列设置行**，每行 **44.2dp**（实测 116px @ 420dpi）。
- 行结构：左标签（500，15sp）＋ 右侧当前值（500，15sp，次要色）＋ `›` 箭头；
  `?attr/selectableItemBackground` 提供点击反馈。
- 点行弹出 `AlertDialog` 单选列表，选中即回填；当前值存在 `TextView.tag`，
  保存/恢复默认/读取配置的逻辑完全复用原实现（值仍从 6 个 Value TextView 读）。
- 分组：内存 / vCPU / CPU / swap 一组，icount / 线程模型一组，中间 1dp 分隔线。
- 高度：6 × 44.2 ≈ **265dp**（原 7 行带 48dp Spinner 约 375dp），省约 **110dp**，且不挤。
- 若配置里出现候选表之外的值（手工改过 `app.config.json`），该值会插到候选表最前面，不会显示错位。

### 验证记录（真机，全程未动 QEMU/HA）

- 版本 **0.5.1 / versionCode 12**，APK 18,689,058 字节，`adb install -r` 成功。
- 概览 / 服务 / 日志 / 设置 四页 + 界面设置页截图核对：标题 700、卡片标题 600、正文 400，
  层次可辨；无截断、无换行异常。
- 设置行实测 6 行均 44.2dp；点「内存（MB）」弹出 1024/1536/1792/2048/2560/3072 + 取消，
  取消后值不变。
- `logcat -b crash` 无 `com.haos.ctl` 记录；QEMU pid 6777、HA UI 200 未受影响。
- **未验证**：端口页 / 高级页的标题字重（逻辑未改，仅标题字体）。电源路径由用户验证，不再跟踪。

## 0.5.2：可读性与过渡打磨（2026-12-12 09:1x）

### 1. 手机内存单位

`可用 758 / 总 3673 MB` → `可用 758 MB / 总 3673 MB`（只有总量带单位，读起来像缺一个）。

### 2. 字重再调整：标签弱、数值强

0.5.1 把所有字段都设成 500，标签和数值一样重，层级没拉开。现在按「谁更重要」重排：

| 角色 | 字重 | 变化 |
|---|---|---|
| 字段标签 `CardLabel` | **400** | 由 500 降下来，靠次要色后退 |
| 字段数值 `CardValue` | 500 | 不变 |
| 设置行标签 `SettingRowLabel` | 500 | 不变（它是可点的对象） |
| 设置行数值 `SettingRowValue` | **400** | 由 500 降下来，作为「当前状态」后退 |
| 标题/卡片标题/徽标 | 700 / 600 / 600 | 不变 |

### 3. 性能数据上色（受控）

只给能反映健康状态的 6 个数值上色，其余（PID、运行时长、镜像占用、IP、sshd、mDNS）保持中性：

- `higherIsWorse`：CPU（60 / 85）、QEMU swap（256 / 768）
- `lowerIsWorse`：手机可用内存占比（25% / 12%）、磁盘剩余（3000 / 1500 MB）
- 二值状态：HA 网页 2xx/3xx 绿、否则红；端口转发全通绿 / 全断红 / 部分琥珀
- 三档颜色复用主题已有的 `ok` / `caution` / `warn`，没有引入新色板

### 4. 日志面板被压矮

原因不是「未知」：控制区（3 行 Spinner + 3 个按钮 + 两段说明 + 信息行）把
`layout_weight=1` 的日志面板挤到只剩约 480px。改法：

- 控制区压到 4 行：类型/行数并排、自动刷新 + 间隔 + 「说明」一行、按钮一行、信息行一行；
- 两段长说明收进「说明」对话框；
- 实测日志面板从约 480px 提升到约 820px（1080×2244 屏）。

### 5. 日志按终端主题着色（`LogHighlight`）

只区分四类结构，其余保持面板默认色：

| 元素 | 颜色 |
|---|---|
| 时间戳 `[12948.151882]` / `07:55:35,075` | 灰蓝 `#8FA3BF` |
| 级别 INFO / WARN / ERROR（DEBUG 走灰） | 蓝 `#7DD3FC` / 琥珀 `#FBBF24` / 红 `#F87171` |
| 已知进程名（homeassistant、systemd-resolved…） | 青 `#5EEAD4` |
| HTTP 状态码（`"GET / HTTP/1.1" 200`） | 绿 `#86EFAC` |

只给尾部 8 万字符上色（最多 6000 个 span），更早的历史仍可读、只是不带色。
实测取色命中：灰 7598 px、青 2457 px、蓝 927 px、绿 759 px。

### 6. 深浅色切换不再闪黑

三处问题叠在一起，逐个定位：

1. 重建时窗口短暂为空 → 先铺目标底色 + 内容淡出（110ms）→ 重建 → 内容淡入（150ms）。
2. 切深浅色时整个任务会短暂没有窗口 → 加一层**同色幕布** `CurtainActivity` 盖住空档，
   新界面首帧画好后幕布淡出（170ms）。
3. 幕布自己也是普通 Activity，会被 `uiMode` 变更一起重建（重建时又黑一帧）→
   给它加 `android:configChanges="uiMode|..."`；同时幕布窗口必须 `windowIsTranslucent=true`，
   否则幕布淡出时透明像素会被合成成黑色。

**实测验证**（`screenrecord` 之外的连拍法：点击后立刻连续 `screencap`，逐帧算亮度）：

| 场景 | 结果 |
|---|---|
| 浅 → 深（修复前） | 出现 1 帧 100% 纯黑（唯一色 `#000000`） |
| 浅 → 深（修复后） | 浅色内容 245 → 幕布 17.5（`#0B1220`）→ 深色内容 29.9，**无黑帧** |
| 深 → 浅（修复后） | 深色内容 → 幕布 `#F3F5F9` → 浅色内容，**无黑帧** |
| 字号/字体重建 | 无黑帧（窗口底色与内容一致，淡出即过渡） |

### 验证记录

- 版本 0.5.2 / versionCode 13；概览、日志、设置、界面设置逐页截图核对。
- 概览：手机内存单位正确、CPU 琥珀 / HA 200 绿 / 端口 5/5 绿 / QEMU swap 红 / 磁盘绿。
- 日志：面板高度、四色着色、说明对话框（`btnHelp`）。
- 界面设置：主题三档切换、字体开关、字号滑条均无崩溃，切换过渡已如上验证。
- QEMU pid 6777、HA UI 200 全程未受影响。

## 0.6.0：日志面板压缩 + 首页分组（2026-12-12 09:4x）

### 1. 日志控制面板：单列设置行 + 默认折叠

- 三行 Spinner/Switch 换成与设置页一致的**单列设置行**（44dp，右侧值 + `›`，点行弹单选对话框）：
  「日志类型 / 初始行数 / 自动刷新（关闭 · 3 秒 · 5 秒 · 10 秒）」。
  自动刷新原来是一个 Switch + 一个 Spinner，现在合并成一行一个选择。
- 实测：只换行样式时卡片几乎没变矮（253dp vs 256dp）——省下的行高被按钮行吃掉了。
  因此再加一层**折叠**：默认收起，只留「日志设置  串口日志 · 200 行 · 手动  ›」一行摘要，
  点开才展开三行设置。
- 实测高度：控制卡 253dp → **185dp**，日志面板 291dp → **364dp**；展开设置时面板相应变矮。

### 2. 日志面板「全屏」

- 面板右上角新增「全屏 / 退出全屏」按钮。
- 进入全屏时：隐藏控制卡 + 顶部栏 + 底栏（`FullscreenHost` 由 `MainActivity` 实现），
  面板仍是 **16dp 边距的圆角卡片**，只是拿到整块内容区；退出后全部恢复。
- 切到其它页或销毁视图时自动退出全屏，避免状态残留。

### 3. 首页运行状态：分组 + 文案 + 上限对比

原来 9 个指标 3×3 平铺，顺序是历史堆积（运行时长/PID/CPU 一行，内存/网页/SSH 一行……），
没有任何信息关联。现在按「谁属于谁」分成三组，每组一行小标题：

| 分组 | 指标 |
|---|---|
| HAOS | 运行时长 · 网页状态 · 端口转发 |
| QEMU 进程 | PID · CPU ；常驻内存（已用/上限）· 换出内存（已换出/上限） |
| 宿主服务 | SSH · mDNS 广播 |

- 「HA 网页 200」这个格子没人看得懂 → 标签改成「网页状态」，值改成 **`正常 (200)`** /
  `异常 (503)` / `无响应`，颜色仍按状态走。
- 内存/swap 增加上限对比：`1015 / 2048 MB`、`1689 / 2048 MB`。
  上限来自 `haosctl status` 的新字段 `qemu.mem_max_mb`。

### 4. haosctl 2.8.0-mem-max（已部署）

- 新增 `qemu.mem_max_mb`：优先解析运行中 QEMU `cmdline` 的 `-m`，其次 `app.config.json` 的
  `memory_mb`，最后回退 2048。
- 文本输出同步改成 `mem=1015/2048MB`。
- 部署：`~/haos/haosctl`（备份 `haosctl.bak-2.7.0-diag2`），实测返回 `"mem_max_mb":2048`。

### 验证记录

- 版本 0.6.0 / versionCode 14，`adb install -r` 成功。
- 日志页：默认收起只显示摘要行；展开后三行设置可见；点「日志类型」弹出选择框（串口日志/mDNS 日志/取消）。
- 全屏：进入后顶部栏与底栏隐藏、面板占满且保持圆角；退出后恢复。
- 首页：分组标题与顺序正确，`网页状态 正常 (200)`、`常驻内存 1015 / 2048 MB`、`换出内存 1689 / 2048 MB`。
- `logcat -b crash` 无 `com.haos.ctl` 记录；QEMU pid 6777、HA UI 200 未受影响。

## 0.6.1：底栏图标重做（2026-12-12 10:0x）

原图标用的是系统内置的 `ic_menu_*`（眼睛、分享、时钟、扳手），线条细、风格旧，
而且和栏目语义对不上（日志用时钟、设置用扳手）。

### 图标

- 全部换成自绘矢量，24dp 视口，**两套状态**：未选中空心线条（stroke 1.9）、选中实心。
- 语义与栏目对齐：

| 栏目 | 图形 | 未选中 | 选中 |
|---|---|---|---|
| 概览 | 四象限仪表盘 | 4 个空心圆角矩形 | 4 个实心圆角矩形 |
| 服务 | 广播信号（对应 mDNS） | 空心圆点 + 细弧线 | 实心圆点 + 粗弧线（2.6） |
| 日志 | 终端窗口 | 空心窗口 + `>` `_` | 实心窗口，提示符/光标用 `evenOdd` 挖空 |
| 设置 | 三组滑杆 | 空心旋钮 | 实心旋钮 |

- 文件：`ic_nav_{overview,services,logs,settings}.xml` 与 `_filled` 版本，共 8 个。
- `MainActivity.updateNav` 按选中状态 `setImageResource` + `setColorFilter`，
  选中色 `nav_selected`、未选中 `nav_normal`。

### 对齐

- 图标 22dp → **26dp**（更有存在感），文字 11sp → 10.5sp。
- 原来的问题是图标离文字太远（约 13dp 的空白）：CJK 字体行高把文字压在行框底部。
  处理：`includeFontPadding=false` + 标签 `layout_marginTop="-2dp"` + 条目 `paddingTop=4dp`，
  实测视觉间距收到约 4dp，图标与文字读作一个整体，上下留白也基本均衡。

### 验证

- 0.6.1 / versionCode 15；概览、服务两个选中态截图核对实心/空心切换正常。
- 底栏裁切放大核对：图标与文字贴合、四个图标粗细一致、无裁切。
- QEMU pid 6777、HA UI 200 未受影响。

## TODO（待办）

### 1. 主题切换 / 字体缩放的过渡（0.6.0 时提出，暂缓）

- [ ] 现象：切换深浅色或调整字体缩放时，界面会先淡出、再以新样式淡入，
      中间能感知到一次「内容消失又出现」的跳变，不是连续过渡。

  期望（验收标准）：

  - 切换全过程**界面内容始终可见**，不出现空白帧或纯底色帧；
  - 旧内容淡出与新内容淡入**同时进行**（交叉淡入），而不是先后发生；
  - 主题切换与字体缩放两条路径观感一致。

  已知约束：AppCompat 切换深浅色必然重建活动，因此任何方案都要能跨这次重建；
  具体用哪种实现**不做限定**，由后续工作按当时的平台能力自行选择并验证。

### 2. 日志设置展开后的层级缩进（2026-12-12 提出）

- [ ] 现在展开「日志设置」后，下面三行（日志类型 / 初始行数 / 自动刷新）与标题行**同宽**，
      都顶到卡片的左右内边距，视觉上看不出它们是标题行的子项。

  期望：展开后把三行**整体内缩**（建议 `paddingStart` +12~16dp），并在左侧加一条 2dp 竖线
  或更小的缩进标记，形成「标题 → 子项」的层级递进；行高可同步略降（44dp → 40dp）。

### 3. 全屏按钮改成线条图标（2026-12-12 提出）

- [ ] 现在是文字「全屏 / 退出全屏」，按钮宽度被文字撑开，压在日志面板右上角偏大。

  期望：换成**抽象线条图标**（四角外扩 = 进入全屏，四角内收 = 退出），24dp 线框；
  按钮缩成 32–36dp 的圆角小方块，去掉文字。面板是深色底，图标用白色 + 半透明底色，
  仍需保证可点面积 ≥ 40dp（可用 padding 扩大热区）。

### 4. 全屏过渡动画（2026-12-12 提出）

- [ ] 现在进入/退出全屏是**一步切换**（控制卡直接 `GONE` / `VISIBLE`，面板瞬间改变高度）。

  期望：类似「卷轴打开 / 合上」的渐变过渡——面板高度从一个锚点（顶部）平滑展开或收起，
  配合内容淡入淡出；同时顶部栏与底栏同步淡出/淡入。

  实现方向：用 `ValueAnimator` 驱动 `frameLog` 的 `layoutParams.height`（或对面板做
  `scaleY` + `pivotY`，但 scale 会拉伸文字，优先改高度），动画期间 `requestLayout`，
  结束后再收起/展开控制卡；注意与 `ScrollView` 的跟随逻辑（`following`）不打架，
  并在动画结束前不要触发 `updateJumpButton()` 误判。面板的圆角与外边距保持不变。

### 5. 底栏：图标与文字的间距 / 底栏高度（2026-12-12 提出）

- [ ] 现象：0.6.1 调完之后，图标和文字**又贴得太近**（约 4dp）。怀疑根因不是间距参数，
      而是底栏高度（58dp）本身偏窄，导致只能在「离得远」和「贴得近」之间来回妥协。

  调参历史（同一套图标、同一套字号，仅改标签上方间距）：

  | 标签 marginTop | 视觉间距 | 观感 |
  |---|---|---|
  | 1dp | ≈13dp | 太远，图标像「躲着文字」 |
  | -5dp | ≈1dp | 太近，几乎贴住 |
  | **-2dp（当前）** | **≈4dp** | 偏近，即本次反馈的状态 |

  期望：图标与文字既读作一组、又留出呼吸感（目标约 6–8dp），整组在底栏内上下均衡。

  要求：**先做方案对比再决定是否迭代**——把「新方案」（例如把底栏高度从 58dp 提到 62–64dp，
  重新分配图标/文字/内边距，而不是继续用负 margin 硬凑）与「当前 -2dp 中间态」并排截图对比，
  再决定采用哪个；对比结果记回本节。

### 6. 底栏图标的视觉风格（2026-12-12 提出）

- [ ] 「未选中空心 / 选中实心」的成对机制和代码实现没问题，**可能仍会换图形风格**
      （当前是圆角矩形 + 1.9/2.6 描边这一套）。

  期望：保留成对结构不变；换风格时只替换 8 个矢量文件，不改 `MainActivity` 与布局。

### 7. 顶栏压缩（2026-12-12 提出）

- [ ] 顶栏只有「应用名 + 更新于 HH:mm:ss + 状态胶囊」，信息量很少，却占了约 90dp 高度
      （20sp 标题 + 12sp 时间 + 上下 14/12dp 内边距）。

  期望：压缩成更紧凑的形态（例如标题与状态胶囊同一行、更新时间并入更小的副行），

  **但要保留美观的留白，不要极限压缩**——控件不能贴到状态栏或下方分隔线。

  参考：省 20–30dp 即可，视觉上仍要呼吸得开。

## 探针脚本（只读，可重跑）

`scripts/_probe_env.sh`、`_probe_env2.sh`、`_probe_mon.sh`、`_probe_mon2.sh`、`_probe_ss.sh`、`_probe_udp_state.sh`、`_probe_udp_diff.sh`、`_test_haosctl.sh`、`_test_listen_fallback.sh`
