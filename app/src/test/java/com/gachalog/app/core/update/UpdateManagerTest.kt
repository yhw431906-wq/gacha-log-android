package com.gachalog.app.core.update

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.gachalog.app.core.storage.CacheCleanupManager
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class UpdateManagerTest {

    @Test
    fun semVerComparator_ordersVersionsAccurately() {
        assertTrue(SemVerComparator.isNewer("v0.2.0", "0.1.0"))
        assertTrue(SemVerComparator.isNewer("v0.10.0", "0.2.0"))
        assertTrue(SemVerComparator.isNewer("0.1.1", "0.1.0-debug"))
        assertTrue(SemVerComparator.isNewer("1.0.0", "1.0.0-beta.1"))
        assertFalse(SemVerComparator.isNewer("v0.1.0", "0.1.0-debug"))
        assertFalse(SemVerComparator.isNewer("v0.1.0", "0.2.0"))
        assertEquals(0, SemVerComparator.compare("v0.1.0", "0.1.0"))
    }

    @Test
    fun checkForUpdate_prefersReleaseApkAndRespectsIgnoredVersion() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val json = """
                    {
                      "tag_name": "v0.2.0",
                      "name": "GachaLog v0.2.0",
                      "draft": false,
                      "published_at": "2026-12-26T10:00:00Z",
                      "html_url": "https://github.com/yhw431906-wq/gacha-log-android/releases/tag/v0.2.0",
                      "body": "- 新增终末地同步\n- 修复保底展示",
                      "assets": [
                        {
                          "name": "GachaLog-0.2.0-debug.apk",
                          "size": 123456,
                          "browser_download_url": "https://example.com/debug.apk"
                        },
                        {
                          "name": "GachaLog-0.2.0-release.apk",
                          "size": 654321,
                          "browser_download_url": "https://example.com/release.apk"
                        }
                      ]
                    }
                """.trimIndent()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(json.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val manager = UpdateManager(context = context, okHttpClient = mockHttp)

        // 1. 应检测到新版本并优先选中 release.apk 而非 debug.apk
        val firstCheck = manager.checkForUpdate(currentVersionName = "0.1.0", respectIgnoredVersion = true)
        assertTrue(firstCheck is UpdateCheckResult.Available)
        val info = (firstCheck as UpdateCheckResult.Available).info
        assertEquals("0.2.0", info.versionName)
        assertEquals("GachaLog-0.2.0-release.apk", info.apkAssetName)
        assertEquals("https://example.com/release.apk", info.apkDownloadUrl)

        // 2. 忽略该版本后静默检查返回 UpToDate，但手动检查仍能提示
        manager.ignoreVersion("0.2.0")
        val silentCheck = manager.checkForUpdate(currentVersionName = "0.1.0", respectIgnoredVersion = true)
        assertTrue(silentCheck is UpdateCheckResult.UpToDate)
        val manualCheck = manager.checkForUpdate(currentVersionName = "0.1.0", respectIgnoredVersion = false)
        assertTrue(manualCheck is UpdateCheckResult.Available)
    }

    @Test
    fun downloadApk_cleansOldInstallersPreservesUserDataAndReportsProgress() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val updatesDir = CacheCleanupManager.getUpdatesDir(context)
        val staleOldApk = File(updatesDir, "GachaLog-0.1.0-old.apk").apply { writeText("OLD_APK") }
        val userBackupFile = File(File(context.filesDir, "db_backups").apply { mkdirs() }, "keep_me.db").apply {
            writeText("PRECIOUS_USER_BACKUP")
        }

        val fakeApkPayload = ByteArray(32 * 1024) { idx -> (idx % 251).toByte() }
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(fakeApkPayload.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            })
            .build()

        val manager = UpdateManager(context = context, okHttpClient = mockHttp)
        val info = ReleaseUpdateInfo(
            tagName = "v0.2.0",
            versionName = "0.2.0",
            releaseName = "v0.2.0",
            changelog = "测试更新",
            publishedAt = "",
            htmlUrl = "",
            apkAssetName = "GachaLog-0.2.0-release.apk",
            apkDownloadUrl = "https://example.com/GachaLog-0.2.0-release.apk",
            apkSizeBytes = fakeApkPayload.size.toLong()
        )

        val progressSnapshots = mutableListOf<Long>()
        val downloadedFile = manager.downloadApk(info) { downloaded, _ ->
            progressSnapshots.add(downloaded)
        }.getOrThrow()

        // 1. 旧安装包已被自动删除
        assertFalse(staleOldApk.exists())
        // 2. 新安装包完整落盘且大小一致
        assertTrue(downloadedFile.exists())
        assertEquals(fakeApkPayload.size.toLong(), downloadedFile.length())
        assertTrue(progressSnapshots.isNotEmpty())
        assertEquals(fakeApkPayload.size.toLong(), progressSnapshots.last())
        // 3. 用户数据备份完好保留
        assertTrue(userBackupFile.exists())
        assertEquals("PRECIOUS_USER_BACKUP", userBackupFile.readText())
    }
}
