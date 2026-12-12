package dev.chanooh.alert.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.ManageSearch
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chanooh.alert.alarm.RingingState
import dev.chanooh.alert.alert.AlertActionBadgeKind
import dev.chanooh.alert.alert.AlertFlowLeg
import dev.chanooh.alert.alert.AlertHistoryItem
import dev.chanooh.alert.alert.AlertLevel
import dev.chanooh.alert.alert.AlertSummaryDigest
import dev.chanooh.alert.alert.AlertTextParser
import dev.chanooh.alert.alert.CleanupPreset
import dev.chanooh.alert.alert.ExtractedEntity
import dev.chanooh.alert.alert.ExtractedEntityKind
import dev.chanooh.alert.alert.InboxCategoryFilter
import dev.chanooh.alert.alert.InboxDisplayEntry
import dev.chanooh.alert.alert.InboxFilter
import dev.chanooh.alert.alert.matchesCleanupPreset
import dev.chanooh.alert.settings.AppSettings
import dev.chanooh.alert.trade.BtcInspection
import dev.chanooh.alert.trade.TradeAnalysis
import dev.chanooh.alert.trade.TradeDesk
import dev.chanooh.alert.trade.TradeInput
import dev.chanooh.alert.ui.theme.LocalAlertColors
import kotlinx.coroutines.launch

internal fun actionTint(kind: AlertActionBadgeKind, fallback: Color): Color = when (kind) {
    AlertActionBadgeKind.OUTER_BUY -> Color(0xFF16A34A)
    AlertActionBadgeKind.OUTER_SELL, AlertActionBadgeKind.INNER_SELL -> Color(0xFFDC2626)
    AlertActionBadgeKind.OUTER_SWAP -> Color(0xFF2563EB)
    AlertActionBadgeKind.LAUNCH_BUY, AlertActionBadgeKind.INNER_BUY -> Color(0xFFEA580C)
    AlertActionBadgeKind.CURVE_CANDIDATE -> Color(0xFFD97706)
    AlertActionBadgeKind.BRIDGE -> Color(0xFF7C3AED)
    AlertActionBadgeKind.IDO -> Color(0xFF0284C7)
    AlertActionBadgeKind.PAID_CLUSTER -> Color(0xFFDC2626)
    AlertActionBadgeKind.PAID_CONTRACT -> Color(0xFF64748B)
    AlertActionBadgeKind.BATCH_GAS -> Color(0xFFEA580C)
    AlertActionBadgeKind.MINT, AlertActionBadgeKind.MINT_ASSISTED -> Color(0xFF0D9488)
    AlertActionBadgeKind.GENERIC -> fallback
}

@Composable
fun NotificationTab(
    history: List<AlertHistoryItem>,
    filteredHistory: List<AlertHistoryItem>,
    foldedEntries: List<InboxDisplayEntry>,
    selectedFilter: InboxFilter,
    onSelectFilter: (InboxFilter) -> Unit,
    selectedCategoryFilter: InboxCategoryFilter = InboxCategoryFilter.ALL,
    onSelectCategoryFilter: (InboxCategoryFilter) -> Unit = {},
    searchVisible: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onCloseSearch: () -> Unit,
    selectionMode: Boolean,
    selectedIds: Set<String>,
    onEnterSelection: (Set<String>) -> Unit,
    onToggleSelect: (Set<String>) -> Unit,
    onSelectAllVisible: () -> Unit,
    onCancelSelection: () -> Unit,
    onDeleteSelected: () -> Unit,
    ringingState: RingingState,
    activeCriticalIds: List<String>,
    settings: AppSettings,
    nowMillis: Long,
    onAcknowledgeAllCritical: () -> Unit,
    onStopRinging: () -> Unit,
    onResumeSound: () -> Unit,
    onOpenDetail: (InboxDisplayEntry) -> Unit,
    onQuickTrade: (AlertHistoryItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val unreadCount = remember(history) { history.count { !it.read } }
    val criticalCount = remember(history) { history.count { it.level == AlertLevel.CRITICAL } }
    val urgentCount = remember(history) { history.count { it.level == AlertLevel.URGENT } }
    val warningCount = remember(history) { history.count { it.level == AlertLevel.WARNING } }
    val infoCount = remember(history) { history.count { it.level == AlertLevel.INFO } }

    Column(modifier = modifier.fillMaxSize()) {
        ActiveRingingOrCriticalBanner(
            ringingState = ringingState,
            activeCriticalIds = activeCriticalIds,
            history = history,
            onAcknowledgeAllCritical = onAcknowledgeAllCritical,
            onStopRinging = onStopRinging
        )

        MutedNoticeBanner(
            settings = settings,
            nowMillis = nowMillis,
            onResumeSound = onResumeSound
        )

        AnimatedVisibility(visible = searchVisible) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                placeholder = { Text("搜索标题、项目名、地址或关键词…") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    IconButton(onClick = {
                        if (searchQuery.isNotEmpty()) onSearchQueryChange("") else onCloseSearch()
                    }) {
                        Icon(Icons.Rounded.Close, contentDescription = "清除搜索")
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp)
            )
        }

        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(InboxFilter.entries) { filter ->
                val count = when (filter) {
                    InboxFilter.ALL -> history.size
                    InboxFilter.UNREAD -> unreadCount
                    InboxFilter.CRITICAL -> criticalCount
                    InboxFilter.URGENT -> urgentCount
                    InboxFilter.WARNING -> warningCount
                    InboxFilter.INFO -> infoCount
                }
                val label = if (count > 0 && filter != InboxFilter.ALL) {
                    "${filterLabel(filter)} $count"
                } else if (filter == InboxFilter.ALL && history.isNotEmpty()) {
                    "全部 ${history.size}"
                } else {
                    filterLabel(filter)
                }
                FilterChip(
                    selected = selectedFilter == filter,
                    onClick = { onSelectFilter(filter) },
                    label = {
                        Text(
                            text = label,
                            fontWeight = if (selectedFilter == filter) FontWeight.SemiBold else FontWeight.Normal
                        )
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                )
            }
        }

        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(InboxCategoryFilter.entries) { category ->
                val selected = selectedCategoryFilter == category
                val customActive = selected && category != InboxCategoryFilter.ALL
                FilterChip(
                    selected = selected,
                    onClick = {
                        onSelectCategoryFilter(
                            if (selected && category != InboxCategoryFilter.ALL) InboxCategoryFilter.ALL else category
                        )
                    },
                    label = {
                        Text(
                            text = category.label,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = if (customActive) Color(0x33EA580C) else MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = if (customActive) Color(0xFFEA580C) else MaterialTheme.colorScheme.onPrimaryContainer
                    )
                )
            }
        }

        if (foldedEntries.isEmpty()) {
            EmptyInboxState(
                hasAnyHistory = history.isNotEmpty(),
                hasFilterOrSearch = selectedFilter != InboxFilter.ALL || selectedCategoryFilter != InboxCategoryFilter.ALL || searchQuery.isNotBlank(),
                onResetFilter = {
                    onSelectFilter(InboxFilter.ALL)
                    onSearchQueryChange("")
                },
                modifier = Modifier.weight(1f)
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                items(
                    items = foldedEntries,
                    key = { it.id }
                ) { entry ->
                    val entryIds = remember(entry.groupedItems) { entry.groupedItems.map { it.id }.toSet() }
                    AlertHistoryCard(
                        entry = entry,
                        nowMillis = nowMillis,
                        selectionMode = selectionMode,
                        selected = selectedIds.containsAll(entryIds),
                        onClick = {
                            if (selectionMode) onToggleSelect(entryIds)
                            else onOpenDetail(entry)
                        },
                        onLongClick = {
                            if (!selectionMode) onEnterSelection(entryIds)
                            else onToggleSelect(entryIds)
                        },
                        onQuickTrade = { onQuickTrade(entry.primary) }
                    )
                }
                item { Spacer(Modifier.height(12.dp)) }
            }
        }

        AnimatedVisibility(visible = selectionMode) {
            SelectionActionBar(
                selectedCount = selectedIds.size,
                totalVisible = filteredHistory.size,
                onSelectAll = onSelectAllVisible,
                onCancel = onCancelSelection,
                onDelete = onDeleteSelected
            )
        }
    }
}

@Composable
private fun ActiveRingingOrCriticalBanner(
    ringingState: RingingState,
    activeCriticalIds: List<String>,
    history: List<AlertHistoryItem>,
    onAcknowledgeAllCritical: () -> Unit,
    onStopRinging: () -> Unit
) {
    val colors = LocalAlertColors.current
    val hasActiveCritical = ringingState.criticalActive || activeCriticalIds.isNotEmpty()
    val hasActiveUrgent = !hasActiveCritical && ringingState.urgentActive

    AnimatedVisibility(visible = hasActiveCritical) {
        val latestCriticalTitle = ringingState.criticalTitle.ifBlank {
            history.firstOrNull { it.id in activeCriticalIds }?.title.orEmpty()
        }.ifBlank { "存在待确认的 Critical 告警" }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            shape = RoundedCornerShape(16.dp),
            color = colors.criticalContainer,
            border = BorderStroke(1.dp, colors.critical.copy(alpha = 0.55f))
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.NotificationsActive,
                        contentDescription = null,
                        tint = colors.critical,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = if (ringingState.criticalActive) "Critical 正在响铃" else "Critical 等待确认",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.critical
                    )
                }
                Text(
                    text = latestCriticalTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onAcknowledgeAllCritical,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.critical)
                    ) {
                        Text("确认并停止")
                    }
                    if (ringingState.criticalActive) {
                        OutlinedButton(
                            onClick = onStopRinging,
                            border = BorderStroke(1.dp, colors.critical.copy(alpha = 0.6f))
                        ) {
                            Text("只停响", color = colors.critical)
                        }
                    }
                }
            }
        }
    }

    AnimatedVisibility(visible = hasActiveUrgent) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            shape = RoundedCornerShape(16.dp),
            color = colors.urgentContainer,
            border = BorderStroke(1.dp, colors.urgent.copy(alpha = 0.55f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.NotificationsActive,
                        contentDescription = null,
                        tint = colors.urgent,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "Urgent 正在响铃",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = colors.urgent
                        )
                        if (ringingState.urgentTitle.isNotBlank()) {
                            Text(
                                text = ringingState.urgentTitle,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = onStopRinging,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.urgent),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text("停止响铃")
                }
            }
        }
    }
}

@Composable
private fun MutedNoticeBanner(
    settings: AppSettings,
    nowMillis: Long,
    onResumeSound: () -> Unit
) {
    val colors = LocalAlertColors.current
    val isSilent = settings.isEffectivelySilent(nowMillis)
    AnimatedVisibility(visible = isSilent) {
        val label = when {
            settings.silentModeEnabled -> "持续静音中 · 仅静默接收通知"
            else -> "临时静音中 · 剩余 ${AlertTextParser.formatRemainingMute(settings.remainingMuteMillis(nowMillis))}"
        }
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            shape = RoundedCornerShape(12.dp),
            color = colors.mutedBannerBg
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VolumeOff,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = colors.mutedBannerFg
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.mutedBannerFg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(
                    onClick = onResumeSound,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "恢复响铃",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.mutedBannerFg
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun AlertHistoryCard(
    entry: InboxDisplayEntry,
    nowMillis: Long,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onQuickTrade: () -> Unit
) {
    val item = entry.primary
    val visual = levelVisual(item.level)
    val digest = remember(item.id, item.message, item.title) { AlertSummaryDigest.parse(item) }
    val entities = remember(item.id, item.message) {
        if (digest.isWalletMonitorAlert) emptyList() else AlertTextParser.extractEntities(item.message)
    }
    val canTrade = remember(item.id, item.message, item.trade, digest.isBtc) { !digest.isBtc && TradeInput.alert(item) != null }
    val relativeTime = remember(item.createdAt, nowMillis / 30_000L) {
        AlertTextParser.formatRelativeTime(item.createdAt, nowMillis)
    }
    val stripeColor = if (digest.isWalletMonitorAlert || digest.actionKind != AlertActionBadgeKind.GENERIC) {
        actionTint(digest.actionKind, visual.accent)
    } else visual.accent

    val cardColor = when {
        selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        entry.hasUnread -> MaterialTheme.colorScheme.surface
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = when {
        selected -> MaterialTheme.colorScheme.primary
        item.level == AlertLevel.CRITICAL && !item.acknowledged -> visual.accent.copy(alpha = 0.65f)
        entry.hasUnread && digest.isWalletMonitorAlert -> stripeColor.copy(alpha = 0.35f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = cardColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
        tonalElevation = if (entry.hasUnread) 1.dp else 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(stripeColor)
            )
            if (selectionMode) {
                Box(
                    modifier = Modifier
                        .padding(start = 4.dp)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.Center
                ) {
                    Checkbox(checked = selected, onCheckedChange = { onClick() })
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 13.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (digest.isWalletMonitorAlert || digest.actionKind != AlertActionBadgeKind.GENERIC) {
                            ActionPill(label = digest.actionKind.label, tint = stripeColor)
                            if (digest.chainDisplayName.isNotEmpty()) {
                                SoftTagPill(
                                    text = digest.chainDisplayName,
                                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        } else {
                            LevelBadge(level = item.level)
                        }
                        if (entry.isFolded) {
                            SoftTagPill(
                                text = "×${entry.count}",
                                containerColor = stripeColor.copy(alpha = 0.16f),
                                contentColor = stripeColor
                            )
                        }
                        if (entry.hasUnread) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(stripeColor)
                            )
                        }
                        if (item.level == AlertLevel.CRITICAL && !item.acknowledged) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = visual.accent
                            ) {
                                Text(
                                    text = "待确认",
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                    Text(
                        text = relativeTime,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (digest.isWalletMonitorAlert || digest.actionKind != AlertActionBadgeKind.GENERIC) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            val flowLine = digest.flowOneLiner
                            if (flowLine != null) {
                                Text(
                                    text = flowLine,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = if (entry.hasUnread) FontWeight.ExtraBold else FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            } else {
                                Text(
                                    text = item.walletSummary ?: item.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = if (entry.hasUnread) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                digest.groups.take(3).forEach { group ->
                                    SoftTagPill(
                                        text = group,
                                        containerColor = stripeColor.copy(alpha = 0.13f),
                                        contentColor = stripeColor
                                    )
                                }
                                if (digest.protocolLabel.isNotEmpty()) {
                                    SoftTagPill(
                                        text = digest.protocolLabel,
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (digest.reasonNote.isNotEmpty()) {
                                Text(
                                    text = digest.reasonNote,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (!selectionMode && canTrade) {
                            Spacer(Modifier.width(6.dp))
                            Surface(
                                onClick = onQuickTrade,
                                shape = RoundedCornerShape(10.dp),
                                color = stripeColor.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, stripeColor.copy(alpha = 0.35f))
                            ) {
                                Box(
                                    modifier = Modifier.size(36.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Bolt,
                                        contentDescription = "闪电交易",
                                        tint = stripeColor,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (!item.read) FontWeight.Bold else FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Text(
                        text = item.walletSummary ?: item.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (entities.isNotEmpty()) {
                        Row(
                            modifier = Modifier.padding(top = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            entities.take(2).forEach { entity ->
                                EntityPreviewChip(entity = entity)
                            }
                            if (entities.size > 2) {
                                Text(
                                    text = "+${entities.size - 2}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionPill(label: String, tint: Color) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = tint
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )
    }
}

@Composable
private fun SoftTagPill(
    text: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(
        shape = RoundedCornerShape(7.dp),
        color = containerColor
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun LevelBadge(level: AlertLevel) {
    val visual = levelVisual(level)
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = visual.container
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = visual.icon,
                contentDescription = null,
                modifier = Modifier.size(13.dp),
                tint = visual.accent
            )
            Text(
                text = visual.shortLabel,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = visual.accent
            )
        }
    }
}

@Composable
private fun EntityPreviewChip(entity: ExtractedEntity) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = if (entity.kind == ExtractedEntityKind.URL) {
                    Icons.Rounded.Link
                } else {
                    Icons.Rounded.Tag
                },
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                text = entity.displayLabel,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = if (entity.kind == ExtractedEntityKind.URL) FontFamily.Default else FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SelectionActionBar(
    selectedCount: Int,
    totalVisible: Int,
    onSelectAll: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onCancel) { Text("取消") }
                TextButton(onClick = onSelectAll) {
                    Text(if (selectedCount >= totalVisible && totalVisible > 0) "取消全选" else "全选")
                }
            }
            Button(
                onClick = onDelete,
                enabled = selectedCount > 0,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            ) {
                Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("删除 ($selectedCount)")
            }
        }
    }
}

@Composable
private fun EmptyInboxState(
    hasAnyHistory: Boolean,
    hasFilterOrSearch: Boolean,
    onResetFilter: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = if (hasFilterOrSearch) Icons.Rounded.Search else Icons.Rounded.NotificationsOff,
            contentDescription = null,
            modifier = Modifier.size(44.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = if (hasFilterOrSearch) "没有匹配的告警" else "暂无通知",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (hasFilterOrSearch) {
                "尝试切换级别筛选或清空搜索关键词。"
            } else {
                "收到推送后，告警会按时间与级别显示在这里。"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (hasAnyHistory && hasFilterOrSearch) {
            Spacer(Modifier.height(14.dp))
            OutlinedButton(onClick = onResetFilter) {
                Text("重置筛选")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AlertDetailSheet(
    item: AlertHistoryItem,
    tradeDesk: TradeDesk,
    foldedSiblings: List<AlertHistoryItem> = emptyList(),
    nowMillis: Long = System.currentTimeMillis(),
    onDismiss: () -> Unit,
    onOpenTrade: (() -> Unit)? = null,
    onAcknowledgeCritical: (String) -> Unit,
    onDeleteConfirmed: (AlertHistoryItem) -> Unit,
    onDeleteGroup: ((List<AlertHistoryItem>) -> Unit)? = null,
    onFeedback: (String) -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val visual = levelVisual(item.level)
    val colors = LocalAlertColors.current
    val digest = remember(item.id, item.message, item.title) { AlertSummaryDigest.parse(item) }
    val entities = remember(item.id, item.message) { AlertTextParser.extractEntities(item.message) }
    val isHero = digest.isWalletMonitorAlert || digest.actionKind != AlertActionBadgeKind.GENERIC
    val tint = actionTint(digest.actionKind, visual.accent)
    val evmInput = remember(item.id, item.message, item.trade, digest.isBtc) {
        if (digest.isBtc) null else TradeInput.alert(item)
    }
    val canInspectBtc = digest.isBtc && digest.txHash.isNotBlank()
    val canInspectEvm = evmInput != null && (evmInput.tx.isNotBlank() || evmInput.token.isNotBlank())

    var showDeleteConfirm by remember(item.id) { mutableStateOf(false) }
    var showRawDetails by remember(item.id) { mutableStateOf(!isHero) }
    var showFoldedList by remember(item.id) { mutableStateOf(false) }

    // Inline inspection state (stays right inside the notification panel, never jumps tabs)
    val inspectScope = rememberCoroutineScope()
    var inspecting by remember(item.id) { mutableStateOf(false) }
    var inspectError by remember(item.id) { mutableStateOf<String?>(null) }
    var evmAnalysis by remember(item.id) { mutableStateOf<TradeAnalysis?>(null) }
    var btcInspection by remember(item.id) { mutableStateOf<BtcInspection?>(null) }
    var activeBtcTxid by remember(item.id, digest.txHash) { mutableStateOf(digest.txHash) }

    fun triggerEvmInspect(forceRefresh: Boolean) {
        val input = evmInput ?: return
        inspectScope.launch {
            inspecting = true
            inspectError = null
            tradeDesk.inspectEvmForPanel(input, forceRefresh = forceRefresh)
                .onSuccess { evmAnalysis = it }
                .onFailure { inspectError = it.message ?: "EVM 链上解析失败" }
            inspecting = false
        }
    }

    fun triggerBtcInspect(targetTxid: String, forceRefresh: Boolean) {
        if (targetTxid.isBlank()) return
        inspectScope.launch {
            activeBtcTxid = targetTxid
            inspecting = true
            inspectError = null
            tradeDesk.inspectBtcForPanel(targetTxid, digest.payerWallet, forceRefresh = forceRefresh)
                .onSuccess { btcInspection = it }
                .onFailure { inspectError = it.message ?: "BTC 本地解析失败" }
            inspecting = false
        }
    }

    val linkifiedMessage = remember(item.message, colors.info) {
        buildLinkifiedText(
            text = item.message,
            linkColor = colors.info,
            onOpenUrl = { url ->
                if (!openUrlInBrowser(context, url)) {
                    onFeedback("无法打开链接")
                }
            }
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (isHero) {
                // Hero Trading Summary Card (Mobile-First)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.2.dp, tint.copy(alpha = 0.35f))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Row 1: Dedicated utility bar (time on left, icon actions on right) so badges never collide
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = AlertTextParser.formatRelativeTime(item.createdAt, nowMillis) +
                                    " · " + AlertTextParser.formatFullTime(item.createdAt),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.width(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (digest.txExplorerUrl.isNotEmpty()) {
                                    CompactIconBox(Icons.Rounded.OpenInNew, "浏览器查看交易") {
                                        if (!openUrlInBrowser(context, digest.txExplorerUrl)) onFeedback("无法打开链接")
                                    }
                                }
                                if (digest.txHash.isNotEmpty()) {
                                    CompactIconBox(Icons.Rounded.Tag, "复制 TxHash") {
                                        if (copyToClipboard(context, "TxHash", digest.txHash)) onFeedback("已复制 TxHash")
                                    }
                                }
                                CompactIconBox(Icons.Rounded.Delete, "删除", tint = MaterialTheme.colorScheme.error) {
                                    showDeleteConfirm = true
                                }
                            }
                        }

                        // Row 2: Full-width Action + Chain + Asset + Protocol + Groups badges
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            ActionPill(label = digest.actionKind.label, tint = tint)
                            if (digest.chainDisplayName.isNotEmpty()) {
                                SoftTagPill(
                                    text = digest.chainDisplayName,
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            if (digest.tokenSymbol.isNotEmpty()) {
                                val assetLabel = if (digest.isNftMint && digest.nftTokenId.isNotEmpty()) {
                                    "${digest.tokenSymbol} #${digest.nftTokenId}"
                                } else {
                                    digest.tokenSymbol
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = tint.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, tint.copy(alpha = 0.35f))
                                ) {
                                    Text(
                                        text = assetLabel,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (digest.protocolLabel.isNotEmpty()) {
                                SoftTagPill(
                                    text = digest.protocolLabel,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            digest.groups.forEach { group ->
                                SoftTagPill(
                                    text = group,
                                    containerColor = tint.copy(alpha = 0.14f),
                                    contentColor = tint
                                )
                            }
                        }

                        // Row 3: Adaptive Asset Flow Hero Banner (stacks vertically when long to avoid overlap/clipping)
                        if (digest.outLeg != null || digest.inLeg != null) {
                            val outLen = digest.outLeg?.displayText?.length ?: 0
                            val inLen = digest.inLeg?.displayText?.length ?: 0
                            val stackVertically = outLen > 14 || inLen > 14
                            val inFallback = if (digest.destinationChain.isNotEmpty()) "跨链 → ${digest.destinationChain}" else "目标资产"
                            val outAccent = if (digest.actionKind == AlertActionBadgeKind.OUTER_SELL) tint
                            else MaterialTheme.colorScheme.onSurface

                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = tint.copy(alpha = 0.09f),
                                border = BorderStroke(1.dp, tint.copy(alpha = 0.28f))
                            ) {
                                if (stackVertically) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        HeroFlowLegView(
                                            leg = digest.outLeg,
                                            fallback = "流出",
                                            accent = outAccent,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        Icon(
                                            imageVector = Icons.Rounded.ArrowDownward,
                                            contentDescription = null,
                                            tint = tint,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        HeroFlowLegView(
                                            leg = digest.inLeg,
                                            fallback = inFallback,
                                            accent = tint,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                } else {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        HeroFlowLegView(
                                            leg = digest.outLeg,
                                            fallback = "流出",
                                            accent = outAccent,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                            contentDescription = null,
                                            tint = tint,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        HeroFlowLegView(
                                            leg = digest.inLeg,
                                            fallback = inFallback,
                                            accent = tint,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }

                        // Row 4: Inline Parse CTA (renders right here without jumping to TradeTab!) + optional EVM trade shortcut
                        if (canInspectBtc) {
                            Button(
                                onClick = {
                                    triggerBtcInspect(
                                        targetTxid = activeBtcTxid.ifBlank { digest.txHash },
                                        forceRefresh = btcInspection != null
                                    )
                                },
                                enabled = !inspecting,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(46.dp),
                                shape = RoundedCornerShape(13.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEA580C))
                            ) {
                                if (inspecting) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = Color.White
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("正在本地深度解析 BTC…", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                } else {
                                    Icon(
                                        imageVector = if (btcInspection == null) Icons.Rounded.ManageSearch else Icons.Rounded.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(19.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = if (btcInspection == null) "本地深度解析 BTC（Alkanes / Runes / 铭文）" else "重新解析 BTC 交易",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (btcInspection == null) {
                                BtcQuickLinksRow(
                                    txid = digest.txHash,
                                    onOpenUrl = { url ->
                                        if (!openUrlInBrowser(context, url)) onFeedback("无法打开链接")
                                    }
                                )
                            }
                        } else if (canInspectEvm) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Button(
                                    onClick = { triggerEvmInspect(forceRefresh = evmAnalysis != null) },
                                    enabled = !inspecting,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(46.dp),
                                    shape = RoundedCornerShape(13.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = tint)
                                ) {
                                    if (inspecting) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = Color.White
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text("解析中…", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    } else {
                                        Icon(
                                            imageVector = if (evmAnalysis == null) Icons.Rounded.ManageSearch else Icons.Rounded.Refresh,
                                            contentDescription = null,
                                            modifier = Modifier.size(19.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = if (evmAnalysis == null) "链上解析详情" else "刷新解析",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                if (onOpenTrade != null) {
                                    OutlinedButton(
                                        onClick = onOpenTrade,
                                        modifier = Modifier.height(46.dp),
                                        shape = RoundedCornerShape(13.dp),
                                        contentPadding = PaddingValues(horizontal = 14.dp)
                                    ) {
                                        Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(17.dp), tint = tint)
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = "去交易",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = tint
                                        )
                                    }
                                }
                            }
                        }

                        // Inline Inspection Error Banner
                        inspectError?.let { err ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f))
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Rounded.ErrorOutline, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                                    Text(
                                        text = err,
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }
                        }

                        // Inline Parsed Result Card (right inside this panel, zero tab jump!)
                        btcInspection?.let { btc ->
                            InlineBtcInspectionCard(
                                inspection = btc,
                                originalTxid = digest.txHash,
                                onDrillTx = { nextTx -> triggerBtcInspect(nextTx, forceRefresh = false) },
                                onCopy = { label, text ->
                                    if (copyToClipboard(context, label, text)) onFeedback("已复制 $label")
                                },
                                onOpenUrl = { url ->
                                    if (!openUrlInBrowser(context, url)) onFeedback("无法打开链接")
                                }
                            )
                        }
                        evmAnalysis?.let { analysis ->
                            InlineEvmInspectionCard(
                                analysis = analysis,
                                onCopy = { label, text ->
                                    if (copyToClipboard(context, label, text)) onFeedback("已复制 $label")
                                },
                                onOpenUrl = { url ->
                                    if (!openUrlInBrowser(context, url)) onFeedback("无法打开链接")
                                }
                            )
                        }

                        // Row 5: Compact Identity Rows (Token CA / BTC Asset / Payer Wallet / Target Contract)
                        if (digest.tokenAddress.isNotEmpty()) {
                            val tokenRowTitle = when {
                                digest.isBtc && digest.tokenSymbol.isNotEmpty() -> "BTC 资产 · ${digest.tokenSymbol}"
                                digest.isBtc -> "BTC 资产"
                                digest.tokenSymbol.isNotEmpty() -> "代币 CA · ${digest.tokenSymbol}"
                                else -> "代币 CA"
                            }
                            IdentityActionStrip(
                                title = tokenRowTitle,
                                address = digest.tokenAddress,
                                highlightTint = tint,
                                explorerUrl = digest.tokenExplorerUrl,
                                dexScreenerUrl = digest.dexScreenerUrl,
                                abbreviateAddress = !digest.isBtc || digest.tokenAddress.length > 28,
                                onCopy = {
                                    if (copyToClipboard(context, if (digest.isBtc) "BTC 资产" else "代币 CA", digest.tokenAddress)) {
                                        onFeedback(if (digest.isBtc) "已复制 BTC 资产" else "已复制代币 CA")
                                    }
                                },
                                onOpenUrl = { url ->
                                    if (!openUrlInBrowser(context, url)) onFeedback("无法打开链接")
                                }
                            )
                        }
                        if (digest.payerWallet.isNotEmpty()) {
                            IdentityActionStrip(
                                title = if (digest.isBtc) "监控钱包" else "付款钱包",
                                address = digest.payerWallet,
                                highlightTint = null,
                                explorerUrl = digest.walletExplorerUrl,
                                dexScreenerUrl = "",
                                onCopy = {
                                    if (copyToClipboard(context, "钱包地址", digest.payerWallet)) onFeedback("已复制钱包地址")
                                },
                                onOpenUrl = { url ->
                                    if (!openUrlInBrowser(context, url)) onFeedback("无法打开链接")
                                }
                            )
                        }
                        if (digest.targetContract.isNotEmpty()) {
                            IdentityActionStrip(
                                title = if (digest.methodSelector.isNotEmpty()) "交互合约 · ${digest.methodSelector}" else "交互合约",
                                address = digest.targetContract,
                                highlightTint = null,
                                explorerUrl = digest.targetExplorerUrl,
                                dexScreenerUrl = "",
                                onCopy = {
                                    if (copyToClipboard(context, "交互合约", digest.targetContract)) onFeedback("已复制交互合约")
                                },
                                onOpenUrl = { url ->
                                    if (!openUrlInBrowser(context, url)) onFeedback("无法打开链接")
                                }
                            )
                        }

                        if (digest.reasonNote.isNotEmpty()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Info,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = digest.reasonNote,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            } else {
                // Non-WalletMonitor generic alert header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LevelBadge(level = item.level)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (item.acknowledged) {
                            Icon(Icons.Rounded.CheckCircle, null, Modifier.size(16.dp), tint = colors.success)
                            Text("已确认", style = MaterialTheme.typography.labelMedium, color = colors.success, fontWeight = FontWeight.SemiBold)
                        } else {
                            Text("等待确认", style = MaterialTheme.typography.labelMedium, color = visual.accent, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Text(item.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(AlertTextParser.formatFullTime(item.createdAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (canInspectBtc || canInspectEvm) {
                    Button(
                        onClick = {
                            if (canInspectBtc) {
                                triggerBtcInspect(activeBtcTxid.ifBlank { digest.txHash }, forceRefresh = btcInspection != null)
                            } else {
                                triggerEvmInspect(forceRefresh = evmAnalysis != null)
                            }
                        },
                        enabled = !inspecting,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        if (inspecting) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                            Spacer(Modifier.width(8.dp))
                            Text("解析中…", fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.Rounded.ManageSearch, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (canInspectBtc) "本地深度解析 BTC" else "链上解析详情", fontWeight = FontWeight.Bold)
                        }
                    }
                    inspectError?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    btcInspection?.let { btc ->
                        InlineBtcInspectionCard(
                            inspection = btc,
                            originalTxid = digest.txHash,
                            onDrillTx = { nextTx -> triggerBtcInspect(nextTx, forceRefresh = false) },
                            onCopy = { label, text -> if (copyToClipboard(context, label, text)) onFeedback("已复制 $label") },
                            onOpenUrl = { url -> if (!openUrlInBrowser(context, url)) onFeedback("无法打开链接") }
                        )
                    }
                    evmAnalysis?.let { analysis ->
                        InlineEvmInspectionCard(
                            analysis = analysis,
                            onCopy = { label, text -> if (copyToClipboard(context, label, text)) onFeedback("已复制 $label") },
                            onOpenUrl = { url -> if (!openUrlInBrowser(context, url)) onFeedback("无法打开链接") }
                        )
                    }
                }
            }

            // Folded Group Card (if multiple repeated mints / paid-contract calls folded together)
            if (foldedSiblings.size > 1) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = tint.copy(alpha = 0.08f),
                    border = BorderStroke(1.dp, tint.copy(alpha = 0.25f))
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Rounded.Layers, null, Modifier.size(16.dp), tint = tint)
                                Text(
                                    text = "同钱包同合约已折叠 ${foldedSiblings.size} 条（后续静默入库）",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (onDeleteGroup != null) {
                                    TextButton(
                                        onClick = { onDeleteGroup(foldedSiblings) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Text("删整组", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                                IconButton(onClick = { showFoldedList = !showFoldedList }, modifier = Modifier.size(28.dp)) {
                                    Icon(if (showFoldedList) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, "展开折叠")
                                }
                            }
                        }
                        AnimatedVisibility(visible = showFoldedList) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                foldedSiblings.take(25).forEach { subItem ->
                                    val sub = remember(subItem.id) { AlertSummaryDigest.parse(subItem) }
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.surface
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    text = if (sub.nftTokenId.isNotEmpty()) "NFT #${sub.nftTokenId}"
                                                    else sub.flowOneLiner ?: sub.actionKind.label,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                Text(
                                                    text = listOfNotNull(
                                                        sub.txHash.takeIf { it.isNotEmpty() }?.let { AlertTextParser.abbreviate(it, 8, 6) },
                                                        AlertTextParser.formatRelativeTime(subItem.createdAt, nowMillis)
                                                    ).joinToString(" · "),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            if (sub.txHash.isNotEmpty()) {
                                                CompactIconBox(Icons.Rounded.ContentCopy, "复制 Tx") {
                                                    if (copyToClipboard(context, "TxHash", sub.txHash)) onFeedback("已复制 TxHash")
                                                }
                                            }
                                            if (sub.txExplorerUrl.isNotEmpty()) {
                                                Spacer(Modifier.width(4.dp))
                                                CompactIconBox(Icons.Rounded.OpenInNew, "浏览器") {
                                                    if (!openUrlInBrowser(context, sub.txExplorerUrl)) onFeedback("无法打开链接")
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (item.level == AlertLevel.CRITICAL && !item.acknowledged) {
                Button(
                    onClick = {
                        onAcknowledgeCritical(item.id)
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.critical)
                ) {
                    Text("确认并停止 Critical 告警")
                }
            }

            // Collapsible Raw Message & Extracted Entities
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "原始通知正文与提取地址 (${entities.size})",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Medium
                        )
                        IconButton(onClick = { showRawDetails = !showRawDetails }, modifier = Modifier.size(28.dp)) {
                            Icon(if (showRawDetails) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, "切换原文")
                        }
                    }
                    AnimatedVisibility(visible = showRawDetails) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            SelectionContainer {
                                Text(
                                    text = linkifiedMessage,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontFamily = if (isHero) FontFamily.Monospace else FontFamily.Default
                                )
                            }
                            entities.forEach { entity ->
                                EntityActionRow(
                                    entity = entity,
                                    onCopy = {
                                        if (copyToClipboard(context, entityKindLabel(entity.kind), entity.value)) {
                                            onFeedback("已复制${entityKindLabel(entity.kind)}")
                                        }
                                    },
                                    onOpen = if (entity.kind == ExtractedEntityKind.URL) {
                                        {
                                            if (!openUrlInBrowser(context, entity.value)) {
                                                onFeedback("无法打开链接")
                                            }
                                        }
                                    } else null
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = {
                        val full = "${item.title}\n\n${item.message}"
                        if (copyToClipboard(context, "告警内容", full)) {
                            onFeedback("已复制完整内容")
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("复制全文")
                }
                OutlinedButton(
                    onClick = { showDeleteConfirm = true },
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("删除")
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("删除这条通知？") },
            text = {
                Text("将从本地历史中移除「${item.title.take(40)}」。删除后可在底部提示栏立即撤销。")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteConfirmed(item)
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("确认删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun HeroFlowLegView(
    leg: AlertFlowLeg?,
    fallback: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (leg != null) {
            if (leg.amountText.isNotEmpty()) {
                Text(
                    text = (if (leg.isEstimated) "~" else "") + leg.amountText,
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.ExtraBold,
                    color = accent,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = leg.symbol.ifEmpty { fallback },
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = if (leg.amountText.isEmpty()) accent else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        } else {
            Text(
                text = fallback,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun IdentityActionStrip(
    title: String,
    address: String,
    highlightTint: Color?,
    explorerUrl: String,
    dexScreenerUrl: String,
    abbreviateAddress: Boolean = true,
    onCopy: () -> Unit,
    onOpenUrl: (String) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(11.dp),
        color = highlightTint?.copy(alpha = 0.08f) ?: MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            highlightTint?.copy(alpha = 0.30f) ?: MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (highlightTint != null) FontWeight.Bold else FontWeight.Medium,
                    color = highlightTint ?: MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (abbreviateAddress) AlertTextParser.abbreviate(address, 8, 6) else address,
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                CompactIconBox(Icons.Rounded.ContentCopy, "复制", onClick = onCopy)
                if (explorerUrl.isNotEmpty()) {
                    CompactIconBox(Icons.Rounded.OpenInNew, "浏览器") { onOpenUrl(explorerUrl) }
                }
                if (dexScreenerUrl.isNotEmpty()) {
                    CompactIconBox(Icons.Rounded.ShowChart, "DexScreener", tint = MaterialTheme.colorScheme.primary) {
                        onOpenUrl(dexScreenerUrl)
                    }
                }
            }
        }
    }
}

@Composable
internal fun CompactIconBox(
    icon: ImageVector,
    description: String,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Box(
            modifier = Modifier.size(30.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = description,
                tint = tint,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun EntityActionRow(
    entity: ExtractedEntity,
    onCopy: () -> Unit,
    onOpen: (() -> Unit)?
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entityKindLabel(entity.kind),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = entity.displayLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = if (entity.kind == ExtractedEntityKind.URL) FontFamily.Default else FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (onOpen != null) {
                IconButton(onClick = onOpen) {
                    Icon(
                        imageVector = Icons.Rounded.OpenInNew,
                        contentDescription = "打开链接",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            IconButton(onClick = onCopy) {
                Icon(
                    imageVector = Icons.Rounded.ContentCopy,
                    contentDescription = "复制",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun CleanupDialog(
    history: List<AlertHistoryItem>,
    nowMillis: Long,
    onDismiss: () -> Unit,
    onConfirmPreset: (CleanupPreset) -> Unit
) {
    var pendingPreset by remember { mutableStateOf<CleanupPreset?>(null) }

    fun countFor(preset: CleanupPreset): Int = history.count { item ->
        !(item.level == AlertLevel.CRITICAL && !item.acknowledged) && matchesCleanupPreset(item, preset, nowMillis)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.DeleteSweep, contentDescription = null) },
        title = { Text("快捷清理历史") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "待确认的 Critical 告警始终受保护，不会被批量清理。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                CleanupPreset.entries.forEach { preset ->
                    val count = countFor(preset)
                    Surface(
                        onClick = { if (count > 0) pendingPreset = preset },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = preset.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (count > 0) MaterialTheme.colorScheme.onSurface
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = preset.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "${count} 条",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = if (count > 0) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )

    pendingPreset?.let { preset ->
        val count = countFor(preset)
        AlertDialog(
            onDismissRequest = { pendingPreset = null },
            title = { Text("确认${preset.title}？") },
            text = { Text("即将清理 $count 条本地记录。清理后可在底部提示栏立即撤销。") },
            confirmButton = {
                Button(
                    onClick = {
                        pendingPreset = null
                        onConfirmPreset(preset)
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("确认清理")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingPreset = null }) { Text("取消") }
            }
        )
    }
}
