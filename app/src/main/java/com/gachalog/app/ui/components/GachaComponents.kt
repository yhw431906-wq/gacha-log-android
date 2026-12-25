package com.gachalog.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.gachalog.app.core.stats.LuckLevel
import com.gachalog.app.ui.theme.GachaColors
import com.gachalog.app.ui.theme.LocalGachaColors

fun rarityAccentColor(rarity: Int): Color = when {
    rarity >= 6 -> GachaColors.Rarity6
    rarity == 5 -> GachaColors.Rarity5
    rarity == 4 -> GachaColors.Rarity4
    else -> GachaColors.Rarity3
}

@Composable
fun luckBarColor(luckLevel: LuckLevel): Color {
    val gachaColors = LocalGachaColors.current
    return when (luckLevel) {
        LuckLevel.GREAT -> gachaColors.barGreat
        LuckLevel.NORMAL -> gachaColors.barNormal
        LuckLevel.HARD -> gachaColors.barHard
    }
}

/**
 * 角色/干员/光锥/武器圆角正方形头像：
 * - 优先通过 Coil 加载社区 CDN 高清头像（自动磁盘缓存，离线秒开）；
 * - 若暂未收录或离线加载失败，自动降级为带星级渐变边框的精致首字徽章，绝不裂图。
 */
@Composable
fun CharacterAvatar(
    name: String,
    rarity: Int,
    avatarUrl: String?,
    size: Dp = 44.dp,
    cornerRadius: Dp = 8.dp,
    modifier: Modifier = Modifier
) {
    val accent = rarityAccentColor(rarity)
    val shape = RoundedCornerShape(cornerRadius)
    var loadFailed by remember(avatarUrl) { mutableStateOf(false) }

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        accent.copy(alpha = 0.28f),
                        accent.copy(alpha = 0.12f)
                    )
                )
            )
            .border(width = 1.dp, color = accent.copy(alpha = 0.55f), shape = shape),
        contentAlignment = Alignment.Center
    ) {
        // 先渲染首字徽章底图，图片加载成功时自然覆盖
        val monogram = name.trim().take(1).ifBlank { "?" }
        Text(
            text = monogram,
            color = accent,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.42f).sp
        )

        if (!avatarUrl.isNullOrBlank() && !loadFailed) {
            AsyncImage(
                model = avatarUrl,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                onError = { loadFailed = true },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

/**
 * 紧凑圆角角标（用于：歪、大保底、UP、限定、免费十连、已垫N抽 等）
 */
@Composable
fun CompactTagBadge(
    text: String,
    backgroundColor: Color,
    contentColor: Color = Color.White,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(backgroundColor)
            .padding(horizontal = 5.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = contentColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 12.sp,
            maxLines = 1
        )
    }
}
