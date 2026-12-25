package com.gachalog.app.ui.theme

import androidx.compose.ui.graphics.Color

// 浅色主题：参考小黑盒浅色纸感卡片风（柔和灰白底 + 干净白卡 + 高对比色彩标签）
val BrandPrimaryLight = Color(0xFF1F6FEB)
val BrandOnPrimaryLight = Color(0xFFFFFFFF)
val BrandPrimaryContainerLight = Color(0xFFDCEBFF)
val BrandOnPrimaryContainerLight = Color(0xFF0B2D66)

val BrandSecondaryLight = Color(0xFF4B5565)
val BrandOnSecondaryLight = Color(0xFFFFFFFF)
val BrandSecondaryContainerLight = Color(0xFFE6EAF2)
val BrandOnSecondaryContainerLight = Color(0xFF1A2230)

val BrandTertiaryLight = Color(0xFFD9468F)
val BrandOnTertiaryLight = Color(0xFFFFFFFF)
val BrandTertiaryContainerLight = Color(0xFFFFD8EC)
val BrandOnTertiaryContainerLight = Color(0xFF4A0E2E)

val SurfaceLight = Color(0xFFF3F4F7)
val SurfaceCardLight = Color(0xFFFFFFFF)
val SurfaceContainerLight = Color(0xFFEAECEF)
val OnSurfaceLight = Color(0xFF151922)
val OnSurfaceVariantLight = Color(0xFF60697A)
val OutlineLight = Color(0xFFE2E6EE)

// 深色主题：参考小黑盒暗黑高对比风（深炭底 + 暗灰卡片 + 珊瑚红/鎏金/青绿进度条）
val BrandPrimaryDark = Color(0xFF68A6FF)
val BrandOnPrimaryDark = Color(0xFF06275E)
val BrandPrimaryContainerDark = Color(0xFF1A3A6E)
val BrandOnPrimaryContainerDark = Color(0xFFDCEBFF)

val BrandSecondaryDark = Color(0xFFAAB4C7)
val BrandOnSecondaryDark = Color(0xFF202836)
val BrandSecondaryContainerDark = Color(0xFF282F3D)
val BrandOnSecondaryContainerDark = Color(0xFFDCE3F0)

val BrandTertiaryDark = Color(0xFFF57AA8)
val BrandOnTertiaryDark = Color(0xFF4A0D25)
val BrandTertiaryContainerDark = Color(0xFF5D203A)
val BrandOnTertiaryContainerDark = Color(0xFFFFD8E8)

val SurfaceDark = Color(0xFF111318)
val SurfaceCardDark = Color(0xFF1A1D24)
val SurfaceContainerDark = Color(0xFF232732)
val OnSurfaceDark = Color(0xFFECEFF6)
val OnSurfaceVariantDark = Color(0xFF939DAF)
val OutlineDark = Color(0xFF2C313F)

/**
 * 抽卡稀有度与小黑盒风格欧/平/非语义色板
 */
object GachaColors {
    val Rarity6 = Color(0xFFFF7A2F)     // 六星橙金（方舟/终末地）
    val Rarity5 = Color(0xFFF2B738)     // 五星金色（星铁出金 / 方舟五星）
    val Rarity4 = Color(0xFFA06BFF)     // 四星紫色
    val Rarity3 = Color(0xFF4E89E8)     // 三星蓝色

    // 浅色模式进度条配色（图 1 风格：翠绿 / 明黄 / 粉红）
    val BarGreatLight = Color(0xFF2ED18A)
    val BarNormalLight = Color(0xFFF3CA1B)
    val BarHardLight = Color(0xFFFA6BA6)

    // 深色模式进度条配色（图 2 风格：青绿 / 鎏金 / 珊瑚红）
    val BarGreatDark = Color(0xFF29C786)
    val BarNormalDark = Color(0xFFE0B44C)
    val BarHardDark = Color(0xFFE45656)

    val TagOffBanner = Color(0xFFEA4C89)
    val TagGuaranteed = Color(0xFF7B61FF)
    val TagUp = Color(0xFF19B87A)
    val TagFree = Color(0xFF2F80ED)
}
