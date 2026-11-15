package io.github.fdmdf.hyperside.window

/**
 * 列表窗口的触摸门禁：决定一次 `UP`/`CANCEL` 该不该被当真。
 *
 * 为什么需要这一层：列表窗口平时是 `FLAG_NOT_TOUCHABLE`，只有在手势结束、列表要留下来
 * 当菜单时才变成可点。切换窗口参数后，InputDispatcher 会按新的 hit-test 重新派发事件，
 * 队列里滞留的尾巴（没有配对 `DOWN` 的 `UP`/`CANCEL`）就可能落到这个刚可点的窗口上。
 *
 * 这些滞留事件落在面板外时，原本会被当成"点了面板外"→ 收起，表现为**列表刚拉出来就
 * 缩回去**。手越快、队列里积压越多，越容易踩到，所以它总在"手势过快"时出现。
 *
 * 判定只用一条事实：**这次触摸序列第一次按下的时刻，是否早于窗口变成可点**。
 * 早于它，说明手指落下去时这个窗口还不吃触摸，这条流不是冲它来的。
 *
 * 刻意**不用"变可点后 N 毫秒内一律忽略"**的时间窗：那会连真实的"点面板外"一起吞掉，
 * 用户看到的就是"点一下没关，得再点一下"。时间窗看起来更保险，实际制造了新毛病。
 *
 * 纯逻辑、不碰 Android API，边界由 `SideBarTouchGateTest` 钉住。
 */
internal class SideBarTouchGate {
    private var sawDown = false
    private var outsideDown = false
    private var armedAtMs = 0L

    /** 窗口刚变成可点：重置会话并记下时刻。 */
    fun arm(nowMs: Long) {
        sawDown = false
        outsideDown = false
        armedAtMs = nowMs
    }

    /**
     * 记录一次 `DOWN`。
     *
     * @param insidePanel 触点是否落在面板矩形内。
     * @return 这次按下是否在面板外（后续 `MOVE` 据此决定要不要参与高亮）。
     */
    fun onDown(insidePanel: Boolean): Boolean {
        sawDown = true
        outsideDown = !insidePanel
        return outsideDown
    }

    /** 当前这次触摸是否从面板外按下。 */
    fun isOutsideDown(): Boolean = outsideDown

    /**
     * 记录一次 `UP`/`CANCEL`。
     *
     * @param downTimeMs 这次触摸序列第一次按下的时刻（`MotionEvent.getDownTime()`）。
     * @return 非 null 表示这条事件应当被丢弃，理由见返回值。
     */
    fun onUpOrCancel(downTimeMs: Long): SideBarTouchDrop? {
        if (!sawDown) {
            // 连 DOWN 都没有：纯滞留的尾巴。
            return SideBarTouchDrop.ORPHAN
        }
        sawDown = false
        if (downTimeMs < armedAtMs) {
            // 手指按下时窗口还不可触摸，这条流是别的窗口的，被转交过来的。
            // 用它判断"点了面板外"会把刚展开的列表关掉。
            outsideDown = false
            return SideBarTouchDrop.STALE
        }
        return null
    }
}

/** 被丢掉的触摸事件属于哪种情况。 */
internal enum class SideBarTouchDrop {
    /** 没有配对 `DOWN` 的孤立事件。 */
    ORPHAN,

    /** 按下发生在窗口变成可点之前，属滞留/转交事件。 */
    STALE,
}
