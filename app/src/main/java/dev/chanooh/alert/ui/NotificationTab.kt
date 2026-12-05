package dev.chanooh.alert.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chanooh.alert.alarm.RingingState
import dev.chanooh.alert.alert.AlertHistoryItem
import dev.chanooh.alert.alert.AlertLevel
import dev.chanooh.alert.alert.AlertTextParser
import dev.chanooh.alert.alert.CleanupPreset
import dev.chanooh.alert.alert.ExtractedEntity
import dev.chanooh.alert.alert.ExtractedEntityKind
import dev.chanooh.alert.alert.InboxFilter
import dev.chanooh.alert.alert.matchesCleanupPreset
import dev.chanooh.alert.settings.AppSettings
import dev.chanooh.alert.ui.theme.LocalAlertColors

@Composable
fun NotificationTab(
    history: List<AlertHistoryItem>,
    filteredHistory: List<AlertHistoryItem>,
    selectedFilter: InboxFilter,
    onSelectFilter: (InboxFilter) -> Unit,
    searchVisible: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onCloseSearch: () -> Unit,
    selectionMode: Boolean,
    selectedIds: Set<String>,
    onEnterSelection: (String) -> Unit,
    onToggleSelect: (String) -> Unit,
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
    onOpenDetail: (AlertHistoryItem) -> Unit,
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

        if (filteredHistory.isEmpty()) {
            EmptyInboxState(
                hasAnyHistory = history.isNotEmpty(),
                hasFilterOrSearch = selectedFilter != InboxFilter.ALL || searchQuery.isNotBlank(),
                onResetFilter = {
                    onSelectFilter(InboxFilter.ALL)
                    onSearchQueryChange("")
                },
                modifier = Modifier.weight(1f)
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(
                    items = filteredHistory,
                    key = { it.id }
                ) { item ->
                    AlertHistoryCard(
                        item = item,
                        nowMillis = nowMillis,
                        selectionMode = selectionMode,
                        selected = item.id in selectedIds,
                        onClick = {
                            if (selectionMode) onToggleSelect(item.id)
                            else onOpenDetail(item)
                        },
                        onLongClick = {
                            if (!selectionMode) onEnterSelection(item.id)
                            else onToggleSelect(item.id)
                        }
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AlertHistoryCard(
    item: AlertHistoryItem,
    nowMillis: Long,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val visual = levelVisual(item.level)
    val entities = remember(item.id, item.message) { AlertTextParser.extractEntities(item.message) }
    val relativeTime = remember(item.createdAt, nowMillis / 30_000L) {
        AlertTextParser.formatRelativeTime(item.createdAt, nowMillis)
    }
    val cardColor = when {
        selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        !item.read -> MaterialTheme.colorScheme.surface
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = when {
        selected -> MaterialTheme.colorScheme.primary
        item.level == AlertLevel.CRITICAL && !item.acknowledged -> visual.accent.copy(alpha = 0.65f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = cardColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
        tonalElevation = if (!item.read) 1.dp else 0.dp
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
                    .background(visual.accent)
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
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        LevelBadge(level = item.level)
                        if (!item.read) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(visual.accent)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlertDetailSheet(
    item: AlertHistoryItem,
    onDismiss: () -> Unit,
    onOpenTrade: (() -> Unit)? = null,
    onAcknowledgeCritical: (String) -> Unit,
    onDeleteConfirmed: (AlertHistoryItem) -> Unit,
    onFeedback: (String) -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val visual = levelVisual(item.level)
    val colors = LocalAlertColors.current
    val entities = remember(item.id, item.message) { AlertTextParser.extractEntities(item.message) }
    var showDeleteConfirm by remember(item.id) { mutableStateOf(false) }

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
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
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
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = colors.success
                        )
                        Text(
                            text = "已确认",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.success,
                            fontWeight = FontWeight.SemiBold
                        )
                    } else {
                        Text(
                            text = "等待确认",
                            style = MaterialTheme.typography.labelMedium,
                            color = visual.accent,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = AlertTextParser.formatFullTime(item.createdAt),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Text(
                            text = linkifiedMessage,
                            modifier = Modifier.padding(14.dp),
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }
            }

            if (onOpenTrade != null) {
                OutlinedButton(onClick = onOpenTrade) { Text("查看交易") }
            }

            if (entities.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "识别到的链接与链上信息",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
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

            HorizontalDivider()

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
