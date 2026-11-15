package io.github.fdmdf.hyperside.framework

import androidx.compose.runtime.Immutable
import io.github.fdmdf.hyperside.config.ModuleSettingsSnapshot

@Immutable
internal data class FrameworkConnectionState(
    val status: FrameworkConnectionStatus = FrameworkConnectionStatus.Waiting,
    val frameworkName: String? = null,
    val frameworkVersion: String? = null,
    val apiVersion: Int? = null,
    val settings: ModuleSettingsSnapshot = ModuleSettingsSnapshot(),
    val grantedScopes: Set<String> = emptySet(),
    val isUpdating: Boolean = false,
    val isRequestingScope: Boolean = false,
    val issue: FrameworkConnectionIssue? = null,
) {
    val moduleEnabled: Boolean
        get() = settings.enabled

    val missingScopes: Set<String>
        get() = REQUIRED_SCOPES - grantedScopes

    val canChangeSettings: Boolean
        get() =
            status == FrameworkConnectionStatus.Connected &&
                !isUpdating &&
                !isRequestingScope &&
                missingScopes.isEmpty()

    /**
     * 与 [canChangeSettings] 的区别是忽略 [isUpdating]。
     *
     * 每次写入配置都会短暂置起 isUpdating，若控件可用性随之翻转，
     * 整页开关会在同一帧内集体变灰再恢复，观感就是页面抖一下。
     * 写入本身在单线程队列里串行执行，不依赖禁用交互来防重。
     */
    val settingsEditable: Boolean
        get() =
            status == FrameworkConnectionStatus.Connected &&
                !isRequestingScope &&
                missingScopes.isEmpty()

    val canRequestScope: Boolean
        get() =
            status == FrameworkConnectionStatus.Connected &&
                !isUpdating &&
                !isRequestingScope &&
                missingScopes.isNotEmpty()

    companion object {
        /**
         * 本模块只跑在 system_server 里，因此只需要一个作用域。
         *
         * 上游要求 system + SystemUI + 智能侧边栏，是因为它分别在这三个进程里挂了钩子；
         * HyperOS 版的输入拦截、浮层、启动全部收在 system_server，多要的进程只会让
         * LSPosed 里出现永远勾不上的空槽（模块用 scope.list 固定作用域，用户改不了）。
         */
        val REQUIRED_SCOPES: Set<String> = linkedSetOf("system")

        /**
         * 把框架报上来的作用域名收敛成本模块使用的名字。
         *
         * 不同框架/版本对 system_server 的叫法不一致（system / android / system_server），
         * 直接字符串比较会让作用域永远显示"缺少"，进而把总开关锁死。
         */
        fun normalizeScope(scope: String): String? =
            when (scope) {
                "system", "android", "system_server" -> "system"
                else -> scope.takeIf { it in REQUIRED_SCOPES }
            }
    }
}

internal enum class FrameworkConnectionStatus {
    Waiting,
    Connected,
    Incompatible,
    Error,
}

internal enum class FrameworkConnectionIssue {
    ServiceApiTooOld,
    RemoteCapabilityMissing,
    SystemCapabilityMissing,
    MultipleServices,
    ConnectionFailed,
    WriteFailed,
    ScopeRequestFailed,
}
