package io.github.fdmdf.hyperside

import android.app.Application
import io.github.fdmdf.hyperside.apps.LauncherAppRepository
import io.github.fdmdf.hyperside.apps.SidebarEntryRepository
import io.github.fdmdf.hyperside.framework.FrameworkConnectionRepository

class HyperSideApplication : Application() {
    internal lateinit var frameworkConnectionRepository: FrameworkConnectionRepository
        private set
    internal lateinit var launcherAppRepository: LauncherAppRepository
        private set

    internal lateinit var sidebarEntryRepository: SidebarEntryRepository
        private set

    override fun onCreate() {
        super.onCreate()
        frameworkConnectionRepository = FrameworkConnectionRepository(this).also { it.start() }
        sidebarEntryRepository = SidebarEntryRepository(this)
        launcherAppRepository = LauncherAppRepository(this).also { it.refresh() }
    }
}
