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
         * 注入点已从 system_server 迁移到小米安全中心（`com.miui.securitycenter`，
         * `sharedUserId = android.uid.system`）。实际工作在它的开机常驻
         * `com.miui.securitycenter.remote` 进程。
         *
         * 因此模块只需要这一个作用域。`scope.list` 用 staticScope 固定了它，
         * LSPosed 里用户不可改动。
         */
        val REQUIRED_SCOPES: Set<String> = linkedSetOf("com.miui.securitycenter")

        /**
         * 把框架报上来的作用域名收敛成本模块使用的名字。
         *
         * 框架/版本对 system_server 的叫法不一致（system / android / system_server），
         * 也可能带 userId 后缀（如 `com.miui.securitycenter/1000`）。这里统一剥成
         * 裸包名再比较，避免字符串差异把总开关锁死。
         */
        fun normalizeScope(scope: String): String? {
            val bare = scope.substringBefore(':').substringBefore('/').trim()
            return when {
                bare == "com.miui.securitycenter" -> "com.miui.securitycenter"
                bare == "system" || bare == "android" || bare == "system_server" -> "system"
                else -> null
            }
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
