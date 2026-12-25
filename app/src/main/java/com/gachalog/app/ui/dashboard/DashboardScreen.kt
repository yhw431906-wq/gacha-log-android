package com.gachalog.app.ui.dashboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.gachalog.app.core.database.entity.GameAccountEntity
import com.gachalog.app.core.metadata.ItemAssetResolver
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.stats.AccountAchievementTag
import com.gachalog.app.core.stats.AccountGachaSummary
import com.gachalog.app.core.stats.AchievementTone
import com.gachalog.app.core.stats.BannerTimelineSection
import com.gachalog.app.core.stats.CompanionItem
import com.gachalog.app.core.stats.DropOutcome
import com.gachalog.app.core.stats.HighRarityDrop
import com.gachalog.app.core.stats.LuckLevel
import com.gachalog.app.core.stats.OverviewColumnStat
import com.gachalog.app.core.stats.PoolRule
import com.gachalog.app.core.stats.PoolStatSummary
import com.gachalog.app.ui.MainViewModel
import com.gachalog.app.ui.components.CharacterAvatar
import com.gachalog.app.ui.components.CompactTagBadge
import com.gachalog.app.ui.components.luckBarColor
import com.gachalog.app.ui.theme.GachaColors
import com.gachalog.app.ui.theme.LocalGachaColors
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val mmddFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd")

@Composable
fun DashboardScreen(
    viewModel: MainViewModel,
    onRequestImportFile: () -> Unit,
    onNavigateToAccounts: () -> Unit
) {
    val state by viewModel.dashboardState.collectAsState()
    // 订阅头像热更新索引，刷新后界面自动重绘真头像
    val assetIndex by viewModel.assetIndex.collectAsState()
    val gachaColors = LocalGachaColors.current

    val selectedPoolStat = state.summary?.poolStats?.firstOrNull {
        it.rule.category == state.selectedPoolCategory
    } ?: state.summary?.poolStats?.firstOrNull()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // 顶部紧凑工具栏：游戏切换胶囊 + 账号切换 + 刷新卡池与头像资源
        DashboardTopBar(
            selectedGame = state.selectedGame,
            accounts = state.gameAccounts,
            activeAccount = state.activeAccount,
            isRefreshingMetadata = state.isRefreshingMetadata,
            onSelectGame = viewModel::selectGame,
            onSelectAccount = viewModel::switchAccount,
            onRefreshMetadata = viewModel::refreshMetadataAndAvatars
        )

        val summary = state.summary
        val activeAccount = state.activeAccount

        if (activeAccount == null || summary == null) {
            EmptyDashboardState(
                gameId = state.selectedGame,
                hasAccountButNoRecords = activeAccount != null,
                onRequestImportFile = onRequestImportFile,
                onNavigateToAccounts = onNavigateToAccounts
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // 1. 顶部账号信息 + 三列大数字汇总卡 + 彩色趣味标签
                item(key = "overview_header") {
                    AccountOverviewCard(
                        account = activeAccount,
                        summary = summary
                    )
                }

                // 2. 不共享保底的独立卡池分段切换栏（严格分开角色 / 武器 / 常驻 / 限定 / 标准 / 中坚）
                item(key = "pool_tabs") {
                    PoolCategorySegmentedBar(
                        poolStats = summary.poolStats,
                        selectedCategory = selectedPoolStat?.rule?.category,
                        onSelectCategory = { cat -> viewModel.selectPoolCategory(state.selectedGame, cat) }
                    )
                }

                // 3. 当前选中独立保底卡池的水位 & 歪率摘要条
                if (selectedPoolStat != null) {
                    item(key = "active_pool_strip_${selectedPoolStat.rule.category}") {
                        ActivePoolStatusStrip(poolStat = selectedPoolStat)
                    }

                    // 4. 小黑盒风格：按具体历史卡池分组的时间线卡片流（最新卡池在最上）
                    items(
                        items = selectedPoolStat.bannerSections,
                        key = { "${selectedPoolStat.rule.category}_${it.bannerKey}" }
                    ) { section ->
                        // 读取 assetIndex.updatedAt 确保索引更新时卡片自动重算 URL
                        val refreshKey = assetIndex.updatedAt
                        BannerTimelineCard(
                            gameId = state.selectedGame,
                            rule = selectedPoolStat.rule,
                            section = section,
                            assetResolver = viewModel.assetResolver,
                            assetVersion = refreshKey
                        )
                    }
                }

                item(key = "bottom_spacer") {
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun DashboardTopBar(
    selectedGame: GameId,
    accounts: List<GameAccountEntity>,
    activeAccount: GameAccountEntity?,
    isRefreshingMetadata: Boolean,
    onSelectGame: (GameId) -> Unit,
    onSelectAccount: (GameAccountEntity) -> Unit,
    onRefreshMetadata: () -> Unit
) {
    var accountMenuExpanded by remember { mutableStateOf(false) }
    val gachaColors = LocalGachaColors.current

    Surface(
        color = gachaColors.cardBackground,
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // 游戏切换胶囊
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    GameId.activeGames.forEach { game ->
                        val selected = game == selectedGame
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
                                )
                                .clickable { onSelectGame(game) }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = game.shortName,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    // 账号快速切换器
                    if (accounts.isNotEmpty()) {
                        Box {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .border(1.dp, gachaColors.cardBorder, RoundedCornerShape(8.dp))
                                    .clickable { accountMenuExpanded = true }
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = activeAccount?.nickname?.ifBlank { activeAccount.uid } ?: "选择账号",
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.width(68.dp)
                                )
                                Icon(
                                    imageVector = Icons.Rounded.ArrowDropDown,
                                    contentDescription = "切换账号",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            DropdownMenu(
                                expanded = accountMenuExpanded,
                                onDismissRequest = { accountMenuExpanded = false }
                            ) {
                                accounts.forEach { acc ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(
                                                    text = acc.nickname.ifBlank { acc.uid },
                                                    fontWeight = if (acc.id == activeAccount?.id) FontWeight.Bold else FontWeight.Normal
                                                )
                                                Text(
                                                    text = "${acc.serverChannel.displayName} · UID ${acc.uid}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        },
                                        onClick = {
                                            accountMenuExpanded = false
                                            onSelectAccount(acc)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    IconButton(
                        onClick = onRefreshMetadata,
                        enabled = !isRefreshingMetadata,
                        modifier = Modifier.size(36.dp)
                    ) {
                        if (isRefreshingMetadata) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "刷新卡池与头像资源",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
    HorizontalDivider(color = gachaColors.cardBorder, thickness = 0.8.dp)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccountOverviewCard(
    account: GameAccountEntity,
    summary: AccountGachaSummary
) {
    val gachaColors = LocalGachaColors.current

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = gachaColors.cardBackground,
        border = BorderStroke(1.dp, gachaColors.cardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // 账号头行：昵称、区服、UID、总抽数
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = account.nickname.ifBlank { account.gameId.shortName }.take(1),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = account.nickname.ifBlank { "${account.gameId.shortName}玩家" },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            CompactTagBadge(
                                text = account.serverChannel.displayName,
                                backgroundColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        Text(
                            text = "UID: ${account.uid}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "总寻访 ${summary.totalPulls}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${account.gameId.maxRarity}★ ${summary.totalHighRarity} (${String.format(Locale.US, "%.2f%%", summary.overallHighRarityRate * 100)})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 三列大数字核心汇总卡（对标小黑盒顶部三栏）
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (gachaColors.isDark) 0.7f else 0.55f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp, horizontal = 6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    summary.overviewColumns.forEachIndexed { idx, col ->
                        OverviewColumnItem(
                            stat = col,
                            modifier = Modifier.weight(1f)
                        )
                        if (idx < summary.overviewColumns.lastIndex) {
                            Box(
                                modifier = Modifier
                                    .width(1.dp)
                                    .height(58.dp)
                                    .align(Alignment.CenterVertically)
                                    .background(gachaColors.cardBorder)
                            )
                        }
                    }
                }
            }

            // 彩色趣味成就标签行（十连双金、保底次数、不歪率等）
            if (summary.achievementTags.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    summary.achievementTags.forEach { tag ->
                        AchievementChip(tag)
                    }
                }
            }
        }
    }
}

@Composable
private fun OverviewColumnItem(
    stat: OverviewColumnStat,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = stat.title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = stat.totalPulls.toString(),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                text = "抽",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 2.dp, bottom = 3.dp)
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (stat.upCount > 0) "${stat.highRarityCount}/${stat.upCount}" else "${stat.highRarityCount}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (stat.upCount > 0) "出金/UP" else "出金数",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = stat.avgPullsPerHigh?.let { String.format(Locale.US, "%.1f", it) } ?: "-",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "平均",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun AchievementChip(tag: AccountAchievementTag) {
    val gachaColors = LocalGachaColors.current
    val bg = when (tag.tone) {
        AchievementTone.GREEN -> gachaColors.barGreat.copy(alpha = if (gachaColors.isDark) 0.22f else 0.25f)
        AchievementTone.PINK -> gachaColors.barHard.copy(alpha = if (gachaColors.isDark) 0.24f else 0.22f)
        AchievementTone.AMBER -> gachaColors.barNormal.copy(alpha = if (gachaColors.isDark) 0.24f else 0.28f)
        AchievementTone.BLUE -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    }
    val fg = when (tag.tone) {
        AchievementTone.GREEN -> if (gachaColors.isDark) Color(0xFF56E8A6) else Color(0xFF0E7A4D)
        AchievementTone.PINK -> if (gachaColors.isDark) Color(0xFFFF889F) else Color(0xFFC22563)
        AchievementTone.AMBER -> if (gachaColors.isDark) Color(0xFFF6CE63) else Color(0xFF8C6500)
        AchievementTone.BLUE -> MaterialTheme.colorScheme.primary
    }

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            text = tag.text,
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun PoolCategorySegmentedBar(
    poolStats: List<PoolStatSummary>,
    selectedCategory: String?,
    onSelectCategory: (String) -> Unit
) {
    val gachaColors = LocalGachaColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        poolStats.forEach { stat ->
            val selected = stat.rule.category == selectedCategory
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (selected) MaterialTheme.colorScheme.primary else gachaColors.cardBackground,
                border = BorderStroke(
                    1.dp,
                    if (selected) MaterialTheme.colorScheme.primary else gachaColors.cardBorder
                ),
                modifier = Modifier.clickable { onSelectCategory(stat.rule.category) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = stat.rule.shortTabName,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${stat.totalPulls}",
                        fontSize = 11.sp,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f)
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ActivePoolStatusStrip(poolStat: PoolStatSummary) {
    val gachaColors = LocalGachaColors.current
    val pityColor = when {
        poolStat.currentPity <= poolStat.rule.luckGreatMax -> gachaColors.barGreat
        poolStat.currentPity <= poolStat.rule.luckNormalMax -> gachaColors.barNormal
        else -> gachaColors.barHard
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = gachaColors.cardBackground,
        border = BorderStroke(1.dp, gachaColors.cardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = poolStat.rule.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (poolStat.rule.pityResetsPerBanner) {
                        CompactTagBadge(
                            text = "各期独立保底",
                            backgroundColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    } else if (poolStat.nextIsGuaranteed) {
                        CompactTagBadge(
                            text = "下金大保底",
                            backgroundColor = GachaColors.TagGuaranteed
                        )
                    }
                }
                Text(
                    text = "水位 ${poolStat.currentPity}/${poolStat.rule.hardPity}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = pityColor
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            // 细长水位进度条
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(poolStat.pityProgress)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(pityColor)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "出金均抽 ${poolStat.avgPullsPerHighRarity?.let { String.format(Locale.US, "%.1f", it) } ?: "-"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (poolStat.avgPullsPerUpHighRarity != null) {
                    Text(
                        text = "UP均抽 ${String.format(Locale.US, "%.1f", poolStat.avgPullsPerUpHighRarity)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                val offRateText = poolStat.offBannerRate?.let {
                    "小保底歪率 ${String.format(Locale.US, "%.0f%%", it * 100)}"
                } ?: "${poolStat.rule.highRarity}★ 共${poolStat.highRarityCount}个"
                Text(
                    text = offRateText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * 小黑盒风格具体卡池卡片：
 * - 顶部：卡池名 + 起止日期 + 合计抽数 + 右侧半透明当期 UP 渐变立绘与小头像
 * - 中部：未出金「? 至今 X 抽」垫抽条 + 每次出金的头像/日期/欧非进度条/标签 + 伴生次高星小头像横排
 * - 底部：若有免费十连区块则独立分段展示
 */
@Composable
private fun BannerTimelineCard(
    gameId: GameId,
    rule: PoolRule,
    section: BannerTimelineSection,
    assetResolver: ItemAssetResolver,
    assetVersion: Long
) {
    val gachaColors = LocalGachaColors.current
    val featuredPreviewUrl = remember(section.featuredItemId, section.featuredItemName, assetVersion) {
        if (section.featuredItemName != null || section.featuredItemId != null) {
            assetResolver.resolveBannerPreviewUrl(
                gameId = gameId,
                itemId = section.featuredItemId.orEmpty(),
                itemName = section.featuredItemName.orEmpty()
            )
        } else null
    }
    val featuredAvatarUrl = remember(section.featuredItemId, section.featuredItemName, assetVersion) {
        if (section.featuredItemName != null || section.featuredItemId != null) {
            assetResolver.resolveAvatarUrl(
                gameId = gameId,
                itemId = section.featuredItemId.orEmpty(),
                itemName = section.featuredItemName.orEmpty()
            )
        } else null
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = gachaColors.cardBackground,
        border = BorderStroke(1.dp, gachaColors.cardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            // 卡池头图栏（左侧卡池信息，右侧半透明渐变 UP 角色图 + 小图标）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(62.dp)
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (gachaColors.isDark) 0.55f else 0.72f),
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (gachaColors.isDark) 0.25f else 0.40f)
                            )
                        )
                    )
            ) {
                if (!featuredPreviewUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = featuredPreviewUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .width(150.dp)
                            .fillMaxHeight()
                            .alpha(if (gachaColors.isDark) 0.28f else 0.35f)
                    )
                    // 左侧柔和渐变遮罩，保证文字永远清晰可读
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .width(150.dp)
                            .fillMaxHeight()
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(
                                        gachaColors.cardBackground.copy(alpha = 0.92f),
                                        Color.Transparent
                                    )
                                )
                            )
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = section.bannerName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (section.dateRangeText.isNotBlank()) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = section.dateRangeText,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "合计 ${section.totalPulls} 抽",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (section.freePulls > 0) {
                                Text(
                                    text = "含免费 ${section.freePulls} 抽",
                                    fontSize = 11.sp,
                                    color = GachaColors.TagFree
                                )
                            }
                            if (rule.bannerSparkLimit != null && section.countedPulls > 0) {
                                Text(
                                    text = "井进度 ${section.countedPulls}/${rule.bannerSparkLimit}",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    if (section.featuredItemName != null) {
                        Spacer(modifier = Modifier.width(8.dp))
                        CharacterAvatar(
                            name = section.featuredItemName,
                            rarity = rule.highRarity,
                            avatarUrl = featuredAvatarUrl,
                            size = 34.dp,
                            cornerRadius = 8.dp
                        )
                    }
                }
            }

            HorizontalDivider(color = gachaColors.cardBorder, thickness = 0.6.dp)

            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // 1. 当前未出金垫抽行（? 至今 X 抽）
                if (section.trailingPity > 0) {
                    PendingPityRow(
                        gameId = gameId,
                        rule = rule,
                        pityCount = section.trailingPity,
                        companions = section.trailingCompanions,
                        assetResolver = assetResolver,
                        assetVersion = assetVersion
                    )
                }

                // 2. 每次出金行（头像 + 日期 + 比例抽数色条 + 标签 + 伴生次高星小头像排）
                section.drops.forEach { drop ->
                    HighRarityDropRow(
                        gameId = gameId,
                        rule = rule,
                        drop = drop,
                        assetResolver = assetResolver,
                        assetVersion = assetVersion
                    )
                }

                // 3. 若该卡池既无出金又无垫抽（或全免费无出金前的占位说明）
                if (section.drops.isEmpty() && section.trailingPity == 0 && section.freePullBlock == null) {
                    Text(
                        text = "该卡池未抽出${rule.highRarity}星",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp)
                    )
                }

                // 4. 免费十连独立区块（如终末地免费十连）
                section.freePullBlock?.let { freeBlock ->
                    HorizontalDivider(
                        color = gachaColors.cardBorder.copy(alpha = 0.7f),
                        thickness = 0.6.dp
                    )
                    Text(
                        text = "免费赠送抽",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    freeBlock.drops.forEach { freeDrop ->
                        HighRarityDropRow(
                            gameId = gameId,
                            rule = rule,
                            drop = freeDrop,
                            assetResolver = assetResolver,
                            assetVersion = assetVersion
                        )
                    }
                    if (freeBlock.drops.isEmpty()) {
                        PendingPityRow(
                            gameId = gameId,
                            rule = rule,
                            pityCount = freeBlock.pullCount,
                            label = "免费",
                            companions = freeBlock.companionItems,
                            assetResolver = assetResolver,
                            assetVersion = assetVersion
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PendingPityRow(
    gameId: GameId,
    rule: PoolRule,
    pityCount: Int,
    label: String = "至今",
    companions: List<CompanionItem>,
    assetResolver: ItemAssetResolver,
    assetVersion: Long
) {
    val gachaColors = LocalGachaColors.current
    val luck = when {
        pityCount <= rule.luckGreatMax -> LuckLevel.GREAT
        pityCount <= rule.luckNormalMax -> LuckLevel.NORMAL
        else -> LuckLevel.HARD
    }
    val barColor = luckBarColor(luck)
    val fraction = (pityCount.toFloat() / rule.hardPity.coerceAtLeast(1)).coerceIn(0.16f, 1f)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "?",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = label,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            Spacer(modifier = Modifier.height(4.dp))
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val barWidth = (maxWidth * fraction).coerceAtLeast(58.dp)
                Box(
                    modifier = Modifier
                        .width(barWidth)
                        .height(24.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(barColor)
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        text = "$pityCount 抽",
                        color = gachaColors.barTextOnFill,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }

            if (companions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(5.dp))
                CompanionAvatarRow(
                    gameId = gameId,
                    companions = companions,
                    assetResolver = assetResolver,
                    assetVersion = assetVersion
                )
            }
        }
    }
}

@Composable
private fun HighRarityDropRow(
    gameId: GameId,
    rule: PoolRule,
    drop: HighRarityDrop,
    assetResolver: ItemAssetResolver,
    assetVersion: Long
) {
    val gachaColors = LocalGachaColors.current
    val barColor = luckBarColor(drop.luckLevel)
    val fraction = (drop.pullsSpent.toFloat() / rule.hardPity.coerceAtLeast(1)).coerceIn(0.16f, 0.82f)
    val avatarUrl = remember(drop.record.itemId, drop.record.itemName, assetVersion) {
        assetResolver.resolveAvatarUrl(
            gameId = gameId,
            itemId = drop.record.itemId,
            itemName = drop.record.itemName,
            itemType = drop.record.itemType
        )
    }
    val dateLabel = remember(drop.record.pulledAt, drop.record.rawTimeText) {
        if (drop.record.pulledAt > 0L) {
            Instant.ofEpochMilli(drop.record.pulledAt)
                .atOffset(ZoneOffset.ofHours(8))
                .toLocalDate()
                .format(mmddFormatter)
        } else {
            drop.record.rawTimeText.take(10).takeLast(5)
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        // 左侧：角色/武器圆角正方形头像 + 日期
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CharacterAvatar(
                name = drop.record.itemName,
                rarity = drop.record.rarity,
                avatarUrl = avatarUrl,
                size = 44.dp,
                cornerRadius = 8.dp
            )
            Text(
                text = dateLabel,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        // 右侧：抽数比例条 + 名称/角标 + 下方伴生次高星小头像排
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                BoxWithConstraints(modifier = Modifier.weight(1f)) {
                    val barWidth = (maxWidth * fraction).coerceAtLeast(62.dp)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(barWidth)
                                .height(24.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(barColor)
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Text(
                                text = "${drop.pullsSpent} 抽 · ${drop.record.itemName}",
                                color = gachaColors.barTextOnFill,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        // 角标区（歪 / 大保底 / UP / 免费 / 跨池已垫）
                        when (drop.outcome) {
                            DropOutcome.OFF_BANNER -> CompactTagBadge("歪", GachaColors.TagOffBanner)
                            DropOutcome.GUARANTEED_UP -> CompactTagBadge("大保底", GachaColors.TagGuaranteed)
                            DropOutcome.UP -> CompactTagBadge("UP", GachaColors.TagUp)
                            else -> Unit
                        }
                        if (drop.isFreeDrop) {
                            CompactTagBadge("免费", GachaColors.TagFree)
                        }
                        if (drop.carriedPityFromPrevBanner > 0) {
                            CompactTagBadge(
                                text = "已垫${drop.carriedPityFromPrevBanner}抽",
                                backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // 伴生次高星（方舟/终末地 5★、星铁 4★）小头像横排
            if (drop.companionMidRarityItems.isNotEmpty()) {
                Spacer(modifier = Modifier.height(5.dp))
                CompanionAvatarRow(
                    gameId = gameId,
                    companions = drop.companionMidRarityItems,
                    assetResolver = assetResolver,
                    assetVersion = assetVersion
                )
            }
        }
    }
}

@Composable
private fun CompanionAvatarRow(
    gameId: GameId,
    companions: List<CompanionItem>,
    assetResolver: ItemAssetResolver,
    assetVersion: Long
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        companions.forEach { item ->
            val url = remember(item.itemId, item.itemName, assetVersion) {
                assetResolver.resolveAvatarUrl(
                    gameId = gameId,
                    itemId = item.itemId,
                    itemName = item.itemName,
                    itemType = item.itemType
                )
            }
            CharacterAvatar(
                name = item.itemName,
                rarity = item.rarity,
                avatarUrl = url,
                size = 22.dp,
                cornerRadius = 5.dp
            )
        }
    }
}

@Composable
private fun EmptyDashboardState(
    gameId: GameId,
    hasAccountButNoRecords: Boolean,
    onRequestImportFile: () -> Unit,
    onNavigateToAccounts: () -> Unit
) {
    val gachaColors = LocalGachaColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = gachaColors.cardBackground,
            border = BorderStroke(1.dp, gachaColors.cardBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Rounded.CloudDownload,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(48.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = if (hasAccountButNoRecords) {
                        "${gameId.displayName} 暂无抽卡记录"
                    } else {
                        "还没有 ${gameId.displayName} 账号"
                    },
                    style = MaterialTheme.typography.headlineSmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "支持直接导入 UIGF v4 / SRGF / 鹰角社区 JSON 或 CSV 文件立刻查看分卡池统计与出金时间线，也可以前往账号页登录同步。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(20.dp))
                Button(
                    onClick = onRequestImportFile,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("导入本地记录文件（JSON / CSV）")
                }
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onNavigateToAccounts,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("管理账号与官方登录")
                }
            }
        }
    }
}
