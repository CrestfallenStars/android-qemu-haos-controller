# 前端架构与维护手册（Frontend Maintenance Guide）

> **适用版本**：Android App `v1.0.0`（`versionCode 16`，`minSdk 28` / `targetSdk 34`）/ Commit `9e85b06+`（分支 `feat/v1.0.0-fixes-and-m3-ui`）  
> **适用范围**：Material 3 界面体系、内置 `Noto Sans SC` 四档字重引擎、单窗口原地主题/字体过渡系统、Logs 页面防跳顶与动效状态机、Dashboard 指标与进度条规范、4 步可视化一键安装向导 UI、能力集动态适配及前端自动化测试。  
> **后端边界**：本文不涵盖 Termux 侧 `haosctl`、`haos_bridge.py`、`haosctl_install.py`、`hk_mdns.c` 与双模式传输层内部实现（详见 [BACKEND_MAINTENANCE.md](./BACKEND_MAINTENANCE.md) 与 [TERMUX_CONTRACT.md](./TERMUX_CONTRACT.md)）。

---

## 1. 架构总览与文件地图

### 1.1 前端分层与运行时协作链路

```mermaid
flowchart TD
    APP["HaosApp.onCreate()<br/>RootShell.init + setDefaultNightMode"] --> BASE["BaseActivity<br/>(configChanges=uiMode, 零重建基类)"]

    BASE --> TYPO["TypographyApplier<br/>Noto Sans SC / 系统字体 400-700 + 80%-140% 原地缩放"]
    BASE --> THEME["ThemeApplier + ThemePalette<br/>200ms Argb 原地色板过渡 + themedColor/Drawable + Dialog 同步"]
    BASE --> FLC["FragmentLifecycleCallbacks<br/>懒加载 Fragment 首帧自动同步字体与主题"]

    BASE --> MAIN["MainActivity (Shell + FullscreenHost)"]
    BASE --> APPEAR["AppearanceActivity (主题/字体/缩放实时面板)"]
    BASE --> PORTS["PortsActivity (端口转发编辑)"]
    BASE --> ADV["AdvancedActivity (自检/网络诊断/磁盘/HMP/mDNS/幽灵进程)"]
    BASE --> WIZ["SetupWizardActivity (4 步可视化安装与修复向导)"]

    MAIN --> DASH["DashboardFragment (概览 + 进度条)"]
    MAIN --> SVC["ServicesFragment (mDNS 服务发现)"]
    MAIN --> LOGS["LogsFragment + LogViewBuffer + LogHighlight"]
    MAIN --> SET["SettingsFragment (运行配置 + 能力适配 + 入口)"]

    MAIN --> STORE["StatusStore (10s 状态轮询单一事实源)"]
    SET --> CAP["CapabilityStore (capabilities --json 缓存与降级)"]
    WIZ --> CAP
    WIZ --> BG["HaosService (前台通知保活 + 安装进度横幅)"]
    WIZ --> CTL["HaosCtl + TermuxBootstrap (契约 v3.1)"]
```

### 1.2 前端文件职责矩阵

| 层级 | 文件路径 | 核心职责 |
|---|---|---|
| **偏好与基类** | `app/app/src/main/java/com/haos/ctl/UiPrefs.kt` | 持久化 UI 偏好：深浅色模式、`follow_system_font`（默认 `false`）、`follow_system_font_scale`、`font_scale`、`font_generation`、`show_memory_indicator`、`setup_wizard_skipped` |
| **基类窗口** | `app/app/src/main/java/com/haos/ctl/BaseActivity.kt` | 单窗口零重建调度器：初始化字体主题、管理 `ThemePalette` 200ms 过渡动画、同步懒加载 Fragment、提供 `themeColor()` / `themeDrawable()` / `alertDialogBuilder()` |
| **字体引擎** | `app/app/src/main/java/com/haos/ctl/TypographyApplier.kt` | 缓存 `Noto Sans SC` 四档 `Typeface` 与系统字体四档 `Typeface`；首次遍历记录每个 `TextView` 的 `baseSp`/`weight`/`monospace`，支持原地即时切换字体与缩放 |
| **主题引擎** | `app/app/src/main/java/com/haos/ctl/ThemeApplier.kt` | 从 `colors.xml` / `values-night/colors.xml` 构建双色板 `ThemePalette`；自动识别卡片/瓷砖/胶囊/底栏/返回按钮/开关/进度条语义角色并逐帧插值更新；定义 `ThemeAware` 回调接口 |
| **能力缓存** | `app/app/src/main/java/com/haos/ctl/CapabilityStore.kt` | 异步缓存 `haosctl capabilities --json`（不可达时按 `TransportMode` 安全回退），驱动非 Root 降级 UI |
| **主壳与全屏** | `app/app/src/main/java/com/haos/ctl/MainActivity.kt` | 紧凑顶栏、64dp M3 胶囊底栏（选中 500 / 未选中 400）、220ms 同步高度+透明度 `setChromeVisible()`、冷启动体检与后台安装自动接管 |
| **概览页** | `app/app/src/main/java/com/haos/ctl/DashboardFragment.kt` | 状态主卡、KPI 网格、内存健康三档提示、`可用 XXX MB / 总 YYYY MB`、无红点/无断口内存与 Swap 进度条 |
| **日志状态机** | `app/app/src/main/java/com/haos/ctl/LogViewBuffer.kt` | 纯 Kotlin 缓冲状态机（JVM 可测）：0 增量 `Noop` 短路、`Append` 增量追加、`Replace` 头截断字符计数、本地「清空」保留字节偏移 |
| **日志页** | `app/app/src/main/java/com/haos/ctl/LogsFragment.kt` | 非跟随防跳顶（5 重防线）、220ms `ValueAnimator` 折叠设置与全屏动画、右下角统一风格 `btnJumpLatest` 图标按钮、单行 4 按钮（`刷新/重载/清空/分享`）、后台高亮与 `FileProvider` 安全分享 |
| **服务与设置** | `ServicesFragment.kt`、`SettingsFragment.kt`、`PortsActivity.kt`、`AdvancedActivity.kt` | mDNS 广播展示、运行配置编辑（非 Root 自动禁用 Swap 行）、常驻「环境安装与修复」入口、端口转发与诊断工具（统一移除 `Typeface.BOLD` 并接入 `alertDialogBuilder()`） |
| **外观设置页** | `app/app/src/main/java/com/haos/ctl/AppearanceActivity.kt` | 主题单选、跟随系统字体开关、跟随系统缩放开关、80%–140% 实时拖动缩放滑条、12 语种完整预览、首页内存指示开关 |
| **安装向导** | `SetupWizardActivity.kt`、`SetupWizardLogic.kt`、`res/layout/activity_setup_wizard.xml` | 4 步一键部署与修复向导（S0 体检 → 镜像与推荐参数 → S1–S6 进度/速率/高亮终端/通知保活/断点重试 → `boot.stage` 首次启动守望） |
| **前台服务** | `app/app/src/main/java/com/haos/ctl/HaosService.kt` | 常驻状态通知与唤醒锁，并扩展 `updateInstallProgress()` 供 Step 3 切后台保活展示部署进度与点击回跳向导 |
| **字体与主题资源** | `res/font/noto_sans_sc.ttf`、`res/font/app_font{,_500,_600,_700}.xml`、`assets/fonts/OFL.txt`、`res/values/{attrs,ids,colors,themes}.xml`、`res/values-night/colors.xml` | 内置可变字体与四档 `wght` 轴声明、OFL 许可、自定义主题字体属性、View Tag ID、浅/深色板（含 `progress_track`）与 M3 样式 |
| **自动化测试** | `app/app/src/test/java/com/haos/ctl/CoreLogicTest.kt` | 8 项 JVM 单元测试（覆盖契约解析、字重归档与色板插值、`LogViewBuffer` 状态机、`SetupWizardLogic` 启动路由/进度/里程碑/路径解析） |

---

## 2. 字体与四档字重分层系统

### 2.1 内置可变字体与四档定义

App 默认启用内置 `Noto Sans SC` 可变字体（`res/font/noto_sans_sc.ttf`，附 `assets/fonts/OFL.txt` 许可声明），防止设备自定义系统字体（例如手写体）破坏排版。因为该 TTF 的 `fvar` 默认 `wght=100`（极细），必须通过 4 个独立 `<font-family>` XML 显式钉死 `fontVariationSettings`：

- `res/font/app_font.xml` → `fontWeight="400"`, `'wght' 400`
- `res/font/app_font_500.xml` → `fontWeight="500"`, `'wght' 500`
- `res/font/app_font_600.xml` → `fontWeight="600"`, `'wght' 600`
- `res/font/app_font_700.xml` → `fontWeight="700"`, `'wght' 700`

### 2.2 四档字重对照表（严禁合成粗体）

全项目严禁使用 `sans-serif-medium`、`android:textStyle="bold"` 或 `Typeface.BOLD`（叠加合成粗体会与可变字体 `wght` 轴冲突导致粗细失控）。全部非等宽文本严格遵循以下分层：

| 层级 | 目标字重 | 对应样式与界面元素 |
|---|---|---|
| **标题层** | **700** | `AppTitle`、`PageTitle`、`StatusTitle` |
| **小标题 / 强调层** | **600** | `CardTitle`、`SectionHeader`、`GroupCaption`、`PillText`、`CardValueStrong`、服务卡片标题、端口名称、诊断项标题 |
| **交互 / 数值层** | **500** | `CardValue`、`SettingRowLabel`、全部按钮（`Primary/Danger/Soft/TonalAccent/LinkButton`）、底栏**选中**标签 |
| **标签 / 正文层** | **400** | `CardLabel`、`SettingRowValue`、正文与说明文字、底栏**未选中**标签 |
| **终端 / 代码区** | **Monospace 400** | `tvLog`、`tvInstallLog`、诊断原始数据、HMP/mDNS 编辑框、端口协议徽标（统一 `TypographyApplier.markMonospace()` 保护） |

### 2.3 双模式无串字机制与 `sans-serif` 红线

为避免「跟随系统字体」模式下被写死的 `@font/app_font_*` 覆盖，[themes.xml](./app/app/src/main/res/values/themes.xml) 使用 [attrs.xml](./app/app/src/main/res/values/attrs.xml) 定义的 4 个主题属性 `?attr/appFont400/500/600/700`：

- **`AppTheme.CustomFont`**（默认，`UiPrefs.followSystemFont == false`）：绑定至 `@font/app_font{,_500,_600,_700}`；
- **`AppTheme`**（跟随系统字体，`UiPrefs.followSystemFont == true`）：绑定至 **`sans-serif`** 并配合样式上的 `android:textFontWeight="400|500|600|700"`。

> [!CAUTION]
> **维护红线**：`AppTheme` 中的 `appFont400..700` **必须**保持为 `sans-serif`，**绝不可改为 `@null`**！  
> 原因：Android 12 的 `TextView` 在 `android:fontFamily="@null"` 时会忽略 `android:textFontWeight`，导致冷启动处于系统字体模式时 `tv.typeface` 为 `null`、`TypographyApplier` 误采为 `400` 而丢失全部 700/600/500 层级（已在真机踩坑并修复）。

### 2.4 原地缩放与动态创建文本的标准写法

- `TypographyApplier` 在首次访问 `TextView` 时将 `baseSp`、`weight`、`isMonospace` 写入 View Tag（定义于 [ids.xml](./app/app/src/main/res/values/ids.xml)）：
  - API 34+ 通过 `TypedValue.deriveDimension(COMPLEX_UNIT_SP, px, dm)` 反推基准 `sp`；API 28–33 通过 `px / dm.scaledDensity` 反推；
  - 拖动 [AppearanceActivity](./app/app/src/main/java/com/haos/ctl/AppearanceActivity.kt) 缩放滑条（80%–140%）或切换「跟随系统字体」时，直接在 View 树原地更新 `Typeface` 与 `textSize`，**零 `recreate()`**；后台 `MainActivity` 在 `onResume()` 检测 `UiPrefs.fontGeneration` 变化后自动同步。
- 在 Kotlin 代码中动态新建 `TextView` 时，**禁止**写 `setTypeface(typeface, Typeface.BOLD)`，统一调用：
  ```kotlin
  TypographyApplier.styleText(tv, weight = 600, baseSp = 14f)
  // 或等宽文本：
  TypographyApplier.styleText(tv, weight = 400, baseSp = 12f, monospace = true)
  ```

---

## 3. 单窗口原地深浅色过渡架构（无截图幕布）

> [!CAUTION]
> **架构红线**：项目已彻底删除 `CurtainActivity` 及其 `decorView.draw(Bitmap)` 截图方案。后续迭代**严禁**重新引入透明幕布 Activity 或窗口位图截图。

### 3.1 核心原理

1. **Manifest 防重建**：[AndroidManifest.xml](./app/app/src/main/AndroidManifest.xml) 中全部 Activity（`MainActivity`、`PortsActivity`、`AdvancedActivity`、`AppearanceActivity`、`SetupWizardActivity`）均声明 `android:configChanges="uiMode"`，使 `AppCompatDelegate.setDefaultNightMode()` 仅触发 `onConfigurationChanged()` 而不销毁重建窗口。
2. **单一事实源双色板（`ThemePalette`）**：`ThemePalette.forMode(ctx, dark)` 通过 `createConfigurationContext` 直接从 `values/colors.xml` 与 `values-night/colors.xml` 读取全部 28 个颜色槽位，避免任何硬编码十六进制漂移。
3. **200ms 逐帧原地插值**：`BaseActivity.switchThemeModeInPlace()` 与 `onConfigurationChanged()` 使用 `ValueAnimator.ofFloat(0f, 1f)`（`200ms`, `FastOutSlowInInterpolator`）和无装箱 `ThemePalette.lerpColor()` 同步插值：
   - 窗口背景、状态栏/导航栏底色及亮暗图标（`WindowInsetsControllerCompat`）；
   - 页面背景、顶栏、分割线、引导竖线、`bg_card`、`bg_metric_tile`、`bg_code_box`、`bg_bottom_nav`、`bg_back_button`、`bg_nav_indicator`、`bg_pill_*`；
   - `MaterialButton`（5 类样式）、`MaterialSwitch`、`RadioButton`、`SeekBar`、`LinearProgressIndicator`、`EditText`、`ImageView`、`TextView`。
   - 终端黑底（`bg_log_panel` `#0B1120`、`bg_fullscreen_btn` `#CC1E293B`、`log_text` `#E2E8F0`）故意不归入浅/深变化角色，始终保持暗色终端对比度。
4. **首帧即统一配色**：`BaseActivity.onPostCreate()` 调用 `ThemeApplier.applyToTree(content, pal, refPalette = pal)`，确保初始冷启动时 `MaterialSwitch` 与 `SeekBar` 即采用 Slate/Ocean Blue 色板，不出现 M3 默认淡紫或绿点。

### 3.2 动态视图与弹窗的主题一致性保障

- **防冻结配置上下文**：当开启自定义字号缩放时，`BaseActivity.attachBaseContext()` 会包装 `ConfigurationContext`。为防止动态加载资源读到旧 `uiMode`，`BaseActivity` 维护与 `appliedDarkMode` 同步的 `themedResContext`，所有动态着色与换背景统一使用 `themeColor(resId)` 与 `themeDrawable(resId)`（Fragment 同名扩展函数）。
- **懒加载 Fragment 同步**：`BaseActivity` 注册了 `FragmentLifecycleCallbacks.onFragmentViewCreated()`，即使某个 Tab 是在切完深色模式或改完缩放后才首次点击创建，首帧也会自动同步最新字体、缩放与色板。
- **动态状态色回调**：`DashboardFragment`、`ServicesFragment` 实现 `ThemeAware`，`MainActivity` / `PortsActivity` / `SetupWizardActivity` 覆写 `onThemeUpdated(palette)`，在主题动画结束后刷新动态状态徽标；同时 `ThemeApplier.isFgStale()` 与背景实例哈希校验保证运行期被改色的控件也能被正确重分类。
- **弹窗同步**：全项目所有 `AlertDialog` 均统一使用 `alertDialogBuilder()`（基于 `themedDialogContext()`），保证深浅色、字体族与字号缩放始终与当前窗口一致。

---

## 4. 概览页与服务页视觉规范

1. **进度条标准配置**（[fragment_dashboard.xml](./app/app/src/main/res/layout/fragment_dashboard.xml)、[activity_setup_wizard.xml](./app/app/src/main/res/layout/activity_setup_wizard.xml)）：
   Material Components `1.12.0` 的 `LinearProgressIndicator` 默认带有 `4dp` 右端圆点（`trackStopIndicatorSize`）和 `4dp` 断口（`indicatorTrackGapSize`），且未配 `trackColor` 时回退到 M3 淡紫色。全项目所有水平进度条必须显式声明：
   ```xml
   app:indicatorTrackGapSize="0dp"
   app:trackColor="@color/progress_track"
   app:trackCornerRadius="4dp"
   app:trackStopIndicatorSize="0dp"
   app:trackThickness="6dp"
   ```
   其中 `progress_track` 在浅色为 `#E2E8F0`、深色为 `#1E293B`；同时 [themes.xml](./app/app/src/main/res/values/themes.xml) 显式覆写了 `colorSecondaryContainer` 与 `colorSurfaceContainerHighest` 为 `@color/surface_subtle`，彻底杜绝 M3 默认淡紫。
2. **首页内存格式**：[DashboardFragment.kt](./app/app/src/main/java/com/haos/ctl/DashboardFragment.kt) 固定显示 `可用 ${st.memAvailMb} MB / 总 ${st.memTotalMb} MB`，与 `0.5.2` 调校一致。

---

## 5. Logs 页面机制与不变量

### 5.1 缓冲状态机与防跳顶五重防线

[LogViewBuffer.kt](./app/app/src/main/java/com/haos/ctl/LogViewBuffer.kt) 将纯文本状态与 Android View 解耦，结合 [LogsFragment.kt](./app/app/src/main/java/com/haos/ctl/LogsFragment.kt) 构成 5 重防跳顶防线：

1. **零增量短路**：非 `reset` 且 `requestedOffset >= 0` 且 `delta.text.isEmpty()` 时返回 `Update.Noop`，完全不触碰 `tvLog.text`，仅更新信息栏时间戳。
2. **增量 `Editable.append`**：未触发 120,000 字符头截断且非空态切换时返回 `Update.Append`，后台仅高亮新增片段后直接 `tvLog.append()`，不重置选区与顶部排版。
3. **头截断像素补偿**：超出 `MAX_CHARS = 120_000` 触发头部裁剪时，`Update.Replace` 报告精确裁剪字符数 `removedHeadChars` 与前缀长度 `prevPrefixLen`，UI 在替换文本前通过 `tvLog.layout.getLineTop(endLine)` 计算被裁像素并补偿 `targetY`。
4. **阻断 `bringPointIntoView(0)` + `OnPreDrawListener` 同步复位**：`tvLog` 开启了 `textIsSelectable="true"`，替换文本期间临时设置 `svLog.descendantFocusability = FOCUS_BLOCK_DESCENDANTS` 并清除焦点，在 `ViewTreeObserver.OnPreDrawListener`（布局完成、首帧绘制前）同步执行 `svLog.scrollTo(0, destY)`，并修正 `maxScroll()` 计入 `svLog.paddingTop + paddingBottom`。
5. **不抢占用户手势**：`svLog` 通过 `OnTouchListener` 跟踪 `userTouchingScroll`，回调返回时若用户手指正在拖动，绝不强行覆写滚动位置。

### 5.2 动效、按钮与本地清空红线

- **日志设置折叠动画**：彻底移除 `TransitionManager.beginDelayedTransition(llLogControls)`，改用 `ValueAnimator`（`220ms`, `FastOutSlowInInterpolator`）同步驱动 `llSettingRows` 高度（`0 ↔ measuredHeight`）、`alpha` 与箭头旋转（`0° ↔ 90°`），支持连点中途反向折返，且父容器 `clipChildren="true"`，全程零按钮裁切、零白块空洞。
- **全屏同步动画**：`LogsFragment.toggleFullscreen()` 与 `MainActivity.setChromeVisible()` 共用 `220ms` + `FastOutSlowInInterpolator`，顶栏、控制卡与底栏同步做高度+透明度收敛/展开，消除旧版 `alpha` 淡完瞬间 `GONE` 导致的二次跳动。
- **图标按钮统一**：`btnJumpLatest` 改为右下角 `40dp × 40dp` `ImageButton`，完全复用 `bg_fullscreen_btn` 背景与 2dp 白色描边图标 [ic_scroll_bottom.xml](./app/app/src/main/res/drawable/ic_scroll_bottom.xml)，与右上角 `btnFullscreen` 沿右纵轴对齐，150ms 淡入淡出。
- **本地「清空」红线**：
  - 4 按钮单行紧凑布局（`刷新 / 重载 / 清空 / 分享`），已实测在 140% 缩放下不折行、不截断；
  - 点击「清空」**仅**清空 App 内存缓冲、递增 `generation`/`highlightGen` 取消在途请求、**严格保持 `offset` 不变**，绝不修改宿主机 `serial.log` / `hk_mdns.log`；
  - 展示空态说明与 `已清空本地视图 · 0 字符 · HH:mm:ss`；空缓冲点「分享」拒绝生成空文件并提示「当前没有可分享的日志」。

---

## 6. 一键可视化安装向导与能力集适配

### 6.1 入口与冷启动自动接管策略

[SetupWizardLogic.decideStartupAction()](./app/app/src/main/java/com/haos/ctl/SetupWizardLogic.kt) 在 `MainActivity` 冷启动时按严格优先级决策：

1. `installStatus.state == "running"` → **`RESUME_RUNNING`**（无视跳过标记，立即自动拉起 `SetupWizardActivity` Step 3 接管进度，满足中途强杀 App 重开续接）；
2. `UiPrefs.setupWizardSkipped == true` → **`NONE`**；
3. `TransportMode.UNAVAILABLE` 或 `preflight == null` 或 `!preflight.ready` 或 `!preflight.existingInstall` → **`LAUNCH_WIZARD`**（顶部保留「跳过」按钮）；
4. 已有就绪环境（`preflight.ready && preflight.existingInstall`）→ **`NONE`**（直接停留首页概览，不打扰老用户）。

同时在「设置 → 应用与工具」提供常驻「环境安装与修复」入口（`EXTRA_FROM_SETTINGS = true`）。

### 6.2 四步向导与契约 v3.1 映射

| 步骤 | UI 模块 | 对接后端接口 | 关键交互与保护 |
|---|---|---|---|
| **Step 1 · 环境体检** | 设备/模式/能力摘要 + Termux 缺失下载卡 + 非 Root 单行初始化命令卡 + 体检项列表 + 已有镜像策略卡 | `RootShell.activeMode()`、`HaosCtl.bootstrapTermux()`、`HaosCtl.installPreflight()`、`HaosCtl.capabilities()` | 非 Root 体检通过后自动隐藏前置命令卡减少首屏干扰；检测到已有 `haos.img` 时强制展示 `takeover`（默认）/ `scripts_only` / `backup_reinstall` 三选一，防止静默覆盖 |
| **Step 2 · 镜像与参数** | 在线自动/加速镜像/手动直链 或 本地文件（SAF 映射 `/sdcard/...`）+ 可折叠高级参数 | 透传 `--mirror` / `--image-url` / `--image-file` / `--mem-mb` / `--swap-mb` / `--existing-policy` | 按 `preflight.recommended` 自动预填内存与 Swap；非 Root 模式自动禁用 Swap 选择行并置 `0`；`takeover`/`scripts_only` 自动隐藏下载配置卡 |
| **Step 3 · 部署进度看板** | 总进度条 + 下载字节与实时速率 + S1–S6 阶段卡 + 可折叠高亮终端输出 + 前台通知保活 | `HaosCtl.bootstrapTermux()` → `HaosCtl.installStart(..., noBoot = true)` → 1.5s 轮询 `installStatus()` + `installLogs()`；失败可 `--resume`；取消走 `installCancel()` | 通过 `HaosService.updateInstallProgress()` 持续更新前台常驻通知，点击通知直接回跳向导 Step 3；异常参数均 `try/catch` 兜底不闪退 |
| **Step 4 · 首次启动守望** | TCG 耗时预期说明卡 + 6 阶段 `boot.stage` 里程碑 + 实时 PID/轮次/HTTP 状态 | `HaosCtl.start()` + `StatusStore`（5s 刷新）监听 `Status.bootStage` & `uiHttp` | 明确告知首次启动 10–20 分钟（含 1 次扩容重启）与 Supervisor 拉镜像 30–90 分钟；`rescue` 提供重置重启按钮；`HTTP 200` / `ready` 高亮「打开 Home Assistant」与「进入主界面」 |

### 6.3 能力集动态降级矩阵（`CapabilityStore`）

| 能力位 | 非 Root (`false`) UI 行为 | 生效页面 |
|---|---|---|
| `swap` | 置灰 `rowSwap`（`alpha=0.5f`, 不可点击），文案标为「非 Root 已禁用」，保存/恢复默认强制写 `0` | `SettingsFragment`、`SetupWizardActivity` Step 2 |
| `phantom_disable` | 禁用 `btnPhantomDisable`（「一键解除需 Root 权限」），按 Android 14+（开发者选项）/ Android 12–13（电脑 ADB）展示对应引导 | `AdvancedActivity`、`SetupWizardActivity` Step 1 |
| `oom_protect` | 在 Step 1 能力摘要中明确标注为「非 Root 自动降级」，`HaosService` 自动跳过 `protectOn()` | `SetupWizardActivity` Step 1、`HaosService` |

---

## 7. 构建、签名与回归验收流程

### 7.1 静态卫生检查、单测与构建

```bash
cd <repo-root>

# 1. 静态卫生检查（必须返回 0 命中）
! grep -rnE "CurtainActivity|CurtainTheme|captureWindowSnapshot|decorView\.draw|sans-serif-medium|textStyle=\"bold\"|textStyle>bold|Typeface\.BOLD|TransitionManager\.beginDelayedTransition\(llLogControls" app/app/src/

# 2. Android JVM 单元测试（8/8）+ Debug & Release 构建（含 R8 + lintVitalRelease + syncTermuxAssets）
#    需配置 JDK 17 (JAVA_HOME) 与 Android SDK (ANDROID_HOME)
./app/gradlew -p app testDebugUnitTest assembleDebug assembleRelease

# 3. 校验字体、OFL 许可与 7 项 Termux 资产均打入 Release APK（防资源裁剪误删）
unzip -l app/app/build/outputs/apk/release/app-release-unsigned.apk | grep -E '(assets/|ttf|OFL)'
```

### 7.2 环境变量自动签名 Release APK

`app/app/build.gradle.kts` 已支持通过环境变量配置 Release 签名（**严禁**将 `.jks` 或密码提交进 Git；`.gitignore` 已屏蔽 `*.jks` 与 `dist/`）：

```bash
cd <repo-root>

# 加载本机私有签名配置（包含 RELEASE_KEYSTORE_PATH / PASSWORD / ALIAS）
set -a && source /path/to/release-signing.env && set +a

./app/gradlew -p app assembleRelease

# 拷贝到 dist/ 并用 apksigner 校验 V2/V3 签名与证书指纹
mkdir -p dist
cp app/app/build/outputs/apk/release/app-release.apk dist/haos-controller-v1.0.0-signed.apk
"${ANDROID_HOME}/build-tools/34.0.0/apksigner" \
  verify --verbose --print-certs dist/haos-controller-v1.0.0-signed.apk
```

### 7.3 真机装包与录屏逐帧审计技巧

- **Samsung 机型装包**：避免流式 `adb install` 挂起，统一使用 `push + pm install`（Play Protect 扫描约 35–55s）：
  ```bash
  ADB="${ANDROID_HOME}/platform-tools/adb"
  $ADB push app/app/build/outputs/apk/debug/app-debug.apk /data/local/tmp/haos-debug.apk
  $ADB shell pm install -r /data/local/tmp/haos-debug.apk
  $ADB shell pm grant com.haos.ctl.debug com.termux.permission.RUN_COMMAND
  ```
- **零黑帧与动效抽帧审计**：可用 `adb shell screenrecord` 录制切换过程，再用 `gst-launch-1.0 filesrc ... ! decodebin ! videoconvert ! pngenc ! multifilesink` 解帧并用 Pillow 校验亮度分布或拼接触点图（Contact Sheet）逐帧核查。

---

## 8. 真机踩坑录（Runbook）

以下均为本轮在 Samsung Galaxy S10 5G（`SM-G977N`，未 Root Android 12）真机回归测试中真实命中并已修复的前端缺陷，维护时切勿回退：

| # | 现象 / 缺陷 | 根因 | 已落地的修复 |
|---|---|---|---|
| **1** | 在「跟随系统字体」开启状态下冷启动页面，再切回内置字体时标题/小标题全部退化为 400 字重 | `AppTheme` 中 `appFont400..700` 设为 `@null`，导致 Android 12 `TextView` 忽略 `android:textFontWeight`，`tv.typeface` 为 `null` 被 `TypographyApplier` 误采为 `400` | 将 `AppTheme` 的 `appFont400..700` 设为 `sans-serif`，使 `textFontWeight` 恒定生效并正确保留 400/500/600/700 权重 |
| **2** | 原地切换深浅色主题时，二级页左上角返回按钮 `btnBack` 的圆形底色停留在旧主题颜色 | Android 中 `RippleDrawable` 继承自 `LayerDrawable`，`ThemeApplier.detectBgRole()` 先匹配了 `is LayerDrawable` 导致 `is RippleDrawable` 分支永不可达 | 将 `is RippleDrawable` 判断移至 `is LayerDrawable` 之前，并对子层 `GradientDrawable` 执行 `mutate()` + `setColor()` + `invalidateSelf()` |
| **3** | 浅色模式首次打开界面设置页时，未开启的 `MaterialSwitch` 轨道偏淡紫、`SeekBar` 滑块偏绿 | 初屏未触发主题切换时 `ThemeApplier` 未应用，`MaterialSwitch` 沿用 M3 默认 `colorSurfaceContainerHighest` 淡紫色 | 在 `themes.xml` 覆写 `colorSurfaceContainerHighest` 为 `@color/surface_subtle`，并在 `BaseActivity.onPostCreate()` 主动调用 `ThemeApplier.applyToTree()` |
| **4** | 自定义字号缩放 + 原地切换深浅色后，动态调用 `getColor()`/`setBackgroundResource()` 的状态胶囊颜色错乱 | `attachBaseContext()` 包装 `ConfigurationContext` 冻结了部分资源配置上下文的 `uiMode` | `BaseActivity` 维护随 `appliedDarkMode` 同步重建的 `themedResContext`，所有动态色值与背景均走 `themeColor()` / `themeDrawable()` |
| **5** | 日志页滚动到底部差 24dp、`atBottom()` 边缘抖动 | `svLog` 有 `padding="12dp"` + `clipToPadding="false"`，旧公式 `tvLog.height - svLog.height` 漏算了上下 padding | `maxScroll()` 与 `atBottom()` 统一按 `tvLog.height + svLog.paddingTop + svLog.paddingBottom` 计算 |
| **6** | 已完成非 Root 配置的设备打开安装向导 Step 1，首屏仍被非 Root 命令行引导卡占去 1/3 高度 | `cardNonRootSetup` 仅按权限显示，未结合体检成功状态折叠 | `preflight` 成功后自动隐藏 `cardNonRootSetup`，使「环境体检结果」直达首屏 |

---

## 9. 二次开发变更清单（Checklists）

### 9.1 新增一个 Activity 或 Fragment

1. **Activity**：必须继承 `BaseActivity`，并在 [AndroidManifest.xml](./app/app/src/main/AndroidManifest.xml) 声明 `android:configChanges="uiMode"` 与 `android:exported="false"`（非启动页）。
2. **动态主题回调**：若页面存在运行期动态变色的状态胶囊/进度条，Activity 覆写 `onThemeUpdated(palette)`，Fragment 实现 `ThemeAware`；动态取色/取背景一律用 `themeColor()` / `themeDrawable()`。
3. **弹窗**：全部 `AlertDialog` 一律使用 `alertDialogBuilder()`，禁用直接 `AlertDialog.Builder(this)`。

### 9.2 新增文本样式、动态视图或进度条

1. **XML 文本样式**：使用 `?attr/appFont{400,500,600,700}` + `android:textFontWeight`；严禁写 `sans-serif-medium` 或 `android:textStyle="bold"`。
2. **动态 `TextView`**：通过 `TypographyApplier.styleText(tv, weight, baseSp, monospace)` 声明字重与基准字号，确保 80%–140% 缩放与切换系统字体时自动联动。
3. **进度条**：`LinearProgressIndicator` 必须配齐 `trackStopIndicatorSize="0dp"`、`indicatorTrackGapSize="0dp"`、`trackColor="@color/progress_track"`。
4. **日志/终端区**：显式调用 `TypographyApplier.markMonospace(tv)` 保护等宽字体不被全局字体切换覆盖。

### 9.3 新增浅/深双色槽位或卡片 Drawable

1. 同时在 [res/values/colors.xml](./app/app/src/main/res/values/colors.xml) 与 [res/values-night/colors.xml](./app/app/src/main/res/values-night/colors.xml) 定义同名颜色。
2. 如需支持原地 200ms 过渡动画，在 [ThemeApplier.kt](./app/app/src/main/java/com/haos/ctl/ThemeApplier.kt) 的 `ThemePalette`、`BgRole`/`FgRole`、`detect*Role()` 与 `applyView()` 中补齐对应映射（注意 `RippleDrawable` 始终排在 `LayerDrawable` 之前）。
3. 切深浅色后在真机检查该控件在「初始浅色 → 切深色 → 切浅色」与「初始深色 → 切浅色」两条路径下的视觉一致性。
