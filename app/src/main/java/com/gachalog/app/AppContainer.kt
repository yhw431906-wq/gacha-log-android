package com.gachalog.app

import android.content.Context
import com.gachalog.app.core.database.GachaLogDatabase
import com.gachalog.app.core.io.GachaImportExportManager
import com.gachalog.app.core.metadata.ItemAssetResolver
import com.gachalog.app.core.metadata.MetadataSyncManager
import com.gachalog.app.core.repository.GachaRepository
import com.gachalog.app.core.security.CredentialStore
import com.gachalog.app.core.security.EncryptedCredentialStore
import com.gachalog.app.core.stats.GachaStatEngine
import com.gachalog.app.core.storage.ThemePreferenceStore
import com.gachalog.app.core.update.UpdateManager
import com.gachalog.app.core.vision.OpenAiVisionClient
import com.gachalog.app.core.vision.VisionApiConfigStore
import com.gachalog.app.core.vision.VisionImportService
import com.gachalog.app.game.hoyo.HoyoGachaClient
import com.gachalog.app.game.hoyo.HoyoSyncService
import com.gachalog.app.game.hoyo.MiyoushePassportClient
import com.gachalog.app.game.hypergryph.ArknightsGachaClient
import com.gachalog.app.game.hypergryph.EndfieldGachaClient
import com.gachalog.app.game.hypergryph.HypergryphPassportClient
import com.gachalog.app.game.hypergryph.HypergryphSyncService
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * 轻量级应用级依赖容器（零反射/零注解生成开销，保持小体量与快速冷启动）
 */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    val json: Json by lazy {
        Json {
            ignoreUnknownKeys = true
            isLenient = true
            encodeDefaults = true
            prettyPrint = false
        }
    }

    val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    val database: GachaLogDatabase by lazy {
        GachaLogDatabase.build(appContext)
    }

    val credentialStore: CredentialStore by lazy {
        EncryptedCredentialStore.create(appContext)
    }

    val repository: GachaRepository by lazy {
        GachaRepository(
            database = database,
            credentialStore = credentialStore
        )
    }

    val statEngine: GachaStatEngine by lazy {
        GachaStatEngine(json = json)
    }

    val importExportManager: GachaImportExportManager by lazy {
        GachaImportExportManager(
            repository = repository,
            json = Json {
                ignoreUnknownKeys = true
                isLenient = true
                encodeDefaults = true
                prettyPrint = true
            }
        )
    }

    val assetResolver: ItemAssetResolver by lazy {
        ItemAssetResolver(appContext, json = json)
    }

    val metadataSyncManager: MetadataSyncManager by lazy {
        MetadataSyncManager(
            context = appContext,
            okHttpClient = okHttpClient,
            poolMetadataDao = database.poolMetadataDao(),
            assetResolver = assetResolver,
            json = json
        )
    }

    val themePreferenceStore: ThemePreferenceStore by lazy {
        ThemePreferenceStore(appContext)
    }

    val updateManager: UpdateManager by lazy {
        UpdateManager(
            context = appContext,
            okHttpClient = okHttpClient,
            json = json
        )
    }

    val visionApiConfigStore: VisionApiConfigStore by lazy {
        VisionApiConfigStore(credentialStore = credentialStore)
    }

    val openAiVisionClient: OpenAiVisionClient by lazy {
        OpenAiVisionClient(baseOkHttpClient = okHttpClient, json = json)
    }

    val visionImportService: VisionImportService by lazy {
        VisionImportService(
            configStore = visionApiConfigStore,
            visionClient = openAiVisionClient,
            repository = repository
        )
    }

    val miyoushePassportClient: MiyoushePassportClient by lazy {
        MiyoushePassportClient(okHttpClient = okHttpClient, json = json)
    }

    val hoyoGachaClient: HoyoGachaClient by lazy {
        HoyoGachaClient(okHttpClient = okHttpClient, json = json)
    }

    val hoyoSyncService: HoyoSyncService by lazy {
        HoyoSyncService(
            passportClient = miyoushePassportClient,
            gachaClient = hoyoGachaClient,
            repository = repository
        )
    }

    val hypergryphPassportClient: HypergryphPassportClient by lazy {
        HypergryphPassportClient(okHttpClient = okHttpClient, json = json)
    }

    val arknightsGachaClient: ArknightsGachaClient by lazy {
        ArknightsGachaClient(okHttpClient = okHttpClient, json = json)
    }

    val endfieldGachaClient: EndfieldGachaClient by lazy {
        EndfieldGachaClient(okHttpClient = okHttpClient, json = json)
    }

    val hypergryphSyncService: HypergryphSyncService by lazy {
        HypergryphSyncService(
            passportClient = hypergryphPassportClient,
            arknightsClient = arknightsGachaClient,
            endfieldClient = endfieldGachaClient,
            repository = repository
        )
    }
}
