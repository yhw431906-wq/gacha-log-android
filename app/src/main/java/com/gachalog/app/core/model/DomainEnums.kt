package com.gachalog.app.core.model

enum class VendorType(val displayName: String) {
    HYPERGRYPH("鹰角通行证"),
    BILIBILI_HG("哔哩哔哩（方舟B服）"),
    MIHOYO("米哈游通行证")
}

enum class GameId(
    val displayName: String,
    val shortName: String,
    val vendorType: VendorType,
    val maxRarity: Int,
    val isEnabledInV1: Boolean = true
) {
    ARKNIGHTS(
        displayName = "明日方舟",
        shortName = "方舟",
        vendorType = VendorType.HYPERGRYPH,
        maxRarity = 6,
        isEnabledInV1 = true
    ),
    ENDFIELD(
        displayName = "明日方舟：终末地",
        shortName = "终末地",
        vendorType = VendorType.HYPERGRYPH,
        maxRarity = 6,
        isEnabledInV1 = true
    ),
    HSR(
        displayName = "崩坏：星穹铁道",
        shortName = "星铁",
        vendorType = VendorType.MIHOYO,
        maxRarity = 5,
        isEnabledInV1 = true
    ),
    // 预留未来扩展的米哈游游戏
    GENSHIN(
        displayName = "原神",
        shortName = "原神",
        vendorType = VendorType.MIHOYO,
        maxRarity = 5,
        isEnabledInV1 = false
    ),
    ZZZ(
        displayName = "绝区零",
        shortName = "绝区零",
        vendorType = VendorType.MIHOYO,
        maxRarity = 5,
        isEnabledInV1 = false
    );

    companion object {
        val activeGames: List<GameId>
            get() = entries.filter { it.isEnabledInV1 }
    }
}

enum class ServerChannel(val displayName: String) {
    CN_OFFICIAL("官服"),
    CN_BILIBILI("B服"),
    GLOBAL_OFFICIAL("国际服")
}

enum class AuthMethod(val displayName: String) {
    HG_PASSWORD("鹰角账号密码"),
    HG_SMS("鹰角短信验证码"),
    BILI_WEBVIEW("B站网页授权"),
    HOYO_SMS("米游社短信验证码"),
    HOYO_QR("米游社扫码登录")
}

enum class CredentialStatus {
    VALID,
    EXPIRED,
    REVOKED
}

enum class AccountAuthSource(val displayName: String) {
    VENDOR_LINKED("通行证直连"),
    URL_ONLY("抽卡链接导入"),
    IMPORT_ONLY("本地文件导入")
}

enum class SyncSource(val displayName: String) {
    OFFICIAL_SYNC("官方同步"),
    URL_SYNC("链接拉取"),
    IMPORT_UIGF("UIGF 导入"),
    IMPORT_JSON("JSON 导入"),
    IMPORT_CSV("CSV 导入"),
    IMPORT_AI_VISION("AI 截图识别")
}

enum class SyncStatus {
    SUCCESS,
    PARTIAL,
    FAILED
}
