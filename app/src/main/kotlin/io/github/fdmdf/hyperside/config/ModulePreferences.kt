package io.github.fdmdf.hyperside.config

/** App 与 Hook 进程共享的框架配置协议；已发布的名称和类型不可随意复用。 */
internal object ModulePreferences {
    const val GROUP = "module_runtime"
    const val ACTION_PINNED_TARGETS_CHANGED =
        "io.github.fdmdf.hyperside.action.PINNED_TARGETS_CHANGED"
    const val EXTRA_PINNED_TARGETS = "pinned_targets"
    const val EXTRA_PINS_SAVED = "pins_saved"
    const val EXTRA_MODULE_ENABLED = "module_enabled"

    /**
     * 整份设置快照（Bundle）。
     *
     * 只推固定项会让其余设置依赖 hook 侧 reload；那条路径一旦失败，所有非固定项
     * 都会停在旧快照。见 `config/SettingsBundle`。
     */
    const val EXTRA_SETTINGS = "settings_bundle"
    const val KEY_MODULE_ENABLED = "enabled"
    const val KEY_LEFT_CORNER_ENABLED = "corner_left_enabled"
    const val KEY_RIGHT_CORNER_ENABLED = "corner_right_enabled"
    const val KEY_CORNER_TRIGGER_RANGE_DP = "corner_trigger_range_dp"
    const val KEY_RADIAL_HIT_RANGE_DP = "radial_hit_range_dp"

    /** 扇形呼出时的黑色遮罩浓度（百分比，0 = 完全透明）。 */
    const val KEY_SHADE_PERCENT = "shade_percent"


    /** 扇形图标的基准直径（dp）；第三方主题图标与「更多」圆盘都按它对齐。 */
    const val KEY_RADIAL_ICON_SIZE_DP = "radial_icon_size_dp"
    const val KEY_PINNED_TARGETS = "corner_targets_v2"
    const val KEY_CORNER_PINS = "corner_pins_v1"

    /** 呼出方式：扇形 / 侧边条 / 两者都开。 */
    const val KEY_TRIGGER_MODE = "trigger_mode_v1"

    /**
     * 环境屏蔽：横屏 / 游戏模式，扇形与侧边条各一套。
     *
     * 3.5.0 之前只有一对全局开关（[LEGACY_KEY_PAUSE_IN_LANDSCAPE] / [LEGACY_KEY_PAUSE_IN_GAME_MODE]），
     * 关掉它等于把两种呼出一起停掉。实际上"横屏时收起侧边条、但底部扇形照用"是很常见的诉求，
     * 于是拆成四项：旧值只作为首次读取的默认值，写回时改用新键并清掉旧键。
     */
    const val KEY_FAN_PAUSE_IN_LANDSCAPE = "fan_pause_in_landscape_v1"
    const val KEY_FAN_PAUSE_IN_GAME_MODE = "fan_pause_in_game_mode_v1"
    const val KEY_SIDEBAR_PAUSE_IN_LANDSCAPE = "sidebar_pause_in_landscape_v1"
    const val KEY_SIDEBAR_PAUSE_IN_GAME_MODE = "sidebar_pause_in_game_mode_v1"

    /** 旧版全局开关，仅用于迁移读取，不再写入。 */
    const val LEGACY_KEY_PAUSE_IN_LANDSCAPE = "pause_in_landscape"
    const val LEGACY_KEY_PAUSE_IN_GAME_MODE = "pause_in_game_mode"

    /**
     * 侧边条「松手后点选」。
     *
     * 开启后拉出列表不会因为手指滑到某一项就启动，必须松手、再点某一项；
     * 列表同时变成可滚动菜单（拖动滚动、点击启动），适合条目多、想先翻再选的人。
     */
    const val KEY_SIDEBAR_TAP_TO_LAUNCH = "sidebar_tap_to_launch_v1"
    /** 默认开启松手后点选：拉出后先看内容再选，减少误触启动。 */
    const val DEFAULT_SIDEBAR_TAP_TO_LAUNCH = true
    const val KEY_VERBOSE_LOG = "verbose_log_enabled"
    const val KEY_BLACKLIST_PACKAGES = "foreground_blacklist_v1"

    /**
     * 「禁用浮窗」：这些应用不会被以任何形式的自由浮窗打开。
     *
     * 与 [KEY_BLACKLIST_PACKAGES] 不是同一个语义，键必须分开：黑名单管的是「暂停模块增强」
     * （扇形、窗外关闭等），这份只影响启动改写。
     */
    const val KEY_ZOOM_EXCLUDED_PACKAGES = "zoom_launch_excluded_v1"
    const val KEY_ZOOM_MAX_WINDOW_COUNT = "zoom_max_window_count"

    /** 侧边栏进程就绪：由模块在侧边栏进程内发出，system_server 收到后才去读目录。 */
    const val ACTION_SIDEBAR_READY = "io.github.fdmdf.hyperside.action.SIDEBAR_READY"

    /**
     * 把手位置复位：设置页点「恢复默认位置」时发给 system_server。
     *
     * 把手位置由拖动产生、存在 system_server 自己的文件里（设置进程写不进去），
     * 因此复位只能反过来下发一条指令，而不是改一份配置。
     */
    const val ACTION_RESET_SIDEBAR_HANDLE =
        "io.github.fdmdf.hyperside.action.RESET_SIDEBAR_HANDLE"

    /**
     * 把手被拖到另一侧：system_server → 设置应用。
     *
     * 这是上面那条「复位」的反方向。拖动产生的位置归 system_server 独有，
     * 但「侧边条触发位置」的权威副本在设置应用的配置里；不同步回去，设置页会一直
     * 显示旧的一侧，用户以为设置坏了（3.5.26 及以前左把手被右把手带跑就是这个观感的来源）。
     *
     * 应用收到后把新的一侧写进配置（并尽力刷新内存快照）。送不到也不影响行为：
     * 本地覆盖仍然生效，只是设置页暂时显示默认值。
     */
    const val ACTION_SIDEBAR_SIDE_DRAGGED =
        "io.github.fdmdf.hyperside.action.SIDEBAR_SIDE_DRAGGED"

    /** [ACTION_SIDEBAR_SIDE_DRAGGED] 的载荷：[SideBarSides.storedValue]。 */
    const val EXTRA_SIDEBAR_SIDE = "sidebar_side"

    /**
     * 重启作用域：设置应用 → 安全中心后台进程。
     *
     * 模块类不能热替换，装完新包或想重新走一遍加载流程时只能让作用域进程重启。
     * 接收方校验发送方 UID 后延迟结束自身进程，由系统重新拉起并重新注入模块。
     */
    const val ACTION_RESTART_SCOPE = "io.github.fdmdf.hyperside.action.RESTART_SCOPE"

    /**
     * 设置页明确指定了「侧边条触发位置」：清掉拖动换边留下的本地覆盖。
     *
     * 为什么需要单发一条：配置里只有"哪一侧"一个值，用户拖到右边之后又在设置页选回左边，
     * 值跟拖动之前一模一样——hook 从快照上看不出"这是用户新表的态"，会继续用覆盖。
     * 有了这条指令，选一次就回一次，行为与眼睛看到的一致。
     */
    const val ACTION_SIDEBAR_SIDE_DEFAULT =
        "io.github.fdmdf.hyperside.action.SIDEBAR_SIDE_DEFAULT"

    /** 模块自己的包名：hook 在 system_server 里跑，`context.packageName` 是 android。 */
    const val MODULE_PACKAGE = "io.github.fdmdf.hyperside"

    /**
     * 注入目标包：小米安全中心（原生侧边栏所在包，`:ui` 子进程挂着
     * `DockWindowManagerService`，`sharedUserId = android.uid.system`）。
     *
     * 模块 App 下发的指令广播（复位把手、清使用记录、推送设置等）都定向发到这个包，
     * 由运行在 `:ui` 进程里的协调器接收。
     */
    const val INJECTION_TARGET_PACKAGE = "com.miui.securitycenter"

    const val KEY_AUTO_CLOSE_WINDOW = "auto_close_window_v1"
    const val DEFAULT_AUTO_CLOSE_WINDOW = false

    /** 应用选择列表是否列出系统应用；默认关，保持列表干净。 */
    const val KEY_SHOW_SYSTEM_APPS = "show_system_apps_v1"

    /** 扇形呼出后未选择任何条目时是否保持显示。 */
    const val KEY_RADIAL_KEEP_OPEN = "radial_keep_open"

    const val DEFAULT_ENABLED = false
    const val DEFAULT_CORNER_ENABLED = true
    /** 默认只开侧边条：装完就能看到侧边条，不想要可以在「呼出样式」里切换。 */
    val DEFAULT_TRIGGER_MODE = TriggerMode.SideBar
    const val DEFAULT_CORNER_TRIGGER_RANGE_DP = 84
    const val DEFAULT_RADIAL_HIT_RANGE_DP = 100
    const val DEFAULT_RADIAL_ICON_SIZE_DP = 44
    const val MIN_RADIAL_ICON_SIZE_DP = 32
    const val MAX_RADIAL_ICON_SIZE_DP = 56
    /** 默认不在横屏 / 游戏模式下隐藏：装完即全场景可用。 */
    const val DEFAULT_PAUSE_IN_LANDSCAPE = false
    const val DEFAULT_PAUSE_IN_GAME_MODE = false
    const val DEFAULT_VERBOSE_LOG = false
    /** 默认全透明：呼出扇形时不压暗身后内容。 */
    const val DEFAULT_SHADE_PERCENT = 0
    const val MIN_SHADE_PERCENT = 0
    const val MAX_SHADE_PERCENT = 100

    const val DEFAULT_ZOOM_MAX_WINDOW_COUNT = 1
    const val MIN_ZOOM_MAX_WINDOW_COUNT = 1
    const val MAX_ZOOM_MAX_WINDOW_COUNT = 5
    const val DEFAULT_SHOW_SYSTEM_APPS = false
    const val DEFAULT_RADIAL_KEEP_OPEN = false
    /**
     * 「置顶应用」上限：30 项。
     *
     * 这里限的只是"手动置顶并排序"的条数，侧边条本身不再受它约束：
     * 没被置顶的应用会按使用频率自动补在置顶项后面（见 HyperOsAppCatalog），
     * 所以用户只置顶 3 个也能在侧边条里翻到整机应用。
     */
    const val MAX_PINNED_APPS = 30

    /** 扇形同时排布的槽位数（不含末尾「更多」）。 */
    const val FAN_APPS = 6

    const val MIN_CORNER_TRIGGER_RANGE_DP = 24
    const val MAX_CORNER_TRIGGER_RANGE_DP = 160
    const val MIN_RADIAL_HIT_RANGE_DP = 40
    const val MAX_RADIAL_HIT_RANGE_DP = 140

    // ---- 侧边条 ----

    /** 设置页可调的一组参数。key 一旦发布就不再改名，取值一律做了区间夹取。 */
    const val KEY_SIDEBAR_EDGE_OFFSET_DP = "sidebar_edge_offset_dp"
    const val KEY_SIDEBAR_HANDLE_LENGTH_DP = "sidebar_handle_length_dp"
    const val KEY_SIDEBAR_HANDLE_HOLD_MS = "sidebar_handle_hold_ms"
    const val KEY_SIDEBAR_INWARD_THRESHOLD_DP = "sidebar_inward_threshold_dp"
    const val KEY_SIDEBAR_ROW_HEIGHT_DP = "sidebar_row_height_dp"
    const val KEY_SIDEBAR_PANEL_WIDTH_DP = "sidebar_panel_width_dp"
    const val KEY_SIDEBAR_MAX_VISIBLE_ROWS = "sidebar_max_visible_rows"
    /** 列表背景不透明度（0–100）。0 = 只有图标悬浮，100 = 完全不透明。 */
    const val KEY_SIDEBAR_PANEL_ALPHA = "sidebar_panel_alpha_v1"
    /** 整条侧边栏（图标 + 文字 + 面板）的不透明度（10–100）。 */
    const val KEY_SIDEBAR_CONTENT_ALPHA = "sidebar_content_alpha_v1"

    /**
     * 启动延时（毫秒）：拉出列表后短于该时长就松手，只把列表留在屏上，不启动任何应用。
     *
     * 默认 **0**（松手即启动，与原生一致）。3.5.23 起面板有 190ms 的弹出动画，
     * 手指还在飞的时候压到某项就开窗是最容易误触的地方；调大这一项可以让
     * "刚拉出来还没看清"的那一下退化成留屏，代价是正常操作要多停一会儿。
     */
    const val KEY_SIDEBAR_SETTLE_MS = "sidebar_settle_ms_v1"

    /**
     * 侧边条显示在哪一侧（0 左 / 1 右 / 2 两侧）。
     *
     * 独立于扇形的「触发位置」：想"左边只留扇形、右边只留侧边条"这类组合必须拆开，
     * 否则两个能力的左右开关互相牵连。
     */
    const val KEY_SIDEBAR_SIDES = "sidebar_sides_v1"

    /**
     * 贴边距离：把手离屏幕边缘的水平内缩。
     *
     * 默认 0（紧贴边缘，跟原生侧边栏一样）。调大后整个把手窗口（含触摸区）往里挪，
     * 屏幕最边缘那一条缝就不再由把手接管，而是还给系统的边缘返回手势——
     * 这也正是这一项存在的意义。0 时靠窗口层号（29 > 28）赢下边缘的按下。
     */
    const val DEFAULT_SIDEBAR_EDGE_OFFSET_DP = 0
    const val MIN_SIDEBAR_EDGE_OFFSET_DP = 0
    const val MAX_SIDEBAR_EDGE_OFFSET_DP = 28

    /** 把手可见长度（也是触摸区高度）。越长越好按，但会吃掉更多边缘区域。 */
    const val SIDEBAR_HANDLE_HEIGHT_DP = 100
    const val MIN_SIDEBAR_HANDLE_LENGTH_DP = 36
    const val MAX_SIDEBAR_HANDLE_LENGTH_DP = 120

    /** 长按多久算"要挪把手"。太短会把内拖误判成长按，太长则拖不动。 */
    const val DEFAULT_SIDEBAR_HANDLE_HOLD_MS = 420
    const val MIN_SIDEBAR_HANDLE_HOLD_MS = 180
    const val MAX_SIDEBAR_HANDLE_HOLD_MS = 900

    /**
     * 拉出判定线（dp）：累计内拖位移越过它，面板整条展开；落回它就当场收回。
     *
     * 这就是原生 `com.miui.dock.sidebar` 里 `Math.abs(dx / 66dp) > 0.5f` 那一条线。
     * 原生写死 33dp，这里做成可调：手小、戴壳、贴钢化膜的人往下调会更跟手，
     * 想减少误触就往上调。默认 **33dp**（原生值）。
     */
    const val DEFAULT_SIDEBAR_INWARD_THRESHOLD_DP = 33
    const val MIN_SIDEBAR_INWARD_THRESHOLD_DP = 20
    const val MAX_SIDEBAR_INWARD_THRESHOLD_DP = 60

    /** 列表每行高度：密一点能多放几项，松一点更好点。 */
    const val SIDEBAR_ROW_HEIGHT_DP = 44f
    const val MIN_SIDEBAR_ROW_HEIGHT_DP = 44
    const val MAX_SIDEBAR_ROW_HEIGHT_DP = 72

    /** 列表宽度：长应用名需要更宽，窄一点更不挡内容。 */
    const val SIDEBAR_PANEL_WIDTH_DP = 120f
    const val MIN_SIDEBAR_PANEL_WIDTH_DP = 120
    const val MAX_SIDEBAR_PANEL_WIDTH_DP = 220

    /** 一屏最多几行：超出的部分靠上下拖动滚动。 */
    const val SIDEBAR_MAX_VISIBLE_ROWS = 6
    const val MIN_SIDEBAR_MAX_VISIBLE_ROWS = 3
    const val MAX_SIDEBAR_MAX_VISIBLE_ROWS = 12

    /** 背景不透明度默认 94%：与 0xF0 的老面板底色一致，升级后观感不变。 */
    const val SIDEBAR_PANEL_ALPHA = 94
    const val MIN_SIDEBAR_PANEL_ALPHA = 0
    const val MAX_SIDEBAR_PANEL_ALPHA = 100

    /**
     * 整条侧边栏的不透明度默认 100（与老版本一致）。
     *
     * 下限取 10 而不是 0：拉到 0 时窗口还在、还能吃触摸，屏幕上却什么都看不见，
     * 用户会当成"模块坏了"。10% 已经淡到只剩一层影子，够用且不会自我迷惑。
     */
    const val SIDEBAR_CONTENT_ALPHA = 100
    const val MIN_SIDEBAR_CONTENT_ALPHA = 10
    const val MAX_SIDEBAR_CONTENT_ALPHA = 100

    /**
     * 启动延时默认 0：抬手即启动，与原生侧边栏一致。
     *
     * 想防"蹭一下"误触可以调到 100–200ms；最大值 300ms，再长正常操作就会觉得迟钝。
     */
    const val SIDEBAR_SETTLE_MS = 0
    const val MIN_SIDEBAR_SETTLE_MS = 0
    const val MAX_SIDEBAR_SETTLE_MS = 300

    /**
     * 面板弹出 / 收起的时长（毫秒）。
     *
     * 原生走 miuix folme，实测 0.17–0.21s，取中值 **190ms**。调短更干脆，
     * 调长更柔和；两种方向用同一个值，开关看起来才是同一个动作的正反放。
     */
    const val KEY_SIDEBAR_ANIM_MS = "sidebar_anim_ms_v1"
    const val SIDEBAR_ANIM_MS = 190
    const val MIN_SIDEBAR_ANIM_MS = 120
    const val MAX_SIDEBAR_ANIM_MS = 300

    /**
     * 是否在列表首行显示搜索入口。
     *
     * 默认开。应用很少（一屏能看完）时可以关掉，省一行高度给列表。
     * 关闭后按字母键、点列表空白处都不会进搜索。
     */
    const val KEY_SIDEBAR_SEARCH_ENTRY = "sidebar_search_entry_v1"
    const val DEFAULT_SIDEBAR_SEARCH_ENTRY = true

    /**
     * 侧边条除置顶项之外的排序方式：开 = 按使用频率（默认），关 = 按名称。
     *
     * 频率来自系统前台时长 + 本地点击次数（见 [SideBarUsageStore]）。关掉后
     * 顺序稳定可预期，适合"靠位置记忆找应用"的人。
     */
    const val KEY_SIDEBAR_USAGE_SORT = "sidebar_usage_sort_v1"
    const val DEFAULT_SIDEBAR_USAGE_SORT = true

    /** 清空侧边条的本地使用记录：由设置页下发，system_server 侧的文件只有它能写。 */
    const val ACTION_CLEAR_SIDEBAR_USAGE =
        "io.github.fdmdf.hyperside.action.CLEAR_SIDEBAR_USAGE"

    /**
     * 侧边条列表图标直径（dp），与扇形的「图标大小」独立。
     *
     * 列表行高默认 44dp，图标取 32dp 时上下各留 6dp；调大要同时留意行高，
     * 超出部分会被裁切，所以上限只到 56。
     */
    const val KEY_SIDEBAR_ICON_SIZE_DP = "sidebar_icon_size_dp_v1"
    const val SIDEBAR_ICON_SIZE_DP = 32
    const val MIN_SIDEBAR_ICON_SIZE_DP = 32
    const val MAX_SIDEBAR_ICON_SIZE_DP = 56

    /** 侧边条默认只在右侧显示，避免与左侧边缘返回手势抢区域。 */
    val DEFAULT_SIDEBAR_SIDES = SideBarSides.Right

    /**
     * 常驻把手的窗口宽度：比可见细条宽得多，否则按不中。
     *
     * **必须 ≥ 系统边缘手势条的宽度**（`GestureStubView` 在 1200px 宽的屏上是 62px，
     * 1440px 上是 82px）。原生侧边栏用 32dp（`sidebar_width_vertical`，@3x = 96px），
     * 这里照抄同一个数：贴边距离为 0 时窗口从屏幕最边缘起算，宽度盖住手势条，
     * 层级再高一层（29 vs 28），边缘那一下才会落在把手上而不是返回手势上。
     */
    const val SIDEBAR_HANDLE_TOUCH_WIDTH_DP = 32
    /** 可见细条本身的宽度，视觉上只是一道浅色竖线。 */
    const val SIDEBAR_HANDLE_BAR_WIDTH_DP = 3f
    /** 早期版本的固定长按时长；仅用于读取旧配置时的默认回退。 */
    const val SIDEBAR_HANDLE_DRAG_HOLD_MS = 420L
    /**
     * 把手在屏幕上的默认相对位置：屏幕上段（约 28%）。
     *
     * 不是垂直居中。`GestureStubView` 把自己声明为可触摸的区域是**屏幕下部**
     * 那条边：`updateTouchRegion()` 里 `top = 0.4 × 屏高 − 25dp`、`bottom = 屏高 − 25dp`
     * （`mGestureTouchHeight = 屏高 × 0.6`）。排在 0.5 正好躺在这个区间里，只能靠层号压制；
     * 默认排在 0.28，是让"装完第一次看到它"时不与返回手势重叠，属于出厂位置而非约束。
     *
     * 用户拖动的位置不做手势区限制（只有窗口类型被系统降级时才夹取），
     * 拖到哪就停在哪。
     *
     * 换算：窗口顶 = `0.28 × (屏高 − 把手高) + 0`，窗口底约 `0.28 × 屏高 + 0.72 × 把手高`，
     * 对 2670px 高的屏约 879px，手势区顶在 993px，余量 114px。
     *
     * 用户已经拖过的位置存在本地，不受这个默认值影响。
     */
    const val DEFAULT_SIDEBAR_HANDLE_FRACTION = 0.28f
    /** 把手位置落在 system_server 自己的文件里，不进配置同步（设置进程写不了 system 数据）。 */
    const val SIDEBAR_HANDLE_STORE = "hyper_side_sidebar_state"

    /** 左右把手各存一份纵向比例：共用一份时，动过右边再锁屏解锁，左边会跑到右边的高度。 */
    const val KEY_SIDEBAR_HANDLE_FRACTION_LEFT = "handle_fraction_left"
    const val KEY_SIDEBAR_HANDLE_FRACTION_RIGHT = "handle_fraction_right"

    /**
     * 竖屏 / 横屏各存一份纵向比例：同一比例在两种方向下对应完全不同的物理位置
     * （竖屏 2400px 与横屏 1080px 差一倍多），共用一份会导致横竖切换时把手跳到
     * 不想要的高度。4.0.1 起按方向分键，竖屏和横屏的位置互不影响。
     */
    const val KEY_SIDEBAR_HANDLE_FRACTION_LEFT_PORTRAIT = "handle_fraction_left_portrait"
    const val KEY_SIDEBAR_HANDLE_FRACTION_LEFT_LANDSCAPE = "handle_fraction_left_landscape"
    const val KEY_SIDEBAR_HANDLE_FRACTION_RIGHT_PORTRAIT = "handle_fraction_right_portrait"
    const val KEY_SIDEBAR_HANDLE_FRACTION_RIGHT_LANDSCAPE = "handle_fraction_right_landscape"

    /** 3.5.26 及以前的单键，只用于迁移读取，不再写入（降级后仍可用）。 */
    const val KEY_SIDEBAR_HANDLE_FRACTION = "handle_fraction"

    /**
     * 拖动换边后的本地覆盖：[SideBarSides.storedValue]，只可能是左或右。
     *
     * 与 [KEY_SIDEBAR_SIDE_OVERRIDE_BASE] 配对使用：后者记下"设覆盖时配置是哪一侧"，
     * 用来分辨"用户在设置页改过"还是"配置没动"。解析见 `SideBarSideResolver`。
     */
    const val KEY_SIDEBAR_SIDE_OVERRIDE = "handle_side_override"
    const val KEY_SIDEBAR_SIDE_OVERRIDE_BASE = "handle_side_override_base"

    /**
     * 侧边条应用的使用次数（本地记录，补 `UsageStatsManager` 读不到时的排序依据）。
     *
     * 与把手位置同样落在 system_server 自己的文件里：写入方是 hook 进程，
     * 模块配置那边只有设置应用写得进去。
     */
    const val SIDEBAR_USAGE_STORE = "hyper_side_usage_state"
    const val KEY_SIDEBAR_USAGE_HISTORY = "sidebar_usage_history_v1"
    const val SIDEBAR_PANEL_PADDING_DP = 6f
    const val SIDEBAR_PANEL_MARGIN_DP = 6f
    /** 往内拖动多少才认作「拉出侧边条」的旧默认值，现由设置项接管。 */
    const val SIDEBAR_INWARD_THRESHOLD_DP = 18f

    fun coerceSidebarEdgeOffsetDp(value: Int): Int =
        value.coerceIn(MIN_SIDEBAR_EDGE_OFFSET_DP, MAX_SIDEBAR_EDGE_OFFSET_DP)

    fun coerceSidebarHandleLengthDp(value: Int): Int =
        value.coerceIn(MIN_SIDEBAR_HANDLE_LENGTH_DP, MAX_SIDEBAR_HANDLE_LENGTH_DP)

    fun coerceSidebarHandleHoldMs(value: Int): Int =
        value.coerceIn(MIN_SIDEBAR_HANDLE_HOLD_MS, MAX_SIDEBAR_HANDLE_HOLD_MS)

    fun coerceSidebarInwardThresholdDp(value: Int): Int =
        value.coerceIn(MIN_SIDEBAR_INWARD_THRESHOLD_DP, MAX_SIDEBAR_INWARD_THRESHOLD_DP)

    fun coerceSidebarRowHeightDp(value: Int): Int =
        value.coerceIn(MIN_SIDEBAR_ROW_HEIGHT_DP, MAX_SIDEBAR_ROW_HEIGHT_DP)

    fun coerceSidebarPanelWidthDp(value: Int): Int =
        value.coerceIn(MIN_SIDEBAR_PANEL_WIDTH_DP, MAX_SIDEBAR_PANEL_WIDTH_DP)

    fun coerceSidebarMaxVisibleRows(value: Int): Int =
        value.coerceIn(MIN_SIDEBAR_MAX_VISIBLE_ROWS, MAX_SIDEBAR_MAX_VISIBLE_ROWS)

    fun coerceSidebarPanelAlpha(value: Int): Int =
        value.coerceIn(MIN_SIDEBAR_PANEL_ALPHA, MAX_SIDEBAR_PANEL_ALPHA)

    fun coerceSidebarContentAlpha(value: Int): Int =
        value.coerceIn(MIN_SIDEBAR_CONTENT_ALPHA, MAX_SIDEBAR_CONTENT_ALPHA)

    fun coerceSidebarSettleMs(value: Int): Int =
        value.coerceIn(MIN_SIDEBAR_SETTLE_MS, MAX_SIDEBAR_SETTLE_MS)

    fun coerceSidebarAnimMs(value: Int): Int =
        value.coerceIn(MIN_SIDEBAR_ANIM_MS, MAX_SIDEBAR_ANIM_MS)

    fun coerceSidebarIconSizeDp(value: Int): Int =
        value.coerceIn(MIN_SIDEBAR_ICON_SIZE_DP, MAX_SIDEBAR_ICON_SIZE_DP)

    fun coerceCornerTriggerRangeDp(value: Int): Int =
        value.coerceIn(MIN_CORNER_TRIGGER_RANGE_DP, MAX_CORNER_TRIGGER_RANGE_DP)

    fun coerceRadialHitRangeDp(value: Int): Int =
        value.coerceIn(MIN_RADIAL_HIT_RANGE_DP, MAX_RADIAL_HIT_RANGE_DP)

    fun coerceRadialIconSizeDp(value: Int): Int =
        value.coerceIn(MIN_RADIAL_ICON_SIZE_DP, MAX_RADIAL_ICON_SIZE_DP)

    fun coerceZoomMaxWindowCount(value: Int): Int =
        value.coerceIn(MIN_ZOOM_MAX_WINDOW_COUNT, MAX_ZOOM_MAX_WINDOW_COUNT)

    fun coerceShadePercent(value: Int): Int =
        value.coerceIn(MIN_SHADE_PERCENT, MAX_SHADE_PERCENT)


    /** 黑名单包名：换行分隔，逐条校验，最多 200 条。 */
    fun decodePackages(raw: String?): List<String> =
        raw.orEmpty()
            .lineSequence()
            .map { it.trim() }
            .filter { PACKAGE_PATTERN.matches(it) }
            .distinct()
            .take(MAX_BLACKLIST_PACKAGES)
            .toList()

    fun encodePackages(packages: List<String>): String =
        packages
            .filter { PACKAGE_PATTERN.matches(it) }
            .distinct()
            .take(MAX_BLACKLIST_PACKAGES)
            .joinToString("\n")

    private val PACKAGE_PATTERN = Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")
    private const val MAX_BLACKLIST_PACKAGES = 200
}
