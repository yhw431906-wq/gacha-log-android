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
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.gachalog.app.core.database.entity.GachaRecordEntity
import com.gachalog.app.core.database.entity.GameAccountEntity
import com.gachalog.app.core.database.entity.PoolMetadataEntity
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import com.gachalog.app.core.stats.AccountAchievementTag
import com.gachalog.app.core.stats.AccountGachaSummary
import com.gachalog.app.core.stats.AccountLuckRating
import com.gachalog.app.core.stats.AchievementTone
import com.gachalog.app.core.stats.BannerTimelineSection
import com.gachalog.app.core.stats.CompanionItem
import com.gachalog.app.core.stats.DropOutcome
import com.gachalog.app.core.stats.GachaStatEngine
import com.gachalog.app.core.stats.HighRarityDrop
import com.gachalog.app.core.stats.LuckLevel
import com.gachalog.app.core.stats.OverviewColumnStat
import com.gachalog.app.core.stats.PoolRule
import com.gachalog.app.core.stats.PoolRulesRegistry
import com.gachalog.app.core.stats.PoolStatSummary
import com.gachalog.app.core.storage.AppThemeMode
import com.gachalog.app.ui.DashboardUiState
import com.gachalog.app.ui.MainViewModel
import com.gachalog.app.ui.components.CharacterAvatar
import com.gachalog.app.ui.components.CompactTagBadge
import com.gachalog.app.ui.components.luckBarColor
import com.gachalog.app.ui.theme.GachaColors
import com.gachalog.app.ui.theme.GachaLogTheme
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

    DashboardContent(
        state = state,
        assetVersion = assetIndex.updatedAt,
        resolveAvatarUrl = { gameId, itemId, itemName, itemType ->
            viewModel.assetResolver.resolveAvatarUrl(gameId, itemId, itemName, itemType)
        },
        resolveBannerPreviewUrl = { gameId, itemId, itemName, itemType ->
            viewModel.assetResolver.resolveBannerPreviewUrl(gameId, itemId, itemName, itemType)
        },
        onSelectGame = viewModel::selectGame,
        onSelectAccount = viewModel::switchAccount,
        onSelectPoolCategory = { cat -> viewModel.selectPoolCategory(state.selectedGame, cat) },
        onRefreshMetadata = viewModel::refreshMetadataAndAvatars,
        onSyncActiveAccount = viewModel::syncActiveAccountIncremental,
        onRequestImportFile = onRequestImportFile,
        onNavigateToAccounts = onNavigateToAccounts
    )
}

@Composable
internal fun DashboardContent(
    state: DashboardUiState,
    assetVersion: Long = 0L,
    resolveAvatarUrl: (GameId, String, String, String) -> String? = { _, _, _, _ -> null },
    resolveBannerPreviewUrl: (GameId, String, String, String) -> String? = { _, _, _, _ -> null },
    onSelectGame: (GameId) -> Unit = {},
    onSelectAccount: (GameAccountEntity) -> Unit = {},
    onSelectPoolCategory: (String) -> Unit = {},
    onRefreshMetadata: () -> Unit = {},
    onSyncActiveAccount: () -> Unit = {},
    onRequestImportFile: () -> Unit = {},
    onNavigateToAccounts: () -> Unit = {}
) {
    val selectedPoolStat = state.summary?.poolStats?.firstOrNull {
        it.rule.category == state.selectedPoolCategory
    } ?: state.summary?.poolStats?.firstOrNull()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // 顶部紧凑工具栏：游戏切换胶囊 + 账号切换 + 一键同步 + 刷新卡池与头像资源
        DashboardTopBar(
            selectedGame = state.selectedGame,
            accounts = state.gameAccounts,
            activeAccount = state.activeAccount,
            isRefreshingMetadata = state.isRefreshingMetadata,
            isSyncingAccount = state.isSyncingAccount,
            onSelectGame = onSelectGame,
            onSelectAccount = onSelectAccount,
            onSyncActiveAccount = onSyncActiveAccount,
            onRefreshMetadata = onRefreshMetadata
        )

        if (state.isSyncingAccount) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = state.syncProgressMessage ?: "正在增量同步抽卡记录…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }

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
                        onSelectCategory = onSelectPoolCategory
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
                        BannerTimelineCard(
                            gameId = state.selectedGame,
                            rule = selectedPoolStat.rule,
                            section = section,
                            resolveAvatarUrl = resolveAvatarUrl,
                            resolveBannerPreviewUrl = resolveBannerPreviewUrl,
                            assetVersion = assetVersion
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
    isSyncingAccount: Boolean,
    onSelectGame: (GameId) -> Unit,
    onSelectAccount: (GameAccountEntity) -> Unit,
    onSyncActiveAccount: () -> Unit,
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

                    if (activeAccount != null) {
                        IconButton(
                            onClick = onSyncActiveAccount,
                            enabled = !isSyncingAccount,
                            modifier = Modifier.size(34.dp)
                        ) {
                            if (isSyncingAccount) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Sync,
                                    contentDescription = "一键增量同步抽卡记录",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = onRefreshMetadata,
                        enabled = !isRefreshingMetadata,
                        modifier = Modifier.size(34.dp)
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

            Spacer(modifier = Modifier.height(10.dp))

            // 综合欧气评级横幅（对标小黑盒「近期评分 《欧气满满 / 非入骨髓》」）
            summary.luckRating?.let { rating ->
                LuckRatingBanner(rating = rating)
                Spacer(modifier = Modifier.height(10.dp))
            }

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
private fun LuckRatingBanner(rating: AccountLuckRating) {
    val gachaColors = LocalGachaColors.current
    val accent = when (rating.tone) {
        AchievementTone.GREEN -> gachaColors.barGreat
        AchievementTone.PINK -> gachaColors.barHard
        AchievementTone.AMBER -> gachaColors.barNormal
        AchievementTone.BLUE -> MaterialTheme.colorScheme.primary
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                Brush.horizontalGradient(
                    colors = listOf(
                        accent.copy(alpha = if (gachaColors.isDark) 0.30f else 0.22f),
                        accent.copy(alpha = if (gachaColors.isDark) 0.10f else 0.06f)
                    )
                )
            )
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CompactTagBadge(
                text = "欧气评分",
                backgroundColor = accent,
                contentColor = if (rating.tone == AchievementTone.AMBER || rating.tone == AchievementTone.GREEN) {
                    Color(0xFF141821)
                } else {
                    Color.White
                }
            )
            Text(
                text = "《${rating.title}》",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold
            )
        }
        Text(
            text = rating.subtitle,
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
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
                            text = if (poolStat.expiredPityFromEndedBanner > 0) {
                                "上期已结束·水位清零"
                            } else {
                                "各期独立·结束清零"
                            },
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
    resolveAvatarUrl: (GameId, String, String, String) -> String?,
    resolveBannerPreviewUrl: (GameId, String, String, String) -> String?,
    assetVersion: Long
) {
    val gachaColors = LocalGachaColors.current
    val featuredPreviewUrl = remember(section.featuredItemId, section.featuredItemName, assetVersion) {
        if (section.featuredItemName != null || section.featuredItemId != null) {
            resolveBannerPreviewUrl(
                gameId,
                section.featuredItemId.orEmpty(),
                section.featuredItemName.orEmpty(),
                ""
            )
        } else null
    }
    val featuredAvatarUrl = remember(section.featuredItemId, section.featuredItemName, assetVersion) {
        if (section.featuredItemName != null || section.featuredItemId != null) {
            resolveAvatarUrl(
                gameId,
                section.featuredItemId.orEmpty(),
                section.featuredItemName.orEmpty(),
                ""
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
                            if (section.sparkProgressText != null) {
                                Text(
                                    text = section.sparkProgressText,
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
                // 1. 当前未出金垫抽行（若独立保底池已结束，清晰标注“已清零”而非误导性的“至今”）
                if (section.trailingPity > 0) {
                    val isExpiredPity = rule.pityResetsPerBanner && section.isBannerEnded
                    PendingPityRow(
                        gameId = gameId,
                        rule = rule,
                        pityCount = section.trailingPity,
                        label = if (isExpiredPity) "已清零" else "至今",
                        isExpired = isExpiredPity,
                        companions = section.trailingCompanions,
                        resolveAvatarUrl = resolveAvatarUrl,
                        assetVersion = assetVersion
                    )
                }

                // 2. 每次出金行（头像 + 日期 + 比例抽数色条 + 标签 + 伴生次高星小头像排）
                section.drops.forEach { drop ->
                    HighRarityDropRow(
                        gameId = gameId,
                        rule = rule,
                        drop = drop,
                        resolveAvatarUrl = resolveAvatarUrl,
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
                            resolveAvatarUrl = resolveAvatarUrl,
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
                            resolveAvatarUrl = resolveAvatarUrl,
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
    isExpired: Boolean = false,
    companions: List<CompanionItem>,
    resolveAvatarUrl: (GameId, String, String, String) -> String?,
    assetVersion: Long
) {
    val gachaColors = LocalGachaColors.current
    val luck = when {
        pityCount <= rule.luckGreatMax -> LuckLevel.GREAT
        pityCount <= rule.luckNormalMax -> LuckLevel.NORMAL
        else -> LuckLevel.HARD
    }
    val barColor = if (isExpired) {
        MaterialTheme.colorScheme.surfaceVariant
    } else {
        luckBarColor(luck)
    }
    val textColor = if (isExpired) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        gachaColors.barTextOnFill
    }
    val fraction = (pityCount.toFloat() / rule.hardPity.coerceAtLeast(1)).coerceIn(0.18f, 0.85f)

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
                    text = if (isExpired) "0" else "?",
                    fontSize = 18.sp,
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
                val barWidth = (maxWidth * fraction).coerceAtLeast(if (isExpired) 130.dp else 58.dp)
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
                        text = if (isExpired) "未出金 $pityCount 抽（池结束清零）" else "$pityCount 抽",
                        color = textColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (companions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(5.dp))
                CompanionAvatarRow(
                    gameId = gameId,
                    companions = companions,
                    resolveAvatarUrl = resolveAvatarUrl,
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
    resolveAvatarUrl: (GameId, String, String, String) -> String?,
    assetVersion: Long
) {
    val gachaColors = LocalGachaColors.current
    val barColor = luckBarColor(drop.luckLevel)
    val fraction = (drop.pullsSpent.toFloat() / rule.hardPity.coerceAtLeast(1)).coerceIn(0.16f, 0.82f)
    val avatarUrl = remember(drop.record.itemId, drop.record.itemName, assetVersion) {
        resolveAvatarUrl(
            gameId,
            drop.record.itemId,
            drop.record.itemName,
            drop.record.itemType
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
                    resolveAvatarUrl = resolveAvatarUrl,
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
    resolveAvatarUrl: (GameId, String, String, String) -> String?,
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
                resolveAvatarUrl(
                    gameId,
                    item.itemId,
                    item.itemName,
                    item.itemType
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

// ============================================================================
// Android Studio Split 实时预览（浅色纸感 / 暗黑高对比双主题，内置真实统计引擎数据）
// ============================================================================

@Preview(name = "1. 浅色纸感 · 终末地风格", showBackground = true, widthDp = 390, heightDp = 920)
@Composable
private fun DashboardPreviewLightEndfield() {
    val state = remember { buildPreviewEndfieldState() }
    GachaLogTheme(themeMode = AppThemeMode.LIGHT) {
        DashboardContent(state = state)
    }
}

@Preview(name = "2. 暗黑高对比 · 星铁风格", showBackground = true, widthDp = 390, heightDp = 920)
@Composable
private fun DashboardPreviewDarkHsr() {
    val state = remember { buildPreviewHsrState() }
    GachaLogTheme(themeMode = AppThemeMode.DARK) {
        DashboardContent(state = state)
    }
}

@Preview(name = "3. 浅色纸感 · 明日方舟（限定结束清零）", showBackground = true, widthDp = 390, heightDp = 920)
@Composable
private fun DashboardPreviewLightArknights() {
    val state = remember { buildPreviewArknightsState() }
    GachaLogTheme(themeMode = AppThemeMode.LIGHT) {
        DashboardContent(state = state)
    }
}

private fun buildPreviewEndfieldState(): DashboardUiState {
    val engine = GachaStatEngine()
    val account = GameAccountEntity(
        id = 1,
        gameId = GameId.ENDFIELD,
        serverChannel = ServerChannel.CN_OFFICIAL,
        uid = "1002568740",
        nickname = "管理员·浮白",
        isActive = true
    )
    val records = mutableListOf<GachaRecordEntity>()
    var seq = 1L

    fun pushBatch(poolId: String, poolName: String, cat: String, count: Int, midNames: List<String>, baseTs: Long, isFree: Boolean = false) {
        repeat(count) { idx ->
            val isMid = idx % 8 == 3
            records.add(
                GachaRecordEntity(
                    gameId = GameId.ENDFIELD,
                    serverChannel = ServerChannel.CN_OFFICIAL,
                    uid = account.uid,
                    recordId = "ef_${seq++}",
                    poolCategory = cat,
                    rawPoolType = cat,
                    poolId = poolId,
                    poolName = poolName,
                    itemName = if (isMid) midNames[idx % midNames.size] else "四星干员",
                    itemType = "干员",
                    rarity = if (isMid) 5 else 4,
                    isFree = isFree,
                    pulledAt = baseTs + seq * 1000L
                )
            )
        }
    }

    // 卡池 1：万物更新（47抽歪 + 12抽欧 + 免费十连）
    val ts1 = 1_760_500_000_000L
    pushBatch("ef_p1", "万物更新", PoolRulesRegistry.EF_CHAR_EVENT, 46, listOf("陈千语", "狼卫", "艾维文娜"), ts1)
    records.add(GachaRecordEntity(gameId = GameId.ENDFIELD, serverChannel = ServerChannel.CN_OFFICIAL, uid = account.uid, recordId = "ef_${seq++}", poolCategory = PoolRulesRegistry.EF_CHAR_EVENT, rawPoolType = "char", poolId = "ef_p1", poolName = "万物更新", itemName = "余烬", itemType = "干员", rarity = 6, pulledAt = ts1 + seq * 1000L))
    pushBatch("ef_p1", "万物更新", PoolRulesRegistry.EF_CHAR_EVENT, 11, listOf("佩丽卡", "安洁莉娜"), ts1 + 86_400_000L)
    records.add(GachaRecordEntity(gameId = GameId.ENDFIELD, serverChannel = ServerChannel.CN_OFFICIAL, uid = account.uid, recordId = "ef_${seq++}", poolCategory = PoolRulesRegistry.EF_CHAR_EVENT, rawPoolType = "char", poolId = "ef_p1", poolName = "万物更新", itemName = "洁尔佩塔", itemType = "干员", rarity = 6, pulledAt = ts1 + 86_400_000L + seq * 1000L))
    pushBatch("ef_p1", "万物更新", PoolRulesRegistry.EF_CHAR_EVENT, 10, listOf("赛希", "弧光"), ts1 + 90_000_000L, isFree = true)

    // 卡池 2：熔火再聚河（65抽保底 + 至今垫 5 抽）
    val ts2 = 1_762_500_000_000L
    pushBatch("ef_p2", "熔火再聚河", PoolRulesRegistry.EF_CHAR_EVENT, 64, listOf("陈千语", "佩丽卡", "狼卫", "赛希", "艾维文娜"), ts2)
    records.add(GachaRecordEntity(gameId = GameId.ENDFIELD, serverChannel = ServerChannel.CN_OFFICIAL, uid = account.uid, recordId = "ef_${seq++}", poolCategory = PoolRulesRegistry.EF_CHAR_EVENT, rawPoolType = "char", poolId = "ef_p2", poolName = "熔火再聚河", itemName = "莱万汀", itemType = "干员", rarity = 6, pulledAt = ts2 + seq * 1000L))
    pushBatch("ef_p2", "熔火再聚河", PoolRulesRegistry.EF_CHAR_EVENT, 5, listOf("弧光"), ts2 + 50_000_000L)

    // 庆典池（独立保底）
    pushBatch("ef_fest1", "辉光庆典寻访", PoolRulesRegistry.EF_CHAR_FESTIVAL, 20, listOf("陈千语", "佩丽卡"), ts2 + 55_000_000L)
    // 武器池独立计数
    pushBatch("ef_w1", "武库申领·熔铸", PoolRulesRegistry.EF_WEAPON, 27, listOf("五星长剑", "五星法杖"), ts2 + 60_000_000L)
    records.add(GachaRecordEntity(gameId = GameId.ENDFIELD, serverChannel = ServerChannel.CN_OFFICIAL, uid = account.uid, recordId = "ef_${seq++}", poolCategory = PoolRulesRegistry.EF_WEAPON, rawPoolType = "weapon", poolId = "ef_w1", poolName = "武库申领·熔铸", itemName = "熔铸之剑", itemType = "武器", rarity = 6, pulledAt = ts2 + 60_000_000L + seq * 1000L))
    // 基础常驻池独立计数
    pushBatch("ef_std1", "基础寻访", PoolRulesRegistry.EF_CHAR_STANDARD, 30, listOf("狼卫"), ts2 + 65_000_000L)

    val meta = listOf(
        PoolMetadataEntity(GameId.ENDFIELD, "ef_p1", PoolRulesRegistry.EF_CHAR_EVENT, "万物更新", """["洁尔佩塔"]"""),
        PoolMetadataEntity(GameId.ENDFIELD, "ef_p2", PoolRulesRegistry.EF_CHAR_EVENT, "熔火再聚河", """["莱万汀"]"""),
        PoolMetadataEntity(GameId.ENDFIELD, "ef_w1", PoolRulesRegistry.EF_WEAPON, "武库申领·熔铸", """["熔铸之剑"]""")
    )

    val summary = engine.computeAccountSummary(GameId.ENDFIELD, records, meta)
    return DashboardUiState(
        selectedGame = GameId.ENDFIELD,
        gameAccounts = listOf(account),
        activeAccount = account,
        summary = summary,
        selectedPoolCategory = PoolRulesRegistry.EF_CHAR_EVENT
    )
}

private fun buildPreviewHsrState(): DashboardUiState {
    val engine = GachaStatEngine()
    val account = GameAccountEntity(
        id = 2,
        gameId = GameId.HSR,
        serverChannel = ServerChannel.CN_OFFICIAL,
        uid = "100861234",
        nickname = "开拓者·星穹",
        isActive = true
    )
    val records = mutableListOf<GachaRecordEntity>()
    var seq = 1L

    fun addPulls(poolId: String, poolName: String, cat: String, count: Int, baseTs: Long) {
        val fourStars = listOf("停云", "佩拉", "加拉赫", "三月七", "玲可")
        repeat(count) { idx ->
            val isFour = idx % 9 == 4
            records.add(
                GachaRecordEntity(
                    gameId = GameId.HSR,
                    serverChannel = ServerChannel.CN_OFFICIAL,
                    uid = account.uid,
                    recordId = "hsr_${seq++}",
                    poolCategory = cat,
                    rawPoolType = if (cat == PoolRulesRegistry.HSR_CHAR_EVENT) "11" else "12",
                    poolId = poolId,
                    poolName = poolName,
                    itemName = if (isFour) fourStars[idx % fourStars.size] else "三星光锥",
                    itemType = if (isFour) "角色" else "光锥",
                    rarity = if (isFour) 4 else 3,
                    pulledAt = baseTs + seq * 1000L
                )
            )
        }
    }

    val ts1 = 1_755_000_000_000L
    // 78 抽歪姬子 + 16 抽大保底流萤
    addPulls("2041", "炽焰燃尽长夜", PoolRulesRegistry.HSR_CHAR_EVENT, 77, ts1)
    records.add(GachaRecordEntity(gameId = GameId.HSR, serverChannel = ServerChannel.CN_OFFICIAL, uid = account.uid, recordId = "hsr_${seq++}", poolCategory = PoolRulesRegistry.HSR_CHAR_EVENT, rawPoolType = "11", poolId = "2041", poolName = "炽焰燃尽长夜", itemId = "1003", itemName = "姬子", itemType = "角色", rarity = 5, pulledAt = ts1 + seq * 1000L))
    addPulls("2041", "炽焰燃尽长夜", PoolRulesRegistry.HSR_CHAR_EVENT, 15, ts1 + 3_600_000L)
    records.add(GachaRecordEntity(gameId = GameId.HSR, serverChannel = ServerChannel.CN_OFFICIAL, uid = account.uid, recordId = "hsr_${seq++}", poolCategory = PoolRulesRegistry.HSR_CHAR_EVENT, rawPoolType = "11", poolId = "2041", poolName = "炽焰燃尽长夜", itemId = "1310", itemName = "流萤", itemType = "角色", rarity = 5, pulledAt = ts1 + 3_600_000L + seq * 1000L))
    // 垫 12 抽留给下一池
    addPulls("2041", "炽焰燃尽长夜", PoolRulesRegistry.HSR_CHAR_EVENT, 12, ts1 + 7_200_000L)

    val ts2 = 1_758_000_000_000L
    // 新池 42 抽（总 54 抽，已垫 12 抽）出飞霄 + 至今 8 抽
    addPulls("2045", "天击逐风", PoolRulesRegistry.HSR_CHAR_EVENT, 41, ts2)
    records.add(GachaRecordEntity(gameId = GameId.HSR, serverChannel = ServerChannel.CN_OFFICIAL, uid = account.uid, recordId = "hsr_${seq++}", poolCategory = PoolRulesRegistry.HSR_CHAR_EVENT, rawPoolType = "11", poolId = "2045", poolName = "天击逐风", itemId = "1220", itemName = "飞霄", itemType = "角色", rarity = 5, pulledAt = ts2 + seq * 1000L))
    addPulls("2045", "天击逐风", PoolRulesRegistry.HSR_CHAR_EVENT, 8, ts2 + 3_600_000L)

    // 独立光锥池（绝不与角色池混算）
    addPulls("3045", "流光定影", PoolRulesRegistry.HSR_LC_EVENT, 64, ts2 + 7_200_000L)
    records.add(GachaRecordEntity(gameId = GameId.HSR, serverChannel = ServerChannel.CN_OFFICIAL, uid = account.uid, recordId = "hsr_${seq++}", poolCategory = PoolRulesRegistry.HSR_LC_EVENT, rawPoolType = "12", poolId = "3045", poolName = "流光定影", itemId = "23031", itemName = "我将，巡征追猎", itemType = "光锥", rarity = 5, pulledAt = ts2 + 7_200_000L + seq * 1000L))
    // 独立联动角色池（gacha_type=21，不与常规角色池共享保底）
    addPulls("2101", "命运联动跃迁", PoolRulesRegistry.HSR_COLLAB_CHAR, 35, ts2 + 9_000_000L)
    // 独立常驻池（gacha_type=1）
    addPulls("1", "群星跃迁", PoolRulesRegistry.HSR_STANDARD, 40, ts2 + 10_000_000L)

    val summary = engine.computeAccountSummary(GameId.HSR, records)
    return DashboardUiState(
        selectedGame = GameId.HSR,
        gameAccounts = listOf(account),
        activeAccount = account,
        summary = summary,
        selectedPoolCategory = PoolRulesRegistry.HSR_CHAR_EVENT
    )
}

private fun buildPreviewArknightsState(): DashboardUiState {
    val engine = GachaStatEngine()
    val account = GameAccountEntity(
        id = 3,
        gameId = GameId.ARKNIGHTS,
        serverChannel = ServerChannel.CN_OFFICIAL,
        uid = "56789012",
        nickname = "博士#0042",
        isActive = true
    )
    val records = mutableListOf<GachaRecordEntity>()
    var seq = 1L

    fun addAkPulls(poolId: String, poolName: String, cat: String, count: Int, baseTs: Long) {
        val fiveStars = listOf("拉普兰德", "德克萨斯", "白面鸮", "幽灵鲨", "极境")
        repeat(count) { idx ->
            val isFive = idx % 10 == 4
            records.add(
                GachaRecordEntity(
                    gameId = GameId.ARKNIGHTS,
                    serverChannel = ServerChannel.CN_OFFICIAL,
                    uid = account.uid,
                    recordId = "ak_${seq++}",
                    poolCategory = cat,
                    rawPoolType = cat,
                    poolId = poolId,
                    poolName = poolName,
                    itemName = if (isFive) fiveStars[idx % fiveStars.size] else "四星干员",
                    itemType = "干员",
                    rarity = if (isFive) 5 else 4,
                    pulledAt = baseTs + seq * 1000L
                )
            )
        }
    }

    // 限定池 1（已结束）：58 抽歪 1 个 + 24 抽中 UP + 卡池结束遗留 32 抽（水位应自动归 0！）
    val oldTs = 1_746_000_000_000L
    addAkPulls("ak_lim_1", "限定寻访·庆典（往期）", PoolRulesRegistry.AK_LIMITED, 57, oldTs)
    records.add(GachaRecordEntity(gameId = GameId.ARKNIGHTS, serverChannel = ServerChannel.CN_OFFICIAL, uid = account.uid, recordId = "ak_${seq++}", poolCategory = PoolRulesRegistry.AK_LIMITED, rawPoolType = "limited", poolId = "ak_lim_1", poolName = "限定寻访·庆典（往期）", itemName = "银灰", itemType = "干员", rarity = 6, pulledAt = oldTs + seq * 1000L))
    addAkPulls("ak_lim_1", "限定寻访·庆典（往期）", PoolRulesRegistry.AK_LIMITED, 23, oldTs + 3_600_000L)
    records.add(GachaRecordEntity(gameId = GameId.ARKNIGHTS, serverChannel = ServerChannel.CN_OFFICIAL, uid = account.uid, recordId = "ak_${seq++}", poolCategory = PoolRulesRegistry.AK_LIMITED, rawPoolType = "limited", poolId = "ak_lim_1", poolName = "限定寻访·庆典（往期）", itemName = "维什戴尔", itemType = "干员", rarity = 6, pulledAt = oldTs + 3_600_000L + seq * 1000L))
    addAkPulls("ak_lim_1", "限定寻访·庆典（往期）", PoolRulesRegistry.AK_LIMITED, 32, oldTs + 7_200_000L)

    // 标准寻访（跨期共享水位）
    addAkPulls("ak_std_1", "标准寻访", PoolRulesRegistry.AK_STANDARD, 20, oldTs + 86_400_000L)
    // 中坚寻访（与标准池独立）
    addAkPulls("ak_cls_1", "中坚寻访", PoolRulesRegistry.AK_CLASSIC, 15, oldTs + 90_000_000L)
    // 联动寻访（独立 120 抽保底）
    addAkPulls("ak_col_1", "联动寻访·迷宫饭", PoolRulesRegistry.AK_COLLAB, 40, oldTs + 95_000_000L)

    val meta = listOf(
        PoolMetadataEntity(
            gameId = GameId.ARKNIGHTS,
            poolId = "ak_lim_1",
            poolCategory = PoolRulesRegistry.AK_LIMITED,
            poolName = "限定寻访·庆典（往期）",
            upHighRarityJson = """["维什戴尔","逻各斯"]""",
            startAt = oldTs,
            endAt = oldTs + 14L * 86_400_000L
        )
    )

    val summary = engine.computeAccountSummary(
        gameId = GameId.ARKNIGHTS,
        ascendingRecords = records,
        poolMetadataList = meta,
        nowMillis = oldTs + 30L * 86_400_000L
    )
    return DashboardUiState(
        selectedGame = GameId.ARKNIGHTS,
        gameAccounts = listOf(account),
        activeAccount = account,
        summary = summary,
        selectedPoolCategory = PoolRulesRegistry.AK_LIMITED
    )
}
