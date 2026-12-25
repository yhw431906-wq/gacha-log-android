package com.gachalog.app.ui.theme

import androidx.compose.ui.graphics.Color

// 主色调：克制而现代的深蓝/琥珀金风格（贴合抽卡主题，不刺眼）
val BrandPrimaryLight = Color(0xFF2B59C3)
val BrandOnPrimaryLight = Color(0xFFFFFFFF)
val BrandPrimaryContainerLight = Color(0xFFDCE6FF)
val BrandOnPrimaryContainerLight = Color(0xFF0A2566)

val BrandSecondaryLight = Color(0xFF535E78)
val BrandOnSecondaryLight = Color(0xFFFFFFFF)
val BrandSecondaryContainerLight = Color(0xFFD8E2FF)
val BrandOnSecondaryContainerLight = Color(0xFF101B32)

val BrandTertiaryLight = Color(0xFFB57600)
val BrandOnTertiaryLight = Color(0xFFFFFFFF)
val BrandTertiaryContainerLight = Color(0xFFFFE0A6)
val BrandOnTertiaryContainerLight = Color(0xFF3A2300)

val SurfaceLight = Color(0xFFF7F9FC)
val SurfaceContainerLight = Color(0xFFEDF1F8)
val OnSurfaceLight = Color(0xFF161B26)
val OnSurfaceVariantLight = Color(0xFF525B6D)

val BrandPrimaryDark = Color(0xFFAEC6FF)
val BrandOnPrimaryDark = Color(0xFF062C7B)
val BrandPrimaryContainerDark = Color(0xFF1D439E)
val BrandOnPrimaryContainerDark = Color(0xFFDCE6FF)

val BrandSecondaryDark = Color(0xFFBAC6E3)
val BrandOnSecondaryDark = Color(0xFF253047)
val BrandSecondaryContainerDark = Color(0xFF3C475F)
val BrandOnSecondaryContainerDark = Color(0xFFD8E2FF)

val BrandTertiaryDark = Color(0xFFF6C453)
val BrandOnTertiaryDark = Color(0xFF472D00)
val BrandTertiaryContainerDark = Color(0xFF664200)
val BrandOnTertiaryContainerDark = Color(0xFFFFE0A6)

val SurfaceDark = Color(0xFF0F131C)
val SurfaceContainerDark = Color(0xFF191F2C)
val OnSurfaceDark = Color(0xFFE5EAF5)
val OnSurfaceVariantDark = Color(0xFFA7B1C4)

/**
 * 抽卡稀有度与欧非程度语义色板
 */
object GachaColors {
    val Rarity6 = Color(0xFFFF7A2F)     // 六星橙金（方舟/终末地）
    val Rarity5 = Color(0xFFF2B738)     // 五星金色（星铁出金 / 方舟五星）
    val Rarity4 = Color(0xFF9B6BFF)     // 四星紫色
    val Rarity3 = Color(0xFF4E89E8)     // 三星蓝色

    val LuckGreat = Color(0xFF28A96B)   // 欧（低抽数出金）
    val LuckNormal = Color(0xFFE69F25)  // 平（常规保底前）
    val LuckHard = Color(0xFFE05252)    // 非（吃大保底/高水位）
}
