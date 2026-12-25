package com.gachalog.app.ui.records

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gachalog.app.core.database.entity.GachaRecordEntity
import com.gachalog.app.core.metadata.ItemAssetResolver
import com.gachalog.app.core.stats.PoolRulesRegistry
import com.gachalog.app.ui.MainViewModel
import com.gachalog.app.ui.components.CharacterAvatar
import com.gachalog.app.ui.components.CompactTagBadge
import com.gachalog.app.ui.components.rarityAccentColor
import com.gachalog.app.ui.theme.LocalGachaColors

@Composable
fun RecordsScreen(viewModel: MainViewModel) {
    val activeAccount by viewModel.activeAccount.collectAsState()
    val records by viewModel.activeRecordsDescending.collectAsState()
    val assetIndex by viewModel.assetIndex.collectAsState()
    val gachaColors = LocalGachaColors.current

    var searchQuery by remember { mutableStateOf("") }
    var selectedRarity by remember { mutableStateOf<Int?>(null) }
    var selectedPoolCategory by remember { mutableStateOf<String?>(null) }

    val availableCategories = remember(records) {
        records.map { it.poolCategory }.distinct()
    }
    val rarityOptions = remember(activeAccount?.gameId) {
        val max = activeAccount?.gameId?.maxRarity ?: 6
        (max downTo 3).toList()
    }

    val filtered = remember(records, searchQuery, selectedRarity, selectedPoolCategory) {
        val query = searchQuery.trim()
        records.filter { rec ->
            val matchRarity = selectedRarity == null || rec.rarity == selectedRarity
            val matchPool = selectedPoolCategory == null || rec.poolCategory == selectedPoolCategory
            val matchQuery = query.isEmpty() ||
                rec.itemName.contains(query, ignoreCase = true) ||
                rec.poolName.contains(query, ignoreCase = true)
            matchRarity && matchPool && matchQuery
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Surface(color = gachaColors.cardBackground, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = activeAccount?.let { "${it.gameId.displayName} · 抽卡明细" } ?: "抽卡明细",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "共 ${filtered.size} / ${records.size} 条",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("搜索角色、武器或卡池名称", fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Rounded.Clear, contentDescription = "清除")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(8.dp))

                // 星级筛选
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = selectedRarity == null,
                        onClick = { selectedRarity = null },
                        label = { Text("全部星级") }
                    )
                    rarityOptions.forEach { rarity ->
                        FilterChip(
                            selected = selectedRarity == rarity,
                            onClick = { selectedRarity = if (selectedRarity == rarity) null else rarity },
                            label = { Text("${rarity}★") }
                        )
                    }
                }

                // 卡池大类筛选（严格区分不共享保底池）
                if (availableCategories.size > 1 && activeAccount != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = selectedPoolCategory == null,
                            onClick = { selectedPoolCategory = null },
                            label = { Text("全部卡池") }
                        )
                        availableCategories.forEach { category ->
                            val rule = PoolRulesRegistry.ruleFor(activeAccount!!.gameId, category)
                            FilterChip(
                                selected = selectedPoolCategory == category,
                                onClick = {
                                    selectedPoolCategory = if (selectedPoolCategory == category) null else category
                                },
                                label = { Text(rule.shortTabName) }
                            )
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = gachaColors.cardBorder, thickness = 0.8.dp)

        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (records.isEmpty()) "当前账号暂无抽卡记录" else "没有符合筛选条件的记录",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(
                    items = filtered,
                    key = { it.localId }
                ) { record ->
                    RecordRowItem(
                        record = record,
                        assetResolver = viewModel.assetResolver,
                        assetVersion = assetIndex.updatedAt
                    )
                }
            }
        }
    }
}

@Composable
private fun RecordRowItem(
    record: GachaRecordEntity,
    assetResolver: ItemAssetResolver,
    assetVersion: Long
) {
    val gachaColors = LocalGachaColors.current
    val accent = rarityAccentColor(record.rarity)
    val avatarUrl = remember(record.itemId, record.itemName, assetVersion) {
        assetResolver.resolveAvatarUrl(
            gameId = record.gameId,
            itemId = record.itemId,
            itemName = record.itemName,
            itemType = record.itemType
        )
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = gachaColors.cardBackground,
        border = BorderStroke(
            width = if (record.rarity >= record.gameId.maxRarity) 1.2.dp else 0.8.dp,
            color = if (record.rarity >= record.gameId.maxRarity) accent.copy(alpha = 0.65f) else gachaColors.cardBorder
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CharacterAvatar(
                name = record.itemName,
                rarity = record.rarity,
                avatarUrl = avatarUrl,
                size = 38.dp,
                cornerRadius = 8.dp
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = record.itemName,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (record.rarity >= record.gameId.maxRarity - 1) accent else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    CompactTagBadge(
                        text = "${record.rarity}★",
                        backgroundColor = accent.copy(alpha = 0.2f),
                        contentColor = accent
                    )
                    if (record.isFree) {
                        CompactTagBadge(
                            text = "免费",
                            backgroundColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = record.poolName.ifBlank {
                        PoolRulesRegistry.ruleFor(record.gameId, record.poolCategory).displayName
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = record.rawTimeText.ifBlank { "-" },
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
