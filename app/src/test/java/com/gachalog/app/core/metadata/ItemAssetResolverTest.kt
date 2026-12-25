package com.gachalog.app.core.metadata

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.gachalog.app.core.model.GameId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ItemAssetResolverTest {

    @Test
    fun resolvesHsrAndArknightsCdnFallbackAndPersistsHotUpdatedIndex() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val resolver = ItemAssetResolver(context)

        // 星铁 4 位 itemId 自动推导角色头像 CDN
        val hsrCharUrl = resolver.resolveAvatarUrl(GameId.HSR, itemId = "1310", itemName = "流萤", itemType = "角色")
        assertEquals("${ItemAssetResolver.HSR_CDN_BASE}/icon/character/1310.png", hsrCharUrl)

        // 星铁 5 位 2xxxx itemId 自动推导光锥头像 CDN
        val hsrLcUrl = resolver.resolveAvatarUrl(GameId.HSR, itemId = "23025", itemName = "梦应归于何处", itemType = "光锥")
        assertEquals("${ItemAssetResolver.HSR_CDN_BASE}/icon/light_cone/23025.png", hsrLcUrl)

        // 明日方舟 char_xxx ID 自动推导社区资源仓头像
        val akUrl = resolver.resolveAvatarUrl(GameId.ARKNIGHTS, itemId = "char_1035_wisdel", itemName = "维什戴尔")
        assertEquals("${ItemAssetResolver.AK_CDN_BASE}/avatar/char_1035_wisdel.png", akUrl)

        // 热更新合并自定义新角色头像后持久化到磁盘，新实例也能直接命中
        val customUrl = "https://cdn.jsdelivr.net/gh/Yue-plus/endfield_icons@main/char/laevatain.png"
        resolver.mergeAndPersist(mapOf("${GameId.ENDFIELD.name}|name|莱万汀" to customUrl))

        val reloaded = ItemAssetResolver(context)
        assertEquals(customUrl, reloaded.resolveAvatarUrl(GameId.ENDFIELD, itemName = "莱万汀"))
        assertTrue(reloaded.index.value.updatedAt > 0L)
    }
}
