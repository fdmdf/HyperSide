package io.github.fdmdf.hyperside.platform.hyperos

import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.core.graphics.createBitmap
import io.github.fdmdf.hyperside.config.ModulePreferences
import io.github.fdmdf.hyperside.config.ModuleSettingsSnapshot
import io.github.fdmdf.hyperside.config.PinnedTarget
import io.github.fdmdf.hyperside.platform.AppCatalogSnapshot
import io.github.fdmdf.hyperside.platform.RadialEntry
import io.github.fdmdf.hyperside.platform.SideBarOrder
import io.github.fdmdf.hyperside.platform.SideBarUsageStore
import io.github.fdmdf.hyperside.platform.UsageRanking
import io.github.fdmdf.hyperside.search.AppSearchIndex
import java.text.Collator
import java.util.Locale
import java.util.concurrent.Executor

/**
 * HyperOS 侧的呼出目录。
 *
 * ColorOS 版的目录来自智能侧边栏 Binder（带工具/快捷方式/分身），HyperOS 没有这套东西，
 * 因此这里做两件事：
 * 1. 把扇形/侧边条要显示的条目解析成「标签 + 图标」；
 * 2. 给出「更多」面板的全部应用（即扇形外圈三点格点进去的那一屏）。
 *
 * 取哪几个：
 * 1. 用户在设置里置顶过（pinsSaved 且有内容）→ 扇形严格按用户的顺序取前 [FAN_APPS] 个；
 *    侧边条先放全部置顶项，再按使用频率补上其余应用。
 * 2. 从未配置过 → 按最近一周使用时长取前 6 个，再不足就按名称补齐。
 *    这样首次安装、还没进设置页时呼出也不是空的；此时侧边条与扇形同一份 6 项，
 *    后面同样按频率接上其余应用。
 *
 * 关于"按频率"：名次由 [UsageRanking] 合成两路数据——系统统计（整机、近 30 天前台时长）
 * 与本地记录（本模块里点开过的次数）。后者是兜底：系统统计读不到时，
 * 没有它排序会静默退化成按名称，用户看到的就是"根本没按频率排"。
 *
 * 图标在后台线程烤成 Bitmap 并按目标缓存，手势热路径只读。
 */
internal class HyperOsAppCatalog(
    private val context: Context,
    executor: Executor,
    private val logger: (Int, String, Throwable?) -> Unit,
    private val usageStore: SideBarUsageStore,
    private val publish: (AppCatalogSnapshot) -> Unit,
) {
    private val worker = executor
    private val iconCache = java.util.WeakHashMap<PinnedTarget, Bitmap>()
    /** 面板图标单独缓存：面板一屏上百个应用，没必要按扇形那档尺寸存。 */
    private val panelIconCache = java.util.WeakHashMap<PinnedTarget, Bitmap>()

    /**
     * 图标加载失败时的占位图。
     *
     * 缺图标只该"难看一点"，绝不该让整个应用从侧边条里消失——旧实现 `icon == null` 就
     * `continue`，一个烤图失败的应用会静默缺席，用户看到的是"我明明装了却找不到"。
     * 统一用系统默认活动图标兜底，全进程共用一张位图，不额外占内存。
     */
    private val fallbackIcon: Bitmap by lazy(LazyThreadSafetyMode.NONE) {
        runCatching { context.packageManager.defaultActivityIcon.toBitmap(ICON_SIZE_PX) }
            .getOrElse { createBitmap(ICON_SIZE_PX, ICON_SIZE_PX, Bitmap.Config.ARGB_8888) }
    }

    private val fallbackPanelIcon: Bitmap by lazy(LazyThreadSafetyMode.NONE) {
        runCatching { context.packageManager.defaultActivityIcon.toBitmap(PANEL_ICON_SIZE_PX) }
            .getOrElse { createBitmap(PANEL_ICON_SIZE_PX, PANEL_ICON_SIZE_PX, Bitmap.Config.ARGB_8888) }
    }

    @Volatile
    private var disposed = false

    fun refresh(settings: ModuleSettingsSnapshot, reloadApps: Boolean = true) {
        if (disposed) return
        worker.execute {
            if (disposed) return@execute
            // 线程池里的未捕获异常会直接杀掉 system_server，整段兜住。
            runCatching {
                val entries = buildEntries(settings)
                // 一次枚举出全部可启动应用：侧边条要按频率从**整份**列表里挑，
                // 不能先按名称截断再挑——那样字母序靠后的常用应用（中文名尤其明显）
                // 会连进入排序的资格都没有。
                val collected = collectCandidates()
                val allApps = buildAllApps(collected.candidates)
                val panel = allApps.take(PANEL_SIZE_LIMIT)
                val sidebar = buildSidebarEntries(settings, entries, allApps)
                publish(
                    AppCatalogSnapshot(
                        radialApps = entries,
                        sidebarApps = sidebar,
                        panelApps = panel,
                        settings = settings,
                        builtAtMs = SystemClock.uptimeMillis(),
                    ),
                )
                // 目录规模的诊断：侧边条缺应用时，先看这几个数字对不对得上
                // （LAUNCHER 是桌面同源的来源，EXTRA 是只从 PackageManager 补到的数量）。
                logger(
                    Log.INFO,
                    "HYPEROS_CATALOG_APPS_" + allApps.size + "_SIDEBAR_" + sidebar.size +
                        "_PANEL_" + panel.size + "_LAUNCHER_" + collected.launcherCount +
                        "_EXTRA_" + collected.extraCount,
                    null,
                )
                // 顺手把搜索用的三路键（名称 / 全拼 / 首字母）建好。
                //
                // 这件事必须在这里做：汉字转拼音要对几百个应用名跑一遍 ICU 转写，
                // 放在侧边条手势里是实打实的掉帧。放在 [publish] **之后**：它只影响
                // 搜索的首帧，不该把目录发布往后拖；这里本来就是后台线程，
                // 用户真正敲字时只剩一次 map 查表。
                AppSearchIndex.warm(sidebar.map { it.label })
            }.onFailure { logger(Log.ERROR, "HYPEROS_CATALOG_BUILD_FAILED", it) }
        }
    }

    fun close() {
        disposed = true
    }

    /** 一条候选：组件、显示名，以及来自 LauncherApps 时原始的活动信息（用来取图标）。 */
    private data class AppCandidate(
        val component: ComponentName,
        val label: String,
        val info: LauncherActivityInfo?,
    )

    private data class CandidateSet(
        val candidates: List<AppCandidate>,
        val launcherCount: Int,
        val extraCount: Int,
    )

    /**
     * 汇总本机所有可从桌面启动的应用。
     *
     * 只信 `LauncherApps.getActivityList` 是不够的：它受调用方 UID 的包可见性、
     * 启动器侧的过滤等因素影响，个别在桌面上明明看得见的应用可能不在返回里，
     * 且失败时只是一个空表、没有任何报错——表现就是"侧边条里少了某个应用"。
     * 所以再补两条独立的 PackageManager 路径，按包名合并：
     * 1. `queryIntentActivities(MAIN / LAUNCHER)`：解析桌面入口；
     * 2. `getInstalledApplications()` + `getLaunchIntentForPackage()`：有启动入口的已安装应用。
     *
     * 补源里才出现、LauncherApps 没有返回的应用会各打一条 `HYPEROS_CATALOG_PM_ONLY_<包名>`，
     * 方便确认到底是哪条路把它捡回来的。
     */
    private fun collectCandidates(): CandidateSet {
        val launcherApps = context.getSystemService(LauncherApps::class.java)
        val pm = context.packageManager
        val collator = Collator.getInstance(Locale.getDefault())
        val byPackage = LinkedHashMap<String, AppCandidate>()

        val launcherList =
            launcherApps?.let { launcher ->
                runCatching { launcher.getActivityList(null, Process.myUserHandle()) }
                    .onFailure { logger(Log.WARN, "HYPEROS_CATALOG_LAUNCHER_QUERY_FAILED", it) }
                    .getOrNull()
            }.orEmpty()
        // 同一包有多个桌面入口时按名称序取第一个，结果确定、与旧实现一致。
        val launcherSorted = launcherList.sortedWith { a, b -> collator.compare(labelOf(a), labelOf(b)) }
        for (info in launcherSorted) {
            val packageName = info.componentName.packageName
            if (packageName == context.packageName) continue
            byPackage.putIfAbsent(
                packageName,
                AppCandidate(info.componentName, labelOf(info), info),
            )
        }
        val launcherCount = byPackage.size

        // 源 2：PackageManager 解析桌面入口。
        val resolved =
            runCatching {
                pm.queryIntentActivities(
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
                    0,
                )
            }.onFailure { logger(Log.WARN, "HYPEROS_CATALOG_RESOLVE_FAILED", it) }
                .getOrNull()
                .orEmpty()
        for (resolveInfo in resolved) {
            val activity = resolveInfo.activityInfo ?: continue
            val packageName = activity.packageName ?: continue
            if (packageName == context.packageName || byPackage.containsKey(packageName)) continue
            byPackage[packageName] =
                AppCandidate(
                    component = ComponentName(activity.packageName, activity.name),
                    label = labelOf(resolveInfo, activity),
                    info = null,
                )
            logger(Log.INFO, "HYPEROS_CATALOG_PM_ONLY_" + packageName, null)
        }

        // 源 3：已安装应用里有启动入口的那些。
        val installed =
            runCatching { pm.getInstalledApplications(0) }
                .onFailure { logger(Log.WARN, "HYPEROS_CATALOG_INSTALLED_FAILED", it) }
                .getOrNull()
                .orEmpty()
        for (application in installed) {
            val packageName = application.packageName ?: continue
            if (packageName == context.packageName || byPackage.containsKey(packageName)) continue
            val launch =
                runCatching { pm.getLaunchIntentForPackage(packageName) }.getOrNull() ?: continue
            val component =
                launch.component
                    ?: runCatching { launch.resolveActivity(pm) }.getOrNull()
                    ?: continue
            byPackage[packageName] =
                AppCandidate(
                    component = component,
                    label = labelOf(application),
                    info = null,
                )
            logger(Log.INFO, "HYPEROS_CATALOG_PM_ONLY_" + packageName, null)
        }

        val sorted =
            byPackage.values.sortedWith { first, second ->
                collator.compare(first.label, second.label)
            }
        return CandidateSet(
            candidates = sorted,
            launcherCount = launcherCount,
            extraCount = byPackage.size - launcherCount,
        )
    }

    private fun buildEntries(settings: ModuleSettingsSnapshot): List<RadialEntry> {
        val pins = settings.pinnedTargets.filterIsInstance<PinnedTarget.App>()
        if (settings.pinsSaved && pins.isNotEmpty()) {
            return pins.take(FAN_APPS).mapNotNull(::entryOfPin)
        }
        return defaultEntries(FAN_APPS)
    }

    /**
     * 侧边条目录 = 置顶项（按用户顺序）+ 其余全部应用（按使用频率）。
     *
     * 置顶只决定"谁排最前"，不再决定"列表里有什么"：用户只置顶 3 个，侧边条依然能翻到
     * 整机应用；从未置顶过的新用户也一样，前 6 个是扇形同样用的最近使用项，后面按频率接上。
     *
     * 排序发生在截断**之前**：先对整份应用列表排名次，再取前 [SIDEBAR_SIZE_LIMIT] 个。
     * 反过来做的话，超出上限时被丢掉的会是"名称排在最后"的应用，而不是最不常用的。
     *
     * 图标直接复用 [allApps] 的条目（同为 96px 缓存），不额外占内存；
     * 置顶项仍走 [entryOfPin] 的高分辨率图标，因为它们在扇形里也会显示。
     */
    private fun buildSidebarEntries(
        settings: ModuleSettingsSnapshot,
        fanEntries: List<RadialEntry>,
        allApps: List<RadialEntry>,
    ): List<RadialEntry> {
        val pins = settings.pinnedTargets.filterIsInstance<PinnedTarget.App>()
        val pinnedEntries =
            if (settings.pinsSaved && pins.isNotEmpty()) {
                pins.mapNotNull(::entryOfPin)
            } else {
                fanEntries
            }
        val byPackage =
            HashMap<String, RadialEntry>(pinnedEntries.size + allApps.size)
        for (entry in pinnedEntries) {
            val key = packageOf(entry) ?: continue
            byPackage[key] = entry
        }
        for (entry in allApps) {
            val key = packageOf(entry) ?: continue
            byPackage.putIfAbsent(key, entry)
        }
        // 关闭「按使用频率排序」时传空名次表：SideBarOrder 会退回 allKeys 的原始顺序
        // （即名称排序），位置稳定可预期。
        val rank = if (settings.sidebarUsageSort) usageRank() else emptyMap()
        val keys =
            SideBarOrder.merge(
                pinnedKeys = pinnedEntries.mapNotNull(::packageOf),
                allKeys = allApps.mapNotNull(::packageOf),
                rank = rank,
                limit = SIDEBAR_SIZE_LIMIT,
            )
        return keys.mapNotNull(byPackage::get)
    }

    private fun packageOf(entry: RadialEntry): String? =
        (entry.target as? PinnedTarget.App)?.packageName

    /**
     * 名次表：系统统计（近 [RANK_WINDOW_MS] 天前台时长）优先，本地记录补后排。
     *
     * 用日粒度而不是周粒度，是因为侧边条要排上百个应用——周桶只有一个数，
     * 日桶能顺带把"最近还在用"的应用顶上来，隔了一周没开的自然会沉下去。
     */
    private fun usageRank(): Map<String, Int> {
        val history = runCatching { usageStore.entries() }.getOrDefault(emptyMap())
        val system = systemForegroundMs()
        val rank =
            UsageRanking.rank(
                systemForegroundMs = system,
                launches = history.mapValues { it.value.count },
                lastUsedMs = history.mapValues { it.value.lastUsedMs },
            )
        // 只在真正构建时打一条：排序出问题时，先看这两个数字是不是 0。
        logger(
            Log.DEBUG,
            "HYPEROS_USAGE_RANK_SYSTEM_" + system.size + "_LOCAL_" + history.size +
                "_RANKED_" + rank.size,
            null,
        )
        return rank
    }

    private fun systemForegroundMs(): Map<String, Long> {
        val usage = context.getSystemService(UsageStatsManager::class.java) ?: return emptyMap()
        val now = System.currentTimeMillis()
        val stats =
            runCatching {
                usage.queryUsageStats(
                    UsageStatsManager.INTERVAL_DAILY,
                    now - RANK_WINDOW_MS,
                    now,
                ).orEmpty()
            }.getOrElse { emptyList() }
        if (stats.isEmpty()) return emptyMap()
        val totals = HashMap<String, Long>(stats.size)
        for (stat in stats) {
            val packageName = stat.packageName ?: continue
            totals[packageName] = (totals[packageName] ?: 0L) + stat.totalTimeInForeground
        }
        return totals.filterValues { it > 0L }
    }

    /** 首次使用：按最近一周使用时长排序，取前 [limit] 个；不足则按名称补齐。 */
    private fun defaultEntries(limit: Int): List<RadialEntry> {
        val launcherApps = context.getSystemService(LauncherApps::class.java)
        val all =
            runCatching { launcherApps?.getActivityList(null, Process.myUserHandle()).orEmpty() }
                .getOrElse { emptyList() }
        if (all.isEmpty()) return emptyList()
        val ranked = rankByUsage(all)
        val collator = Collator.getInstance(Locale.getDefault())
        val remaining = all.sortedWith { a, b -> collator.compare(labelOf(a), labelOf(b)) }
        val picked = LinkedHashMap<String, LauncherActivityInfo>()
        for (info in ranked + remaining) {
            picked.putIfAbsent(info.componentName.packageName, info)
            if (picked.size >= limit) break
        }
        return picked.values.mapNotNull { info ->
            val target = PinnedTarget.App(info.componentName.packageName, info.componentName.className)
            entryFor(target, info, labelOf(info))
        }
    }

    private fun rankByUsage(all: List<LauncherActivityInfo>): List<LauncherActivityInfo> {
        val usage = context.getSystemService(UsageStatsManager::class.java) ?: return emptyList()
        val now = System.currentTimeMillis()
        val stats =
            runCatching {
                usage.queryUsageStats(UsageStatsManager.INTERVAL_WEEKLY, now - WEEK_MS, now).orEmpty()
            }.getOrElse { emptyList() }
        if (stats.isEmpty()) return emptyList()
        val order =
            stats
                .filter { it.totalTimeInForeground > 0 }
                .sortedByDescending { it.totalTimeInForeground }
                .map { it.packageName }
                .distinct()
        val byPackage = all.groupBy { it.componentName.packageName }
        return order.mapNotNull { byPackage[it]?.firstOrNull() }
    }

    /**
     * 把候选列表解析成「标签 + 图标」，一个都不丢。
     *
     * 旧实现遇到图标烤不出来（`loadIcon == null`）就 `continue`——这条路径没有任何日志，
     * 应用从目录里凭空消失。现在改为保留条目、图标用系统默认活动图标兜底，并打一条
     * `HYPEROS_CATALOG_ICON_MISSING_<包名>` 供排查。
     *
     * 侧边条与「更多」面板共用这一份：[panel] 是它的前 [PANEL_SIZE_LIMIT] 项，
     * 侧边条则拿整份去排名次——两边用的是同一批 Bitmap，不额外占堆。
     */
    private fun buildAllApps(candidates: List<AppCandidate>): List<RadialEntry> {
        val result = ArrayList<RadialEntry>(candidates.size)
        for (candidate in candidates) {
            val packageName = candidate.component.packageName
            if (packageName == context.packageName) continue
            val target = PinnedTarget.App(packageName, candidate.component.className)
            val cached = panelIconCache[target]
            val icon = cached ?: loadIcon(candidate.info, target, PANEL_ICON_SIZE_PX)
            if (icon != null) {
                panelIconCache[target] = icon
            } else {
                logger(Log.WARN, "HYPEROS_CATALOG_ICON_MISSING_" + packageName, null)
            }
            result +=
                RadialEntry(
                    target = target,
                    label = candidate.label,
                    icon = icon ?: fallbackPanelIcon,
                )
        }
        return result
    }

    private fun entryOfPin(target: PinnedTarget.App): RadialEntry? {        val launcherApps = context.getSystemService(LauncherApps::class.java)
        val resolved =
            runCatching {
                launcherApps?.getActivityList(target.packageName, Process.myUserHandle())?.firstOrNull()
            }.getOrNull()
        val component = resolved?.componentName ?: ComponentName(target.packageName, target.className)
        val label =
            resolved?.let(::labelOf)
                ?: runCatching {
                    context.packageManager
                        .getApplicationLabel(context.packageManager.getApplicationInfo(target.packageName, 0))
                        .toString()
                }.getOrNull()
                ?: target.packageName
        return entryFor(
            PinnedTarget.App(component.packageName, component.className),
            resolved,
            label,
        )
    }

    private fun entryFor(
        target: PinnedTarget.App,
        info: LauncherActivityInfo?,
        label: String,
    ): RadialEntry? {
        if (target.packageName == context.packageName) return null
        val cached = iconCache[target]
        val icon = cached ?: loadIcon(info, target)
        if (icon != null) {
            iconCache[target] = icon
        } else {
            logger(Log.WARN, "HYPEROS_CATALOG_PIN_ICON_MISSING_" + target.packageName, null)
        }
        return RadialEntry(target = target, label = label, icon = icon ?: fallbackIcon)
    }

    private fun labelOf(info: LauncherActivityInfo): String =
        info.label.toString().trim().takeIf { it.isNotEmpty() } ?: info.componentName.packageName

    private fun labelOf(resolveInfo: ResolveInfo, activity: ActivityInfo): String {
        val pm = context.packageManager
        val fromResolve =
            runCatching { resolveInfo.loadLabel(pm).toString().trim() }.getOrNull()
        if (!fromResolve.isNullOrEmpty()) return fromResolve
        return labelOf(activity.applicationInfo)
    }

    private fun labelOf(application: ApplicationInfo?): String {
        val pm = context.packageManager
        val label =
            application?.let {
                runCatching { it.loadLabel(pm).toString().trim() }.getOrNull()
            }
        return label?.takeIf { it.isNotEmpty() } ?: application?.packageName ?: ""
    }

    private fun loadIcon(
        info: LauncherActivityInfo?,
        target: PinnedTarget.App,
        sizePx: Int = ICON_SIZE_PX,
    ): Bitmap? {
        val drawable =
            runCatching { info?.getIcon(DENSITY_DPI) }.getOrNull()
                ?: runCatching { context.packageManager.getApplicationIcon(target.packageName) }.getOrNull()
                ?: return null
        return try {
            drawable.toBitmap(sizePx)
        } catch (exception: RuntimeException) {
            logger(Log.WARN, "HYPEROS_ICON_LOAD_FAILED_" + target.packageName, exception)
            null
        }
    }

    private fun Drawable.toBitmap(size: Int): Bitmap {
        if (this is BitmapDrawable && bitmap != null) {
            val source = bitmap
            if (source.width == size && source.height == size) return source
            return Bitmap.createScaledBitmap(source, size, size, true)
        }
        val result = createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        setBounds(0, 0, canvas.width, canvas.height)
        draw(canvas)
        return result
    }

    private companion object {
        /** 扇形最多 6 格（第 7 格是「更多」）。 */
        const val FAN_APPS = ModulePreferences.FAN_APPS

        const val ICON_SIZE_PX = 144
        /** 面板图标：一屏上百个，按 96px 烤，省一半内存也不糊。 */
        const val PANEL_ICON_SIZE_PX = 96
        /** 「更多」面板的条目上限：一屏网格能扫到的数量，再多也没人翻。 */
        const val PANEL_SIZE_LIMIT = 500
        /** 侧边条总条数上限：整机可启动应用正常都在这个数以内。 */
        const val SIDEBAR_SIZE_LIMIT = 1000
        /** 使用频率的统计窗口：一个月足够区分常用与偶尔用，又不会把老习惯算进来。 */
        const val RANK_WINDOW_MS = 30L * 24 * 60 * 60 * 1000
        const val DENSITY_DPI = 480
        const val WEEK_MS = 7L * 24 * 60 * 60 * 1000
    }
}
