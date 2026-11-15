package io.github.fdmdf.hyperside.framework

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Process
import android.util.Log
import io.github.fdmdf.hyperside.HyperSideApplication
import io.github.fdmdf.hyperside.config.ModulePreferences
import io.github.fdmdf.hyperside.config.SideBarSides

/**
 * 接收"把手被拖到另一侧"，把新的一侧写回模块配置。
 *
 * 为什么要兜这一圈：拖动换边发生在 system_server（hook 进程），而模块配置只有
 * 设置应用写得进去——远端偏好对 hook 是只读的。不同步回去的后果是设置页的
 * 「侧边条触发位置」永远停在拖之前那一侧，用户会认为设置坏了。
 *
 * 两条写入路径，缺一不可：
 *
 * 1. **直接写偏好文件**：应用没在跑、也没连上框架时，这是唯一能落盘的办法。
 *    下一次 `FrameworkConnectionRepository` 探测连接时会把这份值读成权威快照。
 * 2. **顺带叫一次 [FrameworkConnectionRepository.setSidebarSides]**：应用正在运行、
 *    且已经连上时，它会把内存里的快照一起更新——否则用户之后改任何别的设置，
 *    提交的还是旧的那一份，刚写进去的侧边又被盖回去。
 *
 * 安全：只有 system uid 发来的才认。发送方在 `HyperOsSideBarController` 里
 * 用 `shareIdentity` 广播，接收方才能读到真实的 sentFromUid。
 */
class SideBarSideAdoptedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ModulePreferences.ACTION_SIDEBAR_SIDE_DRAGGED) return
        // 导出接收器：任何应用都能发这条广播，只认 system_server 那一个。
        if (sentFromUid != Process.SYSTEM_UID) {
            Log.w(TAG, "HYPEROS_SIDEBAR_SIDE_REJECTED_UID_" + sentFromUid)
            return
        }
        val sides =
            SideBarSides.fromStoredValue(
                intent.getIntExtra(ModulePreferences.EXTRA_SIDEBAR_SIDE, SideBarSides.Both.storedValue),
            )
        // 换边的结果只可能是"只留一侧"；Both 是解析失败的回退值，直接丢。
        if (sides == SideBarSides.Both) return
        runCatching {
            context
                .getSharedPreferences(ModulePreferences.GROUP, Context.MODE_PRIVATE)
                .edit()
                .putInt(ModulePreferences.KEY_SIDEBAR_SIDES, sides.storedValue)
                .apply()
        }.onFailure { Log.w(TAG, "HYPEROS_SIDEBAR_SIDE_PERSIST_FAILED", it) }
        val application = context.applicationContext as? HyperSideApplication
        // 没连上框架时这是空操作（updateSettings 会直接返回），落盘那份仍然有效。
        application?.frameworkConnectionRepository?.setSidebarSides(sides)
        Log.i(TAG, "HYPEROS_SIDEBAR_SIDE_ADOPTED_" + sides.name)
    }

    private companion object {
        const val TAG = "HyperSide"
    }
}
