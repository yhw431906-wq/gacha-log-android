package com.gachalog.app

import android.app.Application
import com.gachalog.app.core.storage.CacheCleanupManager

class GachaLogApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // 启动时清理旧 APK 安装包和过期临时缓存，绝不触碰数据库与加密凭证
        CacheCleanupManager.performStartupCleanup(
            context = this,
            currentVersionCode = BuildConfig.VERSION_CODE
        )
        container = AppContainer(this)
    }
}
