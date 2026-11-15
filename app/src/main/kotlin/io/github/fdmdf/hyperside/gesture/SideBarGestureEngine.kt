package io.github.fdmdf.hyperside.gesture

/**
 * 侧边条的手势状态机。
 *
 * 与扇形不同，这里没有"角区判定"：触摸是从把手窗口直接进来的，位置已经确定了左右。
 * 因此只做两件事——判断有没有把把手往里拉够（[SideBarGestureConfig.inwardThreshold]），
 * 以及把手指 Y 交给绘制层换算成第几行。
 *
 * 抢流不需要：把手窗口本身就是我们自己的触摸目标，系统收不到这条流。
 */
internal data class SideBarGestureConfig(
    val side: CornerSide,
    val originX: Float,
    val originY: Float,
    val displayWidth: Float,
    val displayHeight: Float,
    val itemCount: Int,
    val density: Float,
    val inwardThreshold: Float,
)

internal class SideBarGestureEngine {
    var phase: GesturePhase = GesturePhase.Idle
        private set
    var selectedIndex: Int? = null
        private set

    private var pointerId = -1
    private var config: SideBarGestureConfig? = null
    private var claimed = false

    fun down(pointerId: Int, x: Float, y: Float, next: SideBarGestureConfig): GestureAction {
        reset()
        this.pointerId = pointerId
        this.config = next
        phase = GesturePhase.Armed
        return GestureAction.PassThrough
    }

    fun move(pointerId: Int, x: Float, y: Float): GestureAction {
        val active = config ?: return GestureAction.PassThrough
        // **不按手指数作废手势**。原生 `com.miui.dock.sidebar.h#onTouch` 从头到尾
        // 只用 `getRawX()/getRawY()`，既不读 pointerId 也不看指针个数；侧边条又贴在
        // 屏幕边缘，快速甩出时拇指根部、另一只手指碰到屏幕都会让 `getPointerId(0)`
        // 换成另一根手指。早先这里 `pointerId != this.pointerId` 就直接 `cancel()`，
        // 上层收到 `GestureAction.Cancel` 立刻收起面板——这就是"快甩偶尔缩回"的来源。
        // 现在只把主指针换成新的，进度与判定照常按坐标推进。
        if (pointerId != this.pointerId) this.pointerId = pointerId
        if (!claimed) {
            val inward = if (active.side == CornerSide.Left) x - active.originX else active.originX - x
            if (inward < active.inwardThreshold) return GestureAction.PassThrough
            claimed = true
            phase = GesturePhase.Revealing
            return GestureAction.Activate(active.side, active.originX, active.originY, x, y)
        }
        phase = GesturePhase.Selecting
        return GestureAction.Update(active.side, x, y)
    }

    fun up(pointerId: Int): GestureAction {
        // 同 [move]：抬手的是哪一根都收尾。原生对 ACTION_POINTER_UP 也会走收尾分支
        // （它用未掩码的 `getAction()`，2 以外全落到通用逻辑），所以这里不挑指针。
        if (!claimed) {
            reset()
            return GestureAction.PassThrough
        }
        val selection = selectedIndex
        clearTracking(GesturePhase.Committing)
        return GestureAction.Commit(selection)
    }

    fun cancel(): GestureAction {
        val wasClaimed = claimed
        clearTracking(if (wasClaimed) GesturePhase.Cancelling else GesturePhase.Idle)
        return if (wasClaimed) GestureAction.Cancel else GestureAction.PassThrough
    }

    fun setSelection(index: Int?) {
        if (claimed) selectedIndex = index
    }

    val isClaimed: Boolean
        get() = claimed

    private fun reset() {
        clearTracking(GesturePhase.Idle)
    }

    private fun clearTracking(nextPhase: GesturePhase) {
        phase = nextPhase
        selectedIndex = null
        pointerId = -1
        config = null
        claimed = false
    }
}
