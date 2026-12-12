# APP_SPEC：Android GUI 控制器（只与 Termux 交互）

> 目标：用最简单、最稳的方式管理现有 Termux + QEMU + HAOS 环境。
> **不打包、不自编译 QEMU**；App 只做 GUI + 前台服务 + 调用 Termux 脚本。
> 设备：Pixel XL / Android 9 / Magisk root；Termux 已安装，`~/haos` 内已有 QEMU/镜像/脚本。

---

## 1. 目标与非目标

### 目标
1. 一键启动/停止/重启 QEMU 里的 HAOS。
2. 前台服务保活；开机自启；电池白名单；Wi-Fi/组播锁。
3. 查看状态（QEMU、HA UI、端口、内存、磁盘、swap、日志尾部）。
4. 编辑基础设置（内存、CPU、icount、端口转发、mDNS 服务表、自启、swap、OOM 保护）。
5. 管理 `hk_mdns`（HomeKit 发现）和 `sshd`。
6. 查看/分享串口、QEMU、mDNS 日志。
7. 高级：QEMU monitor（强制复位、动态端口转发）。

### 非目标（本阶段）
- 不打包/编译 QEMU、不内置 BIOS/镜像。
- 不做 TAP/桥接“全网暴露”（可作为后续高级模式）。
- 不做 HA 的完整管理（用户仍用 HA Web UI）。
- 不替代 Termux；App 是 Termux 的前端和守护者。

---

## 2. 关键设计决策

| 决策 | 选择 | 理由 |
|---|---|---|
| QEMU 来源 | 现有 Termux `qemu-system-aarch64` | 不打包，最小工程 |
| 脚本入口 | `su -c /data/data/com.termux/files/home/haos/haosctl <cmd>` | root 已具备；无需 Termux 外部命令权限 |
| 备选入口 | Termux `RUN_COMMAND` intent | 不直接给 App root；需要 `allow-external-apps` |
| 不推荐 | App 内 SSH 到 127.0.0.1:8022 | 多一层 sshd 依赖 |
| mDNS | 继续用 `hk_mdns`（C，~2.3 MB） | 已验证；NsdManager 作为后续实验 |
| 服务配置 | 文本/TSV 文件（`hk_mdns.services.txt`） | C 端无需 JSON 库；App 易读写 |
| 生命周期 | `haosctl start` 用 tmux/setsid 启动 QEMU，立即返回 | App/服务被杀不影响 QEMU |
| 状态 | `haosctl status --json` 轮询 | 统一输出，App 不解析 shell 细节 |
| 端口/高级设置 | 设置页只放入口，编辑在独立二级页 | 默认只读，避免误删/误操作；低频功能不挤占主设置 |
| 状态栏 | `surface` 白底 + `windowLightStatusBar` | 与白色顶栏一致，深色时间/图标可读 |

---

## 3. 用户故事（MVP）

- 我打开 App，看到“运行中 / HA UI 200 / 8123 / 21064 / 21065”。
- 我点“停止”，HA 停机；点“启动”，HA 恢复，UI 200。
- 我改内存 2048→1536，重启生效，App 显示新值。
- 我加一个端口 1883→1883，保存后可在局域网访问。
- 我加一个 mDNS 服务（类型/实例/端口/TXT），reload 后局域网能查到。
- 我重启手机，App 自动启动 QEMU/hk_mdns，HA 自己恢复。
- 我在锁屏/内存压力下，HA 不被 LMKD 杀；App 通知常驻。
- 我看串口日志最后 200 行，并分享。

---

## 4. 架构

```
┌──────────────────────────── Android App (Kotlin) ────────────────────────────┐
│ MainActivity + 底部四栏：概览 / 服务 / 日志 / 设置；端口/高级设置各自二级页      │
│ StatusStore（唯一轮询源，所有页面共享一份 status 快照）                        │
│ Actions（命令串行；只读操作用独立通道，不阻塞长任务）                          │
│ ForegroundService (startForeground, START_STICKY, Wake/Wifi/Multicast locks)  │
│ BootReceiver → startForegroundService                                         │
│ RootShell: su -c "<haosctl> ..."                                              │
│ StatusStore: 每 10s 调 haosctl status --json（服务与所有页面共享）             │
└───────────────────────────────────┬──────────────────────────────────────────┘
                                    │  su -c
┌───────────────────────────────────▼──────────────────────────────────────────┐
│ Termux: /data/data/com.termux/files/home/haos/haosctl                        │
│  - 读 app.config.json / hk_mdns.services.txt                                 │
│  - 启停 QEMU（tmux/setsid）、hk_mdns、sshd、swap、保护                        │
│  - 调 QEMU monitor (127.0.0.1:4444)                                          │
│  - 输出 JSON                                                                 │
└───────────────────────────────────┬──────────────────────────────────────────┘
                                    │
                     QEMU (现有二进制) + HAOS 镜像 + hk_mdns(C)
```

**关键**：App 不直接管理 QEMU 子进程；`haosctl` 用 tmux/setsid 让 QEMU 独立存活，App 只做控制/观察。

---

## 5. 页面与功能

> 0.4.0 起为**单 MainActivity + 底部四栏**：概览 / 服务 / 日志 / 设置。
> 端口转发与高级设置是独立二级页（`PortsActivity` / `AdvancedActivity`），设置页只保留入口。
> 5.1–5.6 是能力清单，实际归属：5.1→概览，5.2→设置，5.3→端口页，5.4→服务，
> 5.5→日志，5.6→高级页。可通过 `am start ... --ei tab N` 直达主页面。
>
> 底栏图标（0.6.1）：全部是自绘 24dp 视口矢量，**未选中用空心线条、选中用实心图形**，
> 由 `MainActivity.updateNav` 按选中状态切换 drawable 并着色（`nav_selected` / `nav_normal`）。
> 语义：概览=四象限仪表盘、服务=广播信号、日志=终端窗口、设置=滑杆。
> 已知待改进（详见 `PROGRESS.md` 的 TODO 5–7）：底栏图标与文字的间距需连同底栏高度一起重新权衡、
> 图标风格可能再换、顶栏信息量少可压缩但需保留留白。

### 5.1 Dashboard
- 状态分级：已停止 / 启动中 / 运行中 / 异常 / UI 未响应；
  HA UI 单次 curl 超时不做结论（连续 3 次失败才显示「UI 未响应」）。
- **运行时长使用 HAOS guest 自身的内核时间戳**（随 guest 重启归零），
  不再使用 QEMU 进程 etime；显示在独立「运行状态」卡里，不在状态标题旁。
- 操作按钮与运行指标**分开两张卡**：上卡是阶段 + 操作，下卡是运行状态。
- 运行状态卡（0.6.0 起**按归属分三组**，每组一行小标题，不再 3×3 平铺）：
  - 「HAOS」：运行时长 / 网页状态 / 端口转发（可达 N/M）；
  - 「QEMU 进程」：PID / CPU；常驻内存（已用 / 上限）/ 换出内存（已换出 / 上限），
    上限取 `haosctl` 的 `qemu.mem_max_mb`（guest 配置内存）；
  - 「宿主服务」：SSH / mDNS 广播（运行 · N 条）。
- 「网页状态」显示的是 HTTP 探测结果，用可读文案而不是裸状态码：
  `正常 (200)` / `异常 (503)` / `无响应`。
  下方显示三档内存指示：
  - **内存宽松**（绿）/ **状况一般**（琥珀）/ **内存紧张**（红），附带一行解释；
  - 依据可用内存百分比、swap 使用率和 QEMU swap 量判定；仅在 QEMU 运行时显示；
  - 可在「设置 → 界面显示」关闭，关闭后只保留数值。
  说明文本「状态每 10 秒自动更新」与「立即刷新」按钮分离；顶部全局栏只保留阶段徽标 + 最后更新时间。
- 首页**不显示端口转发栏目**，也**不显示 mDNS 功能面板**；端口与 mDNS 的查看/操作集中在服务/设置页。
- 手机资源卡：手机内存（可用 MB / 总量 MB）、手机 swap（已用/总量，GB）、磁盘、镜像、启动轮数/A_TRY、局域网 IP；
  与「QEMU 内存 (RSS)」「QEMU swap」明确区分（进程常驻 / 进程换出 / 手机系统内存）。
- **健康配色（0.5.2）**：只给能反映健康状态的数值上色，其余保持中性（标签 400 / 数值 500）。
  - 连续值三档（绿 → 琥珀 → 红）：CPU（≥60 / ≥85）、QEMU swap（≥256 / ≥768 MB）、
    手机可用内存占比（≤25% / ≤12%）、磁盘剩余（≤3000 / ≤1500 MB）；
  - 二值状态：HA 网页 2xx/3xx 绿、否则红；端口转发全通绿 / 全断红 / 部分琥珀；
  - 复用的是主题已有的 `ok` / `caution` / `warn`，不引入新色板。
- 按钮：启动、停止、重启、强制复位（system_reset）。
- 最近日志：串口最后 20 行。

### 5.2 Settings
- 运行参数：内存 1024–3072 MB、vCPU 1–4、CPU cortex-a76/a72/a53、icount shift=3（推荐）、
  单线程/多线程、swap 0–3072 MB；右上「恢复默认」把运行参数恢复为
  2048 / 1 / cortex-a76 / shift=3 / 单线程 / 2048，端口、启动开关和其他设置不变。
  交互：**单列设置行**（每行 44dp，左侧标签、右侧当前值 + `›`），点任意一行弹出单选对话框，
  选中即回填；不再使用占高的 Spinner，也不做双列挤压布局。
  参数分两组（内存/vCPU/CPU/swap 为一组，icount/线程模型为一组），中间一条细分隔线。
- 启动与保活：
  - 开机自动启动 HAOS（需要 Termux:Boot 并获得自启动权限）；
  - 保持唤醒（阻止 CPU 休眠，会增加耗电）；
  - 启动时拉起 sshd（默认 8022，便于远程维护）；
  - 启动前重置 A_TRY（失败计数；关闭则保留，达到 3 次进入救援模式）。
- 界面设置：入口进入独立 AppearanceActivity（主题、字体、首页内存指示）。这些是 UI 偏好，
  存 SharedPreferences `ui`，立即生效，不写入 `app.config.json`。
- 端口转发：只显示摘要（共 N 条 / M 条启用）和「管理端口转发」入口；编辑在独立 PortsActivity。
- 高级设置：入口进入独立 AdvancedActivity（环境自检 / 电池白名单 / HMP / mDNS 服务表 / 磁盘 / 诊断）。
- 页面分区：上半部分「HAOS 运行配置」（运行参数 / 启动与保活 / 端口转发 + 保存卡），
  下半部分「应用与工具」（界面设置 / 高级设置）。保存按钮只作用于 HAOS 配置：
  「保存配置（不重启）」只写 `app.config.json`；「放弃修改并重新读取」丢弃未保存修改；
  「保存并重启 HAOS」会二次确认并中断 HA。

### 5.3 Ports（独立二级页 PortsActivity）
- 设置页点「管理端口转发」进入；默认**只读**，每条规则是独立白底圆角卡片：
  可读服务名（HA 网页 / HomeKit 桥 / MQTT 等）、协议与宿主→guest、右侧「启用/停用」状态胶囊；
  未知端口回退为「自定义端口」。编辑模式下方出现「删除」红色胶囊按钮。
- 右上「编辑」进入编辑模式后才出现：启用开关、删除、添加端口；删除有二次确认。
- 底部「取消」放弃修改并回到只读；「保存到配置」写入 `app.config.json`，重启 QEMU 后生效。
- 保存设置页时会在后台重新读取磁盘上的最新 `ports`，避免旧 cfg 覆盖端口页的修改。
- **`ports_source`**：`monitor`（运行时真实，优先）/ `config`（已保存未生效）/ `default`（回退）。
  当前实例只有 8123/21064/21065/4357/1883；8124 只在配置里，重启后才生效。
- 默认：
  - 8123→8123（HA UI，2026.4.1）
  - 8124→80（HA UI，2026.12.2 端口变化）
  - 21064→21064、21065→21065（HomeKit）
  - 4357→4357（observer）、1883→1883（可选）

### 5.4 Services（mDNS）
- 表格：类型（`_hap._tcp.local.` 等）、实例名、端口、TXT（键值对）。
- 默认两条 HomeKit 桥；支持新增/编辑/删除。
- 保存 → 写 `hk_mdns.services.txt`；点“Reload” → `haosctl mdns reload`。
- **“自动探测并应用”按钮** → `haosctl mdns autodetect`：枚举 guest 内所有 mDNS 服务类型，
  自动发现本机服务（HomeKit/HA 等）、自动补端口转发、按规则写入 managed 块并 reload，
  全程无需手工编辑；结果以 JSON/文本回显，编辑器随后刷新。
- 列表把类型转成可读名称（HomeKit 桥 / Home Assistant / 其他），显示实例、端口和配置/状态版本；
  TXT 只显示键名，避免长 URL 堆满页面；原始 TSV 编辑移到「高级设置」。
- 自动探测说明包含「什么时候用」（新装/更新集成、Add-on、HomeKit 桥，改端口或访问不到新服务时）、
  约 1–2 分钟、不重启 QEMU/HA、手动条目保留，以及「只发现主动广播 mDNS 的服务」的限制。
- 页内显示 live 状态：`mDNS 运行中 · N 条广播` / `已停止`。
- 手动 TSV 编辑器与「仅重载 mDNS」已移到「高级设置」；服务页只保留自动探测、live 状态和可读列表。
- 提示：TXT 的 `c#`/`s#` 变化时需更新；SSDP/广播类服务不在本组件范围。

### 5.5 Logs
- 日志类型：串口 / mDNS；**初始行数**：最近 100/200/500/1000 行（只影响首次/重新加载）。
- **增量读取**：首次加载取基线，之后「增量刷新」和自动刷新只拉取新增字节，不再重复拉 200 行。
- 「重新加载」回到基线；日志超过 120K 字符时自动裁掉最早部分。
- **自动刷新开关 + 间隔（3/5/10 秒，默认 5 秒）**；切页自动暂停、回来恢复；
  信息栏显示 `+N 字符 / 共 M 字符 / 时间 / 自动间隔`。
- 分享（FileProvider）；串口日志默认 `~/haos/serial_fresh.log`。
- 日志区为**深色终端风格**（等宽字体、行距、浅色文字）。
- 控制区压到 **三行单列设置行**（与设置页同一套 `SettingRow`：日志类型 / 初始行数 / 自动刷新，
  点行弹单选对话框；自动刷新把原来的开关 + 间隔合并成一行：关闭 / 3 / 5 / 10 秒），
  并且**默认折叠**：收起时只显示「日志设置 串口日志 · 200 行 · 手动 ›」一行摘要 + 三个动作按钮
  + 信息行；点摘要行展开设置。长说明收进「说明」对话框。
- **全屏**：面板右上角「全屏 / 退出全屏」，进入后隐藏控制卡、顶部栏与底栏
  （`FullscreenHost`），面板保持 16dp 边距的圆角卡片与深色终端外观，只扩大可用高度；
  切页或销毁视图时自动退出。
- 已知待改进（详见 `PROGRESS.md` 的 TODO）：
  ① 展开后的三行设置应与标题行区分层级（整体内缩 / 左侧竖线）；
  ② 「全屏」按钮改成线条图标并缩小；
  ③ 全屏切换补「卷轴」式高度过渡动画。
- **终端主题着色（0.5.2，`LogHighlight`）**：只区分时间戳（灰蓝）、级别
  （INFO 蓝 / WARN 琥珀 / ERROR 红 / DEBUG 灰）、已知进程名（青）、HTTP 状态码（绿）；
  只给尾部约 8 万字符上色（最多 6000 个 span），更早的历史仍可查看但不带色。
- 滚动默认逻辑（无开关）：刷新后停在底部，不会跳回顶部；手动上滑时自动暂停跟随并显示
  「↓ 回到最新」按钮；刷新保留当前阅读位置；滚动回底部会自动恢复跟随，点按钮也可回到末尾。

### 5.6 Advanced（独立二级页 AdvancedActivity）
- 环境自检：检查 root、Termux 工具、QEMU、镜像、端口、swap、hk_mdns/sshd，逐项 OK/FAIL。
- 电池优化白名单：请求系统把本应用排除在省电清理外，并显示结果说明。
- QEMU monitor（HMP）：输入命令，或从「常用命令」下拉选择；下拉只填入输入框，不立即执行。
  常用项带中文说明（`info usernet`=查看端口转发、`system_reset`=强制复位等）。
- 危险命令（`system_reset` / `quit` / `hostfwd_remove`）二次确认；
  monitor 输出会清理串口控制序列后再显示，避免 `[K[D` 堆叠。
- mDNS 服务表（高级）：编辑 `hk_mdns.services.txt`，支持重新载入、仅重载 mDNS、保存并重载；
  保存前校验，失败不改线上；一般用户优先用服务页自动探测。
- 虚拟磁盘：显示 raw 稀疏镜像信息（格式 / 虚拟容量 / 实际占用 / 手机剩余 / `discard=unmap`）；
  「回收未使用空间」在线执行 guest `fstrim`，不需要停 QEMU。
  若实际占用不降，说明空闲块本来就是稀疏空洞；只有先删除 guest 内的数据，再回收才会缩小镜像。
- 网络与解析诊断：**不是 Haier 专用**，排查访问不到域名、内部名称（homeassistant / supervisor /
  add-on）解析失败、DNS 超时、反向解析噪声与自定义集成报错。
  - 快速诊断：宿主只读，分类统计 SERVFAIL / 超时 / NXDOMAIN / PTR / 内部名称 / 自定义集成，
    提取 Top 名称，并探测手机当前 DNS 上游。
  - 深入诊断：通过 guest 串口读取 `ha dns info`、`/etc/resolv.conf`、容器状态，并在
    homeassistant 容器内测试 `homeassistant` / `supervisor` / `example.com` 解析；
    串口被占用时会失败，但不影响 HA。
  - 结论以 FINDING（绿 / 蓝 / 琥珀 / 红）+ 建议展示，可展开原始数据；不写 guest、不重启服务。

### 5.7 Appearance（独立二级页 AppearanceActivity）
- 主题：跟随系统 / 浅色 / 深色；DayNight + `values-night`，状态栏/导航栏同步。
- 字体：默认使用内置 **Noto Sans SC**（OFL，可变字体，`wght` 轴 100–900，默认 100），覆盖简体中文、
  拉丁字母、希腊/西里尔字母与常用符号；其它文字由系统字体回退。
  开关「跟随系统字体」切换回设备默认字体。
- 字重分层（0.5.1）：注册 400/500/600/700 四个独立字体族（`app_font`、`app_font_500/600/700`），
  每族在 `<font>` 资源里钉死 `wght` 变体轴；**统一不使用 `textStyle="bold"`**，
  避免合成粗体与变体轴互相干扰。
  - 700：应用标题、二级页标题、首页状态词
  - 600：卡片标题、分区小标题、胶囊徽标、强调数值
  - 500：字段数值、按钮、设置行标签、底栏
  - 400：正文与说明段落，以及字段标签 `CardLabel`、设置行数值 `SettingRowValue`
    （标签和「当前状态」后退，让数值/标题更突出）
- 字体缩放：开关「跟随系统字体缩放」默认开启，App 内字号跟随系统 `fontScale`；
  关闭后可用 80%–140% 滑条独立调整 App 内字号，不影响系统设置。
- 首页显示：内存三档指示开关。
- 所有界面偏好立即生效；字体/缩放变更会让页面自动 recreate。
- **平滑重建（0.5.2）**：重建前把窗口底色铺成目标主题底色并把内容淡出（110ms），
  重建后内容淡入（150ms）；切换深浅色时额外用同色幕布 `CurtainActivity`
  盖住「整个任务短暂没有窗口」的空档（该 Activity 声明 `configChanges="uiMode|..."`，
  窗口为 translucent，避免幕布自身被重建/淡出成黑）。实测连拍无纯黑帧。
- **已知未完成（见 PROGRESS.md「TODO」）**：目前只是「淡出 → 换主题 → 淡入」，
  不是真正的交叉淡入；期望是切换全程界面内容保持可见。主题与字体缩放都有此问题。

---

## 6. 生命周期与保活

- **ForegroundService**：
  - `startForeground(1, notification)`，通知含“运行中/已停止”和启动/停止按钮。
  - `START_STICKY`；`onTaskRemoved` 不停止服务。
  - `PowerManager.PARTIAL_WAKE_LOCK`（不释放，服务停止时释放）。
  - `WifiManager.WifiLock(WIFI_MODE_FULL_HIGH_PERF)`。
  - `WifiManager.MulticastLock`（接收/发送 mDNS 更稳）。
- **BootReceiver**：`RECEIVE_BOOT_COMPLETED` → `startForegroundService`；服务启动后调用 `haosctl start`（如果配置 autostart）。
- **电池优化**：引导用户 `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`；显示当前是否已豁免。
- **QEMU 存活**：`haosctl start` 用 `tmux new-session -d` 或 `setsid nohup`；QEMU 不是 App 的直接子进程；App 被杀不影响 QEMU。
- **崩溃恢复**：`haosctl status` 发现 QEMU 不在且 autostart → 自动 `start`；通知记录。
- **Root**：启动时 `su -c id` 检测；失败显示“需要 Magisk root”。

---

## 7. 与 Termux 的交互方式

### 方案 A（推荐，MVP）
```kotlin
Runtime.getRuntime().exec(arrayOf("su", "-c", "$HAOSCTL status --json"))
```
- 读取 stdout（JSON）、stderr、exit code。
- 超时 10s（start 除外，start 应立即返回）。
- 脚本内部：`export HOME=/data/data/com.termux/files/home`、`PATH=/data/data/com.termux/files/usr/bin:...`。
- 优点：无需 Termux 外部命令权限；root 已具备。
- 缺点：需要 Magisk 授权；App 有 root。

### 方案 B（无 root 授权给 App）
- Termux `RUN_COMMAND` intent：
  - action `com.termux.RUN_COMMAND`
  - extras：`com.termux.RUN_COMMAND_PATH`、`..._ARGUMENTS`、`..._WORKDIR`、`..._BACKGROUND`
  - 权限：`com.termux.permission.RUN_COMMAND`；Termux `~/.termux/termux.properties` 设 `allow-external-apps=true`。
- 脚本以 Termux 用户运行；需要 root 的操作（swap/tap/oom）在脚本里 `su -c`。
- 优点：App 不需要 root；缺点：配置多、权限授予易出错。
- MVP 先用 A；B 作为后续兼容。

### 方案 C（不推荐）
- App 内 SSH 到 root@127.0.0.1:8022（JSch/sshj）；需要 sshd 常驻；多一层依赖。

---

## 8. 数据与配置

### 8.1 App 设置
- SharedPreferences `ui` 保存 UI 偏好：`theme_mode`（system/light/dark）、
  `follow_system_font`、`follow_system_font_scale`、`font_scale`、
  `font_generation`、`show_memory_indicator`。
- 业务配置统一放 Termux 侧 `app.config.json`（App 通过 `haosctl config get/set` 读写），保证脚本/App 单一事实源。
- 状态 JSON 的 `qemu.swap_mb` 来自 `/proc/<pid>/status` 的 `VmSwap:`，App 首页直接展示。

### 8.2 配置文件
见 `config.example.json`。建议字段：
- `image`, `memory_mb`, `smp`, `cpu`, `icount`, `accel`, `tb_size`
- `monitor_port`, `serial_log`
- `ports[]`：`{proto, host, guest, enabled}`
- `mdns_services_file`
- `swap_mb`, `protect`（termux/sshd/qemu）
- `autostart`, `keep_awake`, `start_sshd`
- `guest` 预留：`mode: "slirp"`（后续 `tap`）

### 8.3 mDNS 服务表
- `hk_mdns.services.txt`：一行一个服务，`|` 分隔：
  ```
  # type|instance|port|md|id|c#|s#|ff|ci|sf|sh
  _hap._tcp.local.|HASS Bridge EXAMPLE1._hap._tcp.local.|21064|HASS Bridge|AA:BB:CC:DD:EE:FF|50|1|0|2|0|EXAMPLE_TXT_1
  _hap._tcp.local.|HASS Bridge EXAMPLE2._hap._tcp.local.|21065|HASS Bridge EXAMPLE|AA:BB:CC:DD:EE:FF|14|1|0|2|0|EXAMPLE_TXT_2
  ```
- App 保存后调用 `haosctl mdns reload`。
- C 端需从硬编码改为读该文件（见 `TERMUX_CONTRACT.md`）。

---

## 9. 权限（AndroidManifest）

```xml
<uses-permission android:name="android.permission.INTERNET"/>
<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE"/>
<uses-permission android:name="android.permission.ACCESS_WIFI_STATE"/>
<uses-permission android:name="android.permission.CHANGE_WIFI_MULTICAST_STATE"/>
<uses-permission android:name="android.permission.WAKE_LOCK"/>
<uses-permission android:name="android.permission.FOREGROUND_SERVICE"/>
<uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED"/>
<uses-permission android:name="android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"/>
<!-- 仅 targetSdk 33+ 需要 -->
<uses-permission android:name="android.permission.POST_NOTIFICATIONS"/>
```
- 目标 Android 9：`minSdk 28`；建议 `targetSdk 28`（避免新后台/FGS 限制；本项目侧载，不上架）。
- 不申请存储权限；镜像/日志通过 root 路径或 SAF。

---

## 10. 技术栈与工程

- Kotlin（推荐）或 Java；Android Studio + Gradle。
- UI：XML + Material Components（比 Compose 轻，简单需求足够）。
- JSON：`org.json` 或 `kotlinx.serialization`。
- 进程：`ProcessBuilder`，读取 stdout/stderr；`su -c`。
- 服务：`Service` + `NotificationCompat`；`AlarmManager`/`WorkManager` 可选做看护。
- 构建：`minSdk 28`、`targetSdk 28`、`compileSdk 34`；ABI 无关（无原生库）。
- 签名：自签名；`adb install` 侧载。
- 无 NDK、无 QEMU 打包、无 GPL 负担（仅调用 Termux）。

---

## 11. 错误处理与边界

- Termux 未安装/路径不存在 → 引导安装/检查。
- root 拒绝 → 明确提示；不允许半功能启动。
- 镜像不存在/权限错误 → 显示 `haosctl doctor` 输出。
- 端口被占用 → 启动前检查；提示改用其他宿主端口。
- QEMU 已在运行 → start 幂等，返回当前 pid。
- monitor 连不上 → 提示 QEMU 未运行/端口被改。
- mDNS 启动失败（5353 被占） → 显示错误；可停 Android mdnsd？不要；提示重启。
- 磁盘 <1.5 GB → Dashboard 红色警告；禁止 start。
- 内存不足 → 提示开 swap/降内存；不自动改用户配置。
- 日志读取失败 → 显示路径与权限。
- 服务被杀 → START_STICKY + BootReceiver + 状态自愈；通知说明。

---

## 12. 测试计划（真机）

> 电源路径（第 1–3 项）已由用户于 2026-12-12 亲手验证通过，不再作为待办；其余项按需回归。

1. ~~冷启动：App → start → QEMU/HA UI 200（约 10–20 分钟 TCG）。~~（已由用户验证）
2. ~~stop → 进程消失、端口关闭；start 再起。~~（已由用户验证）
3. ~~重启（force reset）→ HA 恢复、A_TRY 归 0、UI 200。~~（已由用户验证）
4. 手机重启 → BootReceiver → QEMU + hk_mdns 自动起；swap 已启用。
5. 锁屏 30 分钟 → 服务存活、HA 可访问。
6. 内存压力（跑大应用）→ QEMU/hk_mdns 不被杀（adj -1000 + swap）。
7. 改设置（内存/端口/mDNS）→ 保存、重启、生效。
8. mDNS：PC 查询能看到两个桥；Apple Home 正常。
9. App 被杀（最近任务划掉）→ QEMU 继续；重开 App 能接管。
10. 错误注入：Termux 卸载、root 拒绝、镜像改名、端口占用。
11. 界面：主题切换、字号 80%–140%、字体开关均无闪黑（连拍逐帧确认无纯黑帧）。

---

## 13. 里程碑

- **M1（Termux 侧）**：`haosctl` + `app.config.json` + `hk_mdns` 读 TSV；shell 全命令跑通。
- **M2（App 骨架）**：前台服务、Dashboard、start/stop/status/logs。
- **M3（保活/自启）**：BootReceiver、电池白名单、Wake/Wifi/Multicast locks、swap/oom。
- **M4（设置/服务）**：Settings、Ports、mDNS Services、reload。
- **M5（高级/打磨）**：monitor、doctor、导出日志、崩溃恢复、NsdManager 实验（可选）。

---

## 14. 风险

| 风险 | 影响 | 对策 |
|---|---|---|
| Termux 被杀 | QEMU 连带死 | QEMU 用 tmux/setsid 脱离；App 只控制；swap+adj |
| Magisk 授权被拒 | 无法启动 | 明确提示；提供 RUN_COMMAND 备选 |
| 端口冲突 | start 失败 | 启动前 `ss` 检查；配置可改 |
| mDNS 5353 被占 | 发现失败 | 检测；提示停止占用进程（Android mdnsd 不动） |
| monitor 不可达 | 无法复位/动态端口 | 检查 4444；启动脚本固定 |
| HA 版本切端口 | UI 访问错 | 同时转发 8123→8123、8124→80 |
| 磁盘写满 | guest 损坏 | Dashboard 警告；<1.5GB 禁止 start |
| guest 关机卡住 | stop 卡死 | `system_reset`/`quit` 兜底 |
| App 后台限制 | 服务被停 | 前台服务 + 电池白名单 + START_STICKY |

---

## 15. 交付物

- Android 源码（Kotlin）、APK。
- Termux 侧 `haosctl`、`app.config.json`、`hk_mdns.services.txt`、更新后的 `hk_mdns.c`。
- README：安装、root/电池白名单、首次配置、已知限制。
- 测试记录（第 12 节清单）。
