package io.github.fdmdf.hyperside.gesture

/**
 * 系统手势监视器"要不要抢流"的判定。
 *
 * 监视器看得到整屏输入，所以判断必须保守：多抢一次，用户就是在正常应用里
 * 点了一下、什么都没发生。这里只做两件事——够远、且不是纯垂直上滑。
 *
 * 阈值单位是**像素**，由调用方传进来。3.5.16 及以前硬编码 `6f` 当像素用，
 * 在 3x 屏上只有 2dp：手指落进角区后轻微抖动就满足条件，整条事件流被
 * `pilferPointers()` 拿走，页面上的点击被吞。现在传 `scaledTouchSlop`（约 8dp），
 * 与系统判定"这是一次滑动而不是点击"用的是同一把尺子。
 */
internal object CornerPilferPolicy {
    /**
     * 垂直位移超过内向位移的这个倍数，就认为用户在"往上滑"而不是"往里拉"。
     *
     * 纯垂直上滑要留给系统（回桌面 / 进多任务），所以 3 倍是宽松边界：
     * 斜着往上拉依然算侧边栏手势。
     */
    const val VERTICAL_ABORT_RATIO = 3f

    /**
     * @param moved 从按下点到当前点的直线距离（px）
     * @param minMove 最小位移（px），一般传 touchSlop
     * @param inward 朝屏幕内侧的水平位移（px），右侧起手时已取正
     * @param upward 向上的垂直位移（px，向下为负）
     */
    fun shouldPilfer(
        moved: Float,
        minMove: Float,
        inward: Float,
        upward: Float,
    ): Boolean {
        if (!moved.isFinite()) return false
        // minMove 传 0 或非法值时也不能变成"按下即抢"：至少要有 1px 的位移，
        // 否则一次纯点击（DOWN 后位置不变）就会被判成手势。
        val threshold = if (minMove.isFinite() && minMove > 0f) minMove else 1f
        if (moved < threshold) return false
        // upward 为负（往下拉）时这个比较恒不成立，等价于"不做垂直否决"。
        if (upward > inward * VERTICAL_ABORT_RATIO) return false
        return true
    }
}
