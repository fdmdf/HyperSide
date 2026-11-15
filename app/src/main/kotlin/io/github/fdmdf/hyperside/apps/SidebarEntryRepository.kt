package io.github.fdmdf.hyperside.apps

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class SidebarCatalogStatus { Idle, Loading, Ready, Unavailable }

internal data class SidebarCatalogState(
    val entries: List<SelectableEntry> = emptyList(),
    val status: SidebarCatalogStatus = SidebarCatalogStatus.Idle,
)

/**
 * HyperOS 版的"侧边栏目录"占位实现。
 *
 * ColorOS 版通过 Binder 向智能侧边栏要一份「工具 / 快捷方式 / 分身」目录；
 * HyperOS 没有对应服务，因此这里直接返回空目录且状态为 [SidebarCatalogStatus.Ready]，
 * 设置页只剩「应用」一组，不会显示成"目录不可用"的报错卡片。
 */
internal class SidebarEntryRepository(
    @Suppress("UNUSED_PARAMETER") context: Context,
) {
    private val mutableState = MutableStateFlow(SidebarCatalogState(status = SidebarCatalogStatus.Ready))
    val state = mutableState.asStateFlow()

    fun refresh() {
        mutableState.value = SidebarCatalogState(status = SidebarCatalogStatus.Ready)
    }

    fun cancel() = Unit
}
