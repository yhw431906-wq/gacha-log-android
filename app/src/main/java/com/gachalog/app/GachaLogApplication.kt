package com.gachalog.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.gachalog.app.core.storage.CacheCleanupManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class GachaLogApplication : Application(), ImageLoaderFactory {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // 启动时清理旧 APK 安装包和过期临时缓存，绝不触碰数据库、加密凭证与头像缓存
        CacheCleanupManager.performStartupCleanup(
            context = this,
            currentVersionCode = BuildConfig.VERSION_CODE
        )
        container = AppContainer(this)

        // 后台加载内置离线卡池基线，确保首次启动即具备卡池元数据
        appScope.launch {
            container.metadataSyncManager.ensureBundledBaselineLoaded()
        }
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .okHttpClient { container.okHttpClient }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.20)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "avatar_disk_cache"))
                    .maxSizeBytes(80L * 1024L * 1024L)
                    .build()
            }
            .crossfade(true)
            .build()
    }
}
