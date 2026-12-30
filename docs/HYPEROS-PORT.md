# HyperOS 移植说明

这份文档只讲移植本身：ColorOS 版依赖什么、HyperOS 版换成了什么、为什么这么换，以及真机上出问题时先看哪里。

## 1. 作用域与进程

| 进程 | 是否安装 | 负责 |
|---|---|---|
| system_server（`system`） | 是 | 手势监视、扇形浮层、目录、小窗启动、任务前置 |
| `com.android.systemui` | 否 | 上游用它采底角触摸与通知转场；HyperOS 版改用 AOSP gesture monitor，不需要 |
| `com.coloros.smartsidebar` | 否 | ColorOS 独有，HyperOS 没有对应进程 |

只装一个作用域是刻意的：作用域越少，开机链路越短，出问题时越容易回滚。

**应用内的作用域判定必须与 `scope.list` 一致**（`FrameworkConnectionState.REQUIRED_SCOPES`）。
3.0.2 之前这里还留着上游的三项，结果是：LSPosed 里只显示 `system`（`staticScope=true`，
用户改不了），而首页却一直提示"缺少 com.android.systemui、com.coloros.smartsidebar"，
总开关被 `missingScopes.isNotEmpty()` 锁死，整个模块无法启用。
作用域名同时做归一化（`system` / `android` / `system_server` 视为一项），
否则不同框架上报的写法差异会造成"永远缺少"。

## 2. 四条链路

### 2.1 锚点：`ActivityTaskManagerService#systemReady()`

`ModuleMain.onSystemServerStarting` 拿到 system_server 的 `ClassLoader`，安装器按顺序找锚点：

1. `com.android.server.wm.ActivityTaskManagerService#systemReady`
2. `...ActivityTaskManagerService#onSystemReady`
3. `com.android.server.am.ActivityManagerService#systemReady`

命中后 `chain.proceed()` 放行原逻辑，再读取宿主对象的 `mContext`（找不到就退回
`ActivityThread.getSystemContext()`），延迟 5 秒启动协调器——避开开机最后一批服务初始化。

对应文件：`hook/HyperOsSystemInstaller.kt`

### 2.2 手势：AOSP gesture monitor + pilfer

上游在 ColorOS 上走「挖掉导航拦截区（`updateInvalidRegion`）」，HyperOS 没有同名实现，
因此改用 AOSP 就有的两条能力：

```
InputManager.monitorGestureInput(name, displayId)
        ↓  拿到 InputMonitor → InputChannel → InputEventReceiver
每一帧喂给 CornerGestureEngine
        ↓  判定为「角区斜向内上滑」
InputMonitor.pilferPointers()
        ↓  这条指针流从此只投给本进程
系统手势（回桌面/返回）不会再触发
```

三个必须遵守的细节（都已在代码里）：

- **不在 DOWN 抢流**：抢流拿走的是整条流，点击的 UP 也会被拿走，角区就点不上了。
  这里用 6px 的极小位移阈值，第一个 MOVE 才抢。
- **纯垂直上滑不抢**：`upward > inward * 3` 时让给系统，保留「回桌面」。
- **抢流后系统补发的 DOWN 只 rebase**：不能当新手势重置引擎，否则菜单定格。

对应文件：`platform/hyperos/SystemServerGestureMonitor.kt`、`platform/hyperos/HyperOsFreeformCoordinator.kt`

### 2.3 绘制：沿用上游 Compose 浮层

`window/CornerRadialOverlayView.kt` 及其几何/动画文件原样保留，只在两处做了 HyperOS 适配：

1. 目录模型从 `platform/coloros` 移到 `platform/CatalogModels.kt`（纯数据，无 ROM 依赖）。
2. 「更多」格的数据源换了：不再连 ColorOS 智能侧边栏，改由模块自己画（见 2.6）。
   `radialItemCount` / `itemCount` 仍是 `radialApps.size + 1`，仅在面板没有应用时才不 `+1`。

窗口策略不变：主窗口 `FLAG_NOT_TOUCHABLE` 只画，触摸由 `CornerTouchRegionView`
（只覆盖屏幕下半部分、底部让出手势条）接住；菜单外的点击由 monitor 自己看到后收起。

### 2.4 启动：`WINDOWING_MODE_FREEFORM`

ColorOS 走 `OplusZoomWindowManager.startZoomWindow(intent, bundle, userId, pkg)`，
参数里塞 `extra_window_mode=100`。HyperOS 不需要私有类：

```kotlin
ActivityOptions.makeBasic()
    .setLaunchWindowingMode(5)          // WINDOWING_MODE_FREEFORM
    .setLaunchBounds(Rect(...))         // 初始大小与左右落点
```

这两个 setter 在部分 SDK 上是 `@SystemApi`，编译期不可见，因此代码用反射调用；
反射失败则直接手写 `ActivityOptions` 解析的两个 key：

```
android.activity.windowingMode = 5
android.activity.launchBounds  = Rect
```

HyperOS 的 `MiuiFreeFormManagerService` 监听的就是 `windowingMode=FREEFORM` 的任务，
shell 下 `am start --windowingMode 5` 能拉起小窗，system_server（uid 1000，持
`START_ANY_ACTIVITY`）走同一条通道。

启动失败（SecurityException / 参数被拒）会退回普通全屏启动——至少应用能开，
原因写进日志，不会吞掉这次点击。

对应文件：`platform/hyperos/HyperOsFreeformLauncher.kt`

### 2.5 目录与任务

- 目录：`LauncherApps.getActivityList()`。用户固定过就严格按顺序；从未配置过就按
  `UsageStatsManager` 最近一周使用时长取前 6 个，不足按名称补齐，保证首次呼出不是空扇。
- 任务：读 `ATMS.mRootWindowContainer` 的容器树（`RootWindowContainer → DisplayContent →
  DisplayArea → Task`），只判断「有没有可见任务」，有就 `moveToFront`，没有才新建小窗。
  所有反射失败都当"查不到"处理，退回直接启动。

对应文件：`platform/hyperos/HyperOsAppCatalog.kt`、`platform/hyperos/HyperOsTasks.kt`

### 2.6 「更多」面板

ColorOS 版滑到末尾三点格，是把屏幕让给系统侧边栏的「全部应用」窗口。HyperOS 没有这个窗口，
因此改用上游本来就有的**内建面板**（`CornerRadialOverlayView.showBuiltInMorePanel`）：
扇形收缩成三点格、面板在同一个浮层窗口里展开，`LazyVerticalGrid` 列出全部应用。

三处关键改动：

1. **数据**：`HyperOsAppCatalog.buildPanelEntries()` 用 `LauncherApps.getActivityList()`
   枚举本机全部可启动应用，按名称排序、按包名去重、上限 240 条；图标按 96px 单独烤一份缓存
   （扇形的 144px 那份不动），避免 system_server 堆上出现两份 144px 位图。
2. **触摸**：主窗口平时是 `FLAG_NOT_TOUCHABLE`，手势由底部 `CornerTouchRegionView` 接。
   开面板前必须 `detachTouchRegion()` 再把主窗口改成可触摸（`setOverlayTouchable(true)`），
   否则面板点不动也滚不动。
3. **不抢流**：面板打开期间 `handlePointerEvent` 直接返回。系统手势监视器能看到全部输入，
   若继续按角区判定，用户在面板左下角点一下就会被 `pilferPointers` 抢走，表现成"点了没反应"。

面板自身的交互上游已写好，未改：点条目 → `onEntryCommitted` → 走与小窗相同的一条启动路径；
点面板外或 15 秒无操作 → 收起。

### 2.7 小窗数量上限 / 自动收窗

ColorOS 版改写 `FlexibleWindowManagerService` 的准入判定。HyperOS 没有对应接口，这里换成
**纯任务树**的做法，并且只由模块自己的启动触发，不挂系统入口：

```
模块拉起小窗成功 → 等 1.2s（新任务进树）→ 数 Task.windowingMode == 5 的任务
  → 超过上限 → 从 taskId 最小的开始 removeTask，永远跳过最新那个
```

- 上限值来自设置页「小窗数量」（1–5），「自动收窗」关闭时整段不执行（默认关闭）。
- `windowingMode` 先试 `getWindowingMode()`，取不到再读 `mWindowConfiguration`。
- 任何反射失败 = 数不出来 = 放弃本次限制，绝不影响系统。

对应文件：`platform/hyperos/HyperOsWindowLimit.kt`（`HyperOsTasks` 补了
`freeformTasks()` / `taskIdOf()` / `removeTask()`）。

### 2.8 侧边条（竖排）

原生 HyperOS 侧边栏是「边缘把手 + 竖排列表」。这条链路没有复用扇形的任何一环，
原因很直接：扇形靠 `monitorGestureInput` 看全局触摸、靠 `pilferPointers` 抢流，
而侧边条的把手本身就是我们自己的窗口，触摸天然属于我们——既不抢流，也不需要 monitor。

| 角色 | 类 | 窗口参数 |
|---|---|---|
| 把手（左右各一，常驻） | `window/SideBarHandleView` | 32dp 宽、长度可调，`type 2026`（层 29），`TOP + LEFT` + 绝对 `x`（离屏幕左边缘的像素，含贴边距离）/`y`（可长按拖动） |
| 列表（按下才创建） | `window/SideBarOverlayView` | 全屏，默认 `FLAG_NOT_TOUCHABLE`，只画 |
| 编排 | `window/HyperOsSideBarController` | 窗口生命周期、手势判定、拖动把手、点击收起 |
| 几何 | `gesture/SideBarGeometry` | 列表顶边夹取、行高、滚动偏移、Y→行号；取值全部来自 `SideBarStyle` |
| 位置存储 | `window/SideBarHandlePositionStore` | 把手纵向比例，落在 system_server 自己的文件里 |

一次呼出：

```
把手 DOWN（isAllowed? 否则 return false 放行给下层）
  ├ 按住不动「长按响应」（默认 420ms）→ 进入拖动模式 → MOVE 改窗口 y → UP 写盘
  └ 立即内移
       → SideBarGestureEngine.down
MOVE 内移 ≥ 「拉出灵敏度」（默认 18dp，且不小于 touchSlop）
  → Activate → 关掉扇形浮层 → addView(全屏不可触摸列表)
MOVE → updateFinger(rawY) → rowIndexAt(strict)
  └ 手指位移只决定高亮哪一行（1:1）。手势期间列表一格都不滚
UP
  ├ 压在某一项上且列表已展开 → 立即启动（快路径）
  ├ 压在某项上但展开动画还没走完（闪电式拉出即抬手）→ 列表留屏等点击
  └ 没压在任何一项上（列表外 / 行间空隙）→ 什么都不启动，列表留着
        ├ 点某行 → 启动
        ├ 点列表外 → 收起
        ├ 在列表上拖动 → 滚动（不当作点选）
        └ 不做超时收起：放着不动就一直留着，直到点了某行或点了列表外
```

几个容易踩的点：

1. **坐标必须用 `rawX/rawY`**。把手窗口只有 22dp 宽，局部坐标与屏幕坐标差着几百像素；
   列表定位与行号都按屏幕坐标算。
2. **几何只写一份**。绘制与状态机都调 `SideBarGeometry`，否则列表被夹到屏幕上下边之后，
   高亮行和真正启动的应用会错位。
3. **提交要用严格命中**。`rowIndexAt(strict = true)` 在内容区之外返回 `null`：
   手指停在列表上下的空白里松手不该启动任何应用——这是"触点不在应用上就不打开"的落点。
   非严格版本只用于"起手点被屏幕边缘夹到外面时补一个最近行"。
4. **手势期间列表不滚，松手才滚**（3.5.1 定稿）。
   - 未松手：手指位移只进 `updateFinger()` → `rowIndexAt(strict = true)`。内容坐标
     固定不动，选中行就是手指位置的纯函数，严格单调，不存在抖动的来源。
   - 已松手：列表可触摸，直接拖动即 1:1 滚动，松手带 `OverScroller` 惯性
     （`minFlingVelocity` 以下不启动）。
   - **两种"边拖边滚"都已删除**：按位移滚（越靠边 1.6 倍）、停在边缘计时滚
     （180–900 dp/s）。它们的共同缺陷是滚动偏移与手指位置同时变化，选中行在行边界上
     被两个量推着走——真机表现就是"拖选时高亮跳"，加滞回也只是把跳跃推迟到余量边界。
   - 代价：手势期间只能选当前可见的一屏。要选更远的项，把手指拖到面板外松手
     （严格命中返回 `null` → 不启动、列表留屏可滚），滚到位再点。
   - 松手判定是"触点压在某一项上 **且** 列表已展开（`isSettled`：距离拉出已超过
     「快速抬手保护」时长）。
     3.5.1 这里写的是"位移 ≥ 半行"，3.5.3 改掉：列表拉出时会把起手点那一行放到
     手指下面，用户要选的恰好是这一行时全程不用动，位移一直是 0，于是被判成
     "只是拉出来看看"而留屏——真机上就是"滑到 Via 松手没打开，再点一下才行"。
     现在只看列表是否展开完：闪电式拉出即抬手仍留屏，正常拉出后松手即开。
     想"拉出来慢慢翻不启动"，用「松手后点选」。
5. **顺手放开触摸**。列表默认不可触摸（否则会挡住整屏），只有"拉出来但没滑"那条分支
   才 `updateViewLayout` 去掉 `FLAG_NOT_TOUCHABLE`；收起时立刻加回去。
6. **常驻窗口必须随设置增删**。`applySettings` 里按 `sideBarActive` 与左右开关
   `addView` / `removeViewImmediate`，关掉侧边条后系统里不留任何常驻窗口。
7. **把手位置是设备状态，不是配置项**。拖动发生在 system_server，而模块配置只有设置
   应用写得进去（hook 拿到的 remote preferences 是只读的），所以位置单独存到
   `/data/system/shared_prefs/hyper_side_sidebar_state.xml`；设置页只下发一条
   `ACTION_RESET_SIDEBAR_HANDLE` 指令做「恢复居中」。代价是它不参与配置备份/同步。

### 2.8.1 列表装什么：置顶 + 全部应用

侧边条不再只显示"手动置顶的那几条"，否则用户置顶 3 个就只剩 3 项可用。现在的组成为：

```
侧边条 = 置顶项（用户顺序）
       + 其余全部可启动应用（近 30 天使用时长从多到少，同频率按名称）
```

- 置顶只决定"谁排最前"，上限 30 项（`MAX_PINNED_APPS`），不再限制列表总量；
  设置页文案也改成了「已置顶（N）」，不再显示 `N/12` 这种会误导人的比例。
- 其余应用直接复用「更多」面板的 `RadialEntry`（同为 96px 图标缓存），
  不额外烤一份图标——list 有几百项时，这一步决定了 system_server 会不会 OOM。
- 排序逻辑抽在 `platform/SideBarOrder`，纯函数、不碰 Android，便于单测。
- 从未置顶过的新用户：前 6 项沿用扇形的「最近使用」，后面同样按频率接上。
- 上限 1000 项（`SIDEBAR_SIZE_LIMIT`，仅防异常机型）；目录由 LauncherApps 与 PackageManager 两路汇总，不再按条数截断。

一屏显示几行由「一屏行数」决定（默认 7，可调 3–12），超出的滚动查看。
扇形固定 6 格（第 7 格是「更多」），因此第 7 项之后只有侧边条看得到——设置页会
在条目超过 6 项时明确提示。

### 2.8.2 侧边条设置项

设置页在 3.5.0 按两套能力重排（见 §2.8.4），下表是侧边条那一段的全部项。

| 键 | 设置项 | 区间 | 默认 | 作用 |
|---|---|---|---|---|
| `sidebar_sides_v1` | 侧边条触发位置 | 左 / 右 / 两侧 | 两侧 | 把手出现在哪一侧，与扇形的触发位置互相独立 |
| `sidebar_tap_to_launch_v1` | 松手后点选 | 开 / 关 | 关 | 开启后拉出列表不因滑到某项就启动，必须松手后点某一项 |
| `sidebar_pause_in_landscape_v1` | 横屏时隐藏 | 开 / 关 | 开 | 横屏时连把手一起撤掉，不只是不响应 |
| `sidebar_pause_in_game_mode_v1` | 游戏模式下隐藏 | 开 / 关 | 开 | 同上，命中游戏模式时撤掉 |
| `sidebar_edge_offset_dp` | 贴边距离 | 0–28dp | 0 | 把手与列表离屏幕边缘的内缩；往内挪可让出边缘返回手势 |
| `sidebar_handle_length_dp` | 把手长度 | 36–120dp | 64dp | 把手可见长度 = 触摸区高度 |
| `sidebar_handle_hold_ms` | 长按响应 | 180–900ms | 420ms | 按住多久进入"挪把手"；内拖呼出不受影响 |
| `sidebar_inward_threshold_dp` | 拉出灵敏度 | 8–40dp | 18dp | 内拖多少才算拉出列表 |
| `sidebar_row_height_dp` | 列表行高 | 44–72dp | 56dp | 每行高度，同时是滚动步长 |
| `sidebar_panel_width_dp` | 列表宽度 | 120–220dp | 148dp | 长应用名需要更宽 |
| `sidebar_max_visible_rows` | 一屏行数 | 3–12 | 7 | 一屏最多几行 |
| `sidebar_panel_alpha_v1` | 背景不透明度 | 0–100 | 94 | 只影响面板底与描边；0 = 只剩图标文字 |
| `sidebar_content_alpha_v1` | 整体不透明度 | 10–100 | 100 | 影响整条侧边栏（图标、文字、滚动条、面板），与背景不透明度相乘；只由设置决定，呼出中与松手后同值 |
| `sidebar_settle_ms_v1` | 快速抬手保护 | 0–400ms | 90ms | 拉出后短于它抬手就只留屏、不启动；0 = 关闭（一画出就允许启动） |

这些可调项都随配置同步进 system_server，读取时统一 `coerce` 一次；`SideBarStyle.of(settings)`
把它们折成像素（不透明度折成 0–1），绘制与手势共用同一份，避免"改了行高但高亮行没跟着变"。

**背景不透明度不用第二种实现**（3.5.2）：面板底、描边、选中行底色三支画笔各有一个
基准 alpha，绘制时乘 `style.panelAlpha`。三条配套处理：

| 透明度 | 处理 | 原因 |
|---|---|---|
| `panelAlpha < 0.6` | 文字加反色阴影（深色主题黑阴影、浅色主题白阴影） | 没有面板底时，文字直接压在任何壁纸/应用界面上，不给阴影就会读不清 |
| 全区间 | 选中行底色按 `1 + (1 - alpha) × 0.9` 反向补偿 | 面板越透明，选中底色越容易被后面的内容吃掉；不补的话拉到 0 就"看不出选了哪一行" |
| `panelAlpha = 0` | 面板底与描边 alpha 都是 0，只画图标、文字、滚动条 | 用户要的是"图标悬浮"，留一圈描边会显得还挂着一块看不见的板 |

「整体不透明度」是另一支乘子，管的是整块：图标、文字、滚动条、面板一起淡出。
它**只认设置**（3.5.4）：

- 绘制时把 `SideBarGeometry.contentTint(contentAlpha, fade)` 算出的 `tint` 逐个乘到
  面板底、描边、选中底色、滚动条、图标、文字六支画笔上，透明度不存在第二个来源；
- `fade` 只在收起动画（90ms 向外滑出）时从 1 递减，呼出期间恒为 1；
- 不再用 `saveLayerAlpha` 包一层全屏离屏层。那一层在 system_server 的软件画布上
  合成时机与窗口 relayout 不同步，表现就是"手指还按着时固定偏淡、松手后跳一下变实"。
  逐画笔相乘顺带省掉一次全屏缓冲；
- 呼出过渡（3.5.7）**只动位置、不动透明度**：`enter` 0→1 驱动 20dp 横向滑入
  （`SideBarGeometry.slidePx`），`exit` 1→0 只由收起动画推动，两者是两个字段。
  这样做是为了不再重演 3.5.4 之前那一幕——把动画进度乘进 alpha，手指还按着时整条
  停在中间值，松手才补回设置值。早先为消除这个现象曾把过渡整个删掉（3.5.4 瞬时到位），
  代价是"啪"地出现、少一拍，3.5.7 用上述拆分把它加回来；
- `isSettled` 是时间窗，与动画无关：`sidebar_settle_ms_v1`（默认 90ms，0 = 关闭）。

**窗口层也必须没有第二个 alpha（3.5.6 / 3.5.7）**：

| 问题 | 机制 | 解法 |
|---|---|---|
| 每次呼出都"淡入一次" | 新窗口由 WMS 播 enter transition，surface alpha 从低到 1；在"不可触摸 + 无焦点"的悬浮窗上常常推不到终点，松手改参数触发 relayout 才继续 | 列表窗口**常驻复用**（只 addView 一次）+ `windowAnimations = 0` 彻底关掉窗口动画 + `params.alpha = 1f` |
| 常驻之后又"呼出不显示 / 只显示上一轮的样子" | 复用意味着呼出时**没有 addView**，也就没有"首次显示"那一帧；不主动重绘的话，屏幕上留的是上一轮收起动画的残帧（`exit` 停在中间值），看起来正是"有个不归设置管的默认透明度" | `begin()` 收尾无条件 `invalidate()` 画一帧，再跑滑入动画（动画本身逐帧重绘） |

这两条合起来才能解释用户的两次反馈：先"呼出固定半透明、松手变实"（窗口层过渡），
再"呼出不显示、松手才出现"（复用后缺首帧重绘）。所以判断这类问题先看
`HYPEROS_SIDEBAR_SHOWN_..._PA_..._CA_...`：值是 100 而屏幕淡 → 问题在窗口层；
屏幕干脆是上一轮的样子 → 问题在"没有重绘"。

排障日志：`HYPEROS_BUILD_<版本>`（确认软重启后跑的是新代码）、
`HYPEROS_SIDEBAR_HANDLES_..._PA_..._CA_...`（system_server 收到的值）、
`HYPEROS_SIDEBAR_SHOWN_..._PA_..._CA_...`（当次绘制用的值）。

两者独立：

| 背景 | 整体 | 效果 |
|---|---|---|
| 100 | 60 | 板子很实，但整块像蒙了一层，能透出后面的内容 |
| 0 | 100 | 只有图标文字，完全不挡内容 |
| 0 | 40 | 图标文字也变淡，几乎只剩影子 |

下限取 10 而不是 0：整块拉到 0 时窗口还在、还能吃触摸，屏幕上却什么都没有，
用户会当成模块坏了。
`applySettings` 里除了增删把手，还会对所有把手重算宽高与 `x/y`——长度或贴边距离一改，
窗口参数必须整体更新，只改 `y` 会让把手底部拖出屏幕。

左右开关也在这里收口：`syncHandle(Left, settings.sideBarLeft)` 与
`syncHandle(Right, settings.sideBarRight)`，`sideBarLeft/Right` = 呼出方式包含侧边条
**且**该侧被「侧边条触发位置」选中。关掉一侧就 `removeViewImmediate` 掉那个窗口，
系统里不会留下看不见但吃触摸的把手。

**"窗口该存在"与"窗口能不能点"是两件事**，3.5.0 拆开：

| 判定 | 方法 | 命中后的表现 | 参与条件 |
|---|---|---|---|
| 该不该有窗口 | `sideBarHandlesAllowed()` | 直接 `removeViewImmediate`，恢复时重建 | 总开关、显示、锁屏、横屏/游戏屏蔽 |
| 能不能触摸/呼出 | `isSideBarAllowed()` | 把手在，但不响应 | 上面这些 + 排除列表 + 系统页面 |

拆开的理由很实际：环境观察回调只在方向/锁屏/游戏模式变化时通知，而黑名单随前台应用
频繁变化。如果把黑名单也算进"该不该有窗口"，进一次黑名单应用把手就再也不回来了。

### 2.8.2.1 把手横向定位：为什么绝对坐标，不用 END 引力

3.4.1 修掉的真实缺陷：**右侧把手整条不显示**（左侧正常）。

原因藏在 `Gravity.apply` 的语义里——对 RIGHT/END 引力，横向是

```java
outRect.right = container.right - xAdj;   // x 越大越往屏幕里，负值往屏幕外推
```

旧代码右侧写的是 `x = -offset`（想当然按"负值往内"），实际是把窗口**推出**右边缘。
把手窗口只有 32dp 宽、可见细条 3dp、且细条就贴在窗口内侧边缘，只剩 29dp 的余量，
贴边距离超过 29dp 就会把触摸区推出屏幕；左侧因为 `x = +offset` 恰好是往内推，
一切正常——于是症状看起来像"只有右边坏了"。

现在两侧统一 `TOP | LEFT` + 绝对 `x`，由 `SideBarGeometry.handleLeftPx` 一次算清并夹取：

```
左侧：x = offset
右侧：x = 屏幕宽 - 窗口宽 - offset
两者都夹在 [0, 屏幕宽 - 窗口宽]
```

好处是不再依赖任何引力符号约定，任何一侧手滑写反都会被夹取兜住。
引力用绝对的 `LEFT` 而不是 `START`：`START` 跟随布局方向，RTL 下等价于 `RIGHT`。落位后还会自检一次
（`verifyHandlePlacement`）：窗口被 WMS 摘掉（旋屏、改显示大小后偶发）就补挂一次，
被排到屏幕外就记 `HYPEROS_SIDEBAR_HANDLE_OFFSCREEN_*`。

### 2.8.3 设置为什么曾经"改了不生效"

这是 3.4.0 修掉的真实缺陷，值得单独记一笔：

- 设置页写的是 Xposed 的 **remote preferences**，system_server 侧拿到的是带内存缓存的
  `SharedPreferences` 实现——不 `reload()` 就读不到磁盘上的新值。
- 旧版广播只推「固定项 / 总开关」三个字段，其余设置全指望 hook 侧自己 `reload()`。
  而那个 `reload` 是靠反射调的，实现类在框架侧、通常不可见，`getMethod` 直接失败。
  异常被 `runCatching` 吞掉，于是**只有固定项能实时生效，呼出方式与侧边条参数永远停在开机时的快照**。
- 现在广播带一份完整快照（`config/SettingsBundle` 的 Bundle），接收方 `override()` 一步到位，
  完全不依赖 reload；`forceReload` 只作为老广播的兜底，并且改成沿父类找 `declaredMethods`
  再 `isAccessible = true`，失败会记 `MODULE_CONFIG_RELOAD_UNAVAILABLE`。

真机排查时看这几条日志即可定位：

| 日志码 | 含义 |
|---|---|
| `HYPEROS_SETTINGS_APPLIED_MODE_PUSH` | 收到全量快照并已应用（正常） |
| `HYPEROS_SETTINGS_APPLIED_MODE_RELOAD` | 收到老广播，退回重读磁盘 |
| `HYPEROS_SETTINGS_BUNDLE_BAD` | 快照反序列化失败，本次忽略 |
| `MODULE_CONFIG_RELOAD_UNAVAILABLE` | 反射 reload 失败（不影响 PUSH 路径） |

已知代价：把手默认紧贴边缘，32dp 宽 × 把手长度的区域会先被把手接住，这段里的
边缘返回手势会失效。把「贴边距离」调到大于手势条宽度（1200px 屏约 21dp、
1440px 屏约 28dp）就能把这一整段还给系统；调成 0 则回到原生侧边栏那种紧贴边缘的手感。
3.5.13 起这个设置会同时移动窗口与可见细条，不再只影响面板。
环境暂停（横屏/游戏/黑名单/锁屏）时把手仍在原处但不响应触摸。

### 2.8.4 两套独立设置

3.5.0 之前设置页按"功能类别"排（呼出方式 / 外观判定 / 暂停设置），两种能力混在同一段里：
改「触发位置」要猜它会不会挪动把手，关「横屏模式」会把扇形和侧边条一起停掉。
现在按**能力**排，一段只描述一种呼出：

| 段 | 内容 | 出现条件 |
|---|---|---|
| 应用与呼出方式 | 呼出应用、呼出样式（扇形 / 侧边条 / 两者） | 常驻 |
| 扇形 | 扇形触发位置、触发范围、命中半径、背景遮罩、保持挂起、横屏/游戏屏蔽 | `triggerMode.fanActive` |
| 侧边条 | 侧边条触发位置、把手位置、恢复居中、松手后点选、手感与透明度、横屏/游戏屏蔽 | `triggerMode.sideBarActive` |
| 通用外观 | 图标大小 | 常驻 |

只有图标大小留在通用段：它的取值（`radialIconSizeDp`）确实被扇形、侧边条与「更多」面板
共用同一份，强行拆成两份只会让三处图标大小对不上。

屏蔽条件同样拆开，字段与判定一一对应：

```
fan_pause_in_landscape_v1     → ModuleSettingsSnapshot.fanPauseInLandscape     → isFanAllowed()
fan_pause_in_game_mode_v1     → ModuleSettingsSnapshot.fanPauseInGameMode      → isFanAllowed()
sidebar_pause_in_landscape_v1 → ModuleSettingsSnapshot.sidebarPauseInLandscape → sideBarHandlesAllowed()
sidebar_pause_in_game_mode_v1 → ModuleSettingsSnapshot.sidebarPauseInGameMode  → sideBarHandlesAllowed()
```

旧的一对全局开关（`pause_in_landscape` / `pause_in_game_mode`）只作为首次读取的默认值，
`writeTo` 时把它们 `remove` 掉：迁移后用户关掉过"横屏屏蔽"的状态不会被写死的 `true` 悄悄打开。

### 2.8.5 拖动选中为什么会"跳"（三次改法的结论）

真机反馈：拉出列表后手不离开屏幕、直接上下拖选，高亮在两行之间闪。

根因只有一句：**选中行由"手指位置"和"滚动偏移"两个量共同决定，而这两个量在拖动时
都在变。**

```
选中行 = floor((手指Y - 内容顶边 + scrollPx) / 行高)
```

三次尝试：

| 版本 | 滚动来源 | 结果 |
|---|---|---|
| 3.4.1 | 手指位移 × 1–1.6 倍 | 手指动 1px，分子变 2.6px，行边界来回跳 |
| 3.5.0 | 停在边缘计时滚 180–900 dp/s + 22% 行高滞回 | 跳得慢一点，但停在边缘滚时手指不动、内容在动，高亮仍逐行跳；滞回还带来"到行不换"的迟钝感 |
| **3.5.1** | **无** | 手势期间 `scrollPx` 恒定，选中行 = 手指位置的纯函数，严格单调 |

最终取舍是拿"手势期间能翻多远"换"绝对不跳"：一屏之外的项，松手后滚过去再点。
这也是原生侧边栏的做法——手指在列表上时列表不动，手指离开后列表才是滚动容器。

## 3. 文件映射

| 上游（ColorOS） | 本分支 |
|---|---|
| `platform/coloros/ColorOsFreeformLauncher.kt` | `platform/hyperos/HyperOsFreeformLauncher.kt`（重写） |
| `platform/coloros/ColorOsFreeformCoordinator.kt` | `platform/hyperos/HyperOsFreeformCoordinator.kt`（重写，保留手势状态机） |
| `platform/coloros/ColorOsAppCatalog.kt` | `platform/hyperos/HyperOsAppCatalog.kt`（重写） |
| `platform/coloros/SystemServerGestureMonitor.kt` | `platform/hyperos/SystemServerGestureMonitor.kt`（仅换包名） |
| `platform/coloros/ColorOsAllApps*`、`Sidebar*`、`ColorOsEntry*` | 删除 |
| `hook/SystemServerHookInstaller.kt` | `hook/HyperOsSystemInstaller.kt`（重写） |
| `hook/SystemUiHookInstaller.kt`、`SidebarHookInstaller.kt` | 删除 |
| `hook/launch/*`（ActivityStarter 改写） | 删除；数量上限改在 `platform/hyperos/HyperOsWindowLimit.kt`（不 hook 系统） |
| `hook/NavigationInterceptionHook.kt` | 删除（HyperOS 用 pilfer） |
| `apps/SidebarEntryRepository.kt` | 改为返回空目录的占位实现（设置页只显示「应用」一组） |
| `window/`、`gesture/`、`ui/`、`config/`、`logic/` | 保留 |
| —（新增） | `window/SideBarHandleView.kt`、`window/SideBarOverlayView.kt`、`window/HyperOsSideBarController.kt`、`window/SideBarHandlePositionStore.kt`、`gesture/SideBarGeometry.kt`、`gesture/SideBarGestureEngine.kt`、`config/TriggerMode.kt` |

行数：ColorOS 专有实现约 10k 行已移除；新增 HyperOS 平台层约 1.5k 行。

## 4. 日志码

全部以 `HyperSide` 为 TAG，过滤：

```bash
adb logcat -s HyperSide | grep HYPEROS_
```

| 日志 | 含义 |
|---|---|
| `HYPEROS_ANCHOR_HOOKED_*` | 锚点已挂上 |
| `HYPEROS_ANCHOR_UNAVAILABLE` | 三个候选都没找到，模块整体不生效 |
| `HYPEROS_COORDINATOR_READY` | 协调器启动完成 |
| `MONITOR_READY_*` | gesture monitor 建好 |
| `HYPEROS_POINTER_LISTENER_UNAVAILABLE` | monitor 建不起来（权限/作用域） |
| `HYPEROS_GESTURE_ACTIVATE_*` | 判定为呼出，正在建浮层 |
| `HYPEROS_PILFER_AT_*PX` | 抢流成功，以及抢流时手指已移动的像素 |
| `HYPEROS_OVERLAY_SHOWN_*` / `_TYPE_FALLBACK_*` | 浮层窗口类型（2011 → 2038） |
| `HYPEROS_LAUNCH_FREEFORM_OK_*` | 已按小窗参数启动 |
| `HYPEROS_FREEFORM_OPTIONS_REFLECTION_FAILED` | 反射设参失败，改走手写 Bundle |
| `HYPEROS_LAUNCH_FULLSCREEN_EXCLUDED_*` | 命中「禁用浮窗」，故意全屏 |
| `HYPEROS_LAUNCH_FRONT_EXISTING_*` | 目标已有可见任务，只前置 |
| `HYPEROS_MORE_PANEL_OPEN_APPS_*` | 打开「更多」面板，附带条目数 |
| `HYPEROS_MORE_PANEL_EMPTY` / `_NO_OVERLAY` / `_ENV_BLOCKED` | 面板没打开的原因 |
| `HYPEROS_MORE_PANEL_NOT_TOUCHABLE` | 主窗口改成可触摸失败（面板会点不动） |
| `HYPEROS_WINDOW_LIMIT_CLOSED_*_MAX_*` | 关掉了几个超限的老窗口 |
| `HYPEROS_WINDOW_LIMIT_ENUM_FAILED` | 任务树读不出来，本次不限制 |
| `HYPEROS_SIDEBAR_HANDLE_ADDED_LEFT/RIGHT` | 把手窗口已创建 |
| `HYPEROS_SIDEBAR_HANDLES_L<bool>_R<bool>_LIVE_L<bool>_R<bool>_OFFSET<n>` | 每次应用设置后的一行总览：该出哪几侧、实际挂着哪几个窗口、当前贴边距离 |
| `HYPEROS_SIDEBAR_HANDLE_OFFSCREEN_<side>_X<px>_W<px>_SCREEN<px>` | 把手窗口在但被排到屏幕外（横向定位算错，3.4.1 之前的右侧就是这么没的） |
| `HYPEROS_SIDEBAR_HANDLE_DETACHED_<side>` | 窗口被系统摘掉，正在补挂（每侧最多两次） |
| `HYPEROS_SIDEBAR_HANDLE_ADD_FAILED_*` | 把手窗口被 WMS 拒绝 |
| `HYPEROS_SIDEBAR_HANDLE_DRAG_START_<side>_Y<px>` | 长按进入拖动模式，附带起始偏移 |
| `HYPEROS_SIDEBAR_HANDLE_DRAG_END_<side>_P<percent>_Y<px>` | 拖动结束并写盘 |
| `HYPEROS_SIDEBAR_HANDLE_RESET_<side>` | 收到「恢复居中」并已归位 |
| `HYPEROS_SIDEBAR_HANDLE_REPOSITIONED` | 屏幕高度变了（旋屏/改显示大小），把手按新高度重新落位 |
| `HYPEROS_SIDEBAR_POSITION_WRITE_FAILED` / `_REJECTED` | 位置没写进文件（下次开机回到默认） |
| `HYPEROS_SIDEBAR_SHOWN_<side>_N<n>_ROWS<r>_TOP<px>` | 竖排列表已拉出，含条目数、一屏行数与顶边 |
| `HYPEROS_SIDEBAR_KEEP_OPEN` / `_NOT_TOUCHABLE` | 松手后留成菜单 / 改可触摸失败 |
| `HYPEROS_SIDEBAR_COMMIT_<pkg>_LEFT_<bool>` | 选中并提交启动 |
| `HYPEROS_SIDEBAR_EMPTY_CATALOG` / `OPEN_EMPTY` | 目录为空，把手不响应 |

## 5. 真机上最可能需要调的三处

1. **触发范围**（设置页 24–160dp，默认 84dp）：小米 14 的底部手势区比较"贪"，
   如果呼出时偶尔先回桌面，把范围调大，让按下点更靠角。
2. **抢流阈值** `PILFER_MIN_MOVE_PX = 6f`：觉得下层应用滚动太明显就调到 2–4；
   觉得普通点击被吞就调大。
3. **浮层窗口类型**：默认 `TYPE_APPLICATION_OVERLAY (2038)`（最稳），被拒时回落到
   `TYPE_INPUT_METHOD_DIALOG (2011)`（压在键盘之上）。键盘常开的场景若觉得扇形被盖，
   可以把两者对调，但要确认 MIUI 没拒绝 2011。

侧边条的手感参数已经搬到设置页（见 §2.8.2），不必再改代码重打包。剩下这几项仍是常量
（3.5.1 起手势期间不滚动，边缘滚动区常量随之删除）：

| 常量 | 默认 | 说明 |
|---|---|---|
| `SIDEBAR_HANDLE_TOUCH_WIDTH_DP` | 22dp | 把手触摸宽度；窄了按不中，宽了更吃边缘手势 |
| `SIDEBAR_MAX_VISIBLE_ROWS` | 7 | 「一屏行数」的默认值（实际取值看设置） |
| `SIDEBAR_SIZE_LIMIT` | 1000 | 侧边条总条数上限，防异常机型把堆吃穿 |

## 6. 二次开发

- 新机型/新版本锚点变了：改 `HyperOsSystemInstaller.ANCHORS`，加一对 `类名 to 方法名`。
- 想接 HyperOS 侧边栏/通知小窗化：在 `hook/` 下新增安装器，由 `HyperOsSystemInstaller`
  在锚点回调后调用；不要动 `ModuleMain` 的作用域约定，避免把 SystemUI 拖进来。
- 面板想加搜索/分组：改 `CornerRadialOverlayView.MoreAppsPanel`，数据侧只需在
  `HyperOsAppCatalog.buildPanelEntries()` 里多带一个字段。
- 上限想改成"收成浮标"：HyperOS 没有贴边浮标容器，只能关闭；要做就得自己建一个小窗替身窗口。
