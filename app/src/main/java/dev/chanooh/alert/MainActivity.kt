package dev.chanooh.alert

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.chanooh.alert.alarm.AlertRuntimeState
import dev.chanooh.alert.alarm.CriticalAlarmService
import dev.chanooh.alert.alarm.UrgentAlertService
import dev.chanooh.alert.alert.ActiveAlertStore
import dev.chanooh.alert.alert.AlertHistoryItem
import dev.chanooh.alert.alert.AlertHistoryStore
import dev.chanooh.alert.alert.AlertSummaryDigest
import dev.chanooh.alert.alert.AlertTextParser
import dev.chanooh.alert.alert.InboxCategoryFilter
import dev.chanooh.alert.alert.InboxFilter
import dev.chanooh.alert.alert.matchesCleanupPreset
import dev.chanooh.alert.network.AckWorker
import dev.chanooh.alert.security.SecretStore
import dev.chanooh.alert.settings.AppSettings
import dev.chanooh.alert.settings.SettingsRepository
import dev.chanooh.alert.ui.AlertDetailSheet
import dev.chanooh.alert.ui.CleanupDialog
import dev.chanooh.alert.ui.MuteControlSheet
import dev.chanooh.alert.ui.NotificationTab
import dev.chanooh.alert.ui.SettingsTab
import dev.chanooh.alert.ui.TradeTab
import dev.chanooh.alert.trade.TradeDesk
import dev.chanooh.alert.trade.TradeInput
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.material.icons.rounded.SwapHoriz
import dev.chanooh.alert.ui.theme.AlertTheme
import dev.chanooh.alert.ui.theme.LocalAlertColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val pendingOpenEventId = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AlertHistoryStore.init(applicationContext)
        ActiveAlertStore.refresh(applicationContext)
        handleOpenIntent(intent)
        setContent {
            AlertTheme {
                AlertHome(
                    pendingOpenEventId = pendingOpenEventId,
                    onConsumedOpenEvent = { pendingOpenEventId.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOpenIntent(intent)
    }

    private fun handleOpenIntent(intent: Intent?) {
        val eventId = intent?.getStringExtra(EXTRA_OPEN_EVENT_ID)?.trim().orEmpty()
        if (eventId.isNotBlank()) {
            pendingOpenEventId.value = eventId
        }
    }

    companion object {
        const val ACTION_OPEN_ALERT = "dev.chanooh.alert.action.OPEN_ALERT"
        const val EXTRA_OPEN_EVENT_ID = "open_event_id"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlertHome(
    pendingOpenEventId: MutableStateFlow<String?>,
    onConsumedOpenEvent: () -> Unit
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val repository = remember { SettingsRepository(appContext) }
    val secretStore = remember { SecretStore(appContext) }
    val persisted by repository.settings.collectAsState(initial = AppSettings())
    val history by AlertHistoryStore.history.collectAsState()
    val activeCriticalIds by ActiveAlertStore.activeIds.collectAsState()
    val ringingState by AlertRuntimeState.ringing.collectAsState()
    val openEventId by pendingOpenEventId.collectAsState()
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val colors = LocalAlertColors.current

    val tradeDesk: TradeDesk = viewModel()
    var tradeSeed by remember { mutableStateOf<TradeInput?>(null) }
    var selectedTab by rememberSaveable { mutableStateOf(0) }
    var selectedFilter by rememberSaveable { mutableStateOf(InboxFilter.ALL) }
    var selectedCategoryFilter by rememberSaveable { mutableStateOf(InboxCategoryFilter.ALL) }
    var searchVisible by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var detailItemId by remember { mutableStateOf<String?>(null) }
    var showMuteSheet by remember { mutableStateOf(false) }
    var showCleanupDialog by remember { mutableStateOf(false) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000)
            nowMillis = System.currentTimeMillis()
        }
    }

    LaunchedEffect(openEventId, history) {
        val targetId = openEventId ?: return@LaunchedEffect
        selectedTab = 0
        val target = history.firstOrNull { it.id == targetId }
        if (target != null) {
            AlertHistoryStore.markRead(appContext, target.id)
            detailItemId = target.id
            onConsumedOpenEvent()
        } else {
            onConsumedOpenEvent()
        }
    }

    val filteredHistory = remember(history, selectedFilter, selectedCategoryFilter, searchQuery) {
        AlertTextParser.filterHistory(history, selectedFilter, searchQuery, selectedCategoryFilter)
    }
    val foldedEntries = remember(filteredHistory) {
        AlertSummaryDigest.foldInboxItems(filteredHistory)
    }
    val allFoldedByKey = remember(history) {
        AlertSummaryDigest.foldInboxItems(history)
            .filter { it.foldKey != null }
            .associate { it.foldKey!! to it.groupedItems }
    }
    val unreadCount = remember(history) { history.count { !it.read } }
    val detailItem = remember(detailItemId, history) {
        detailItemId?.let { id -> history.firstOrNull { it.id == id } }
    }
    val detailSiblings = remember(detailItem, allFoldedByKey) {
        val current = detailItem ?: return@remember emptyList()
        val key = AlertSummaryDigest.parse(current).inboxFoldKey
        if (key != null) allFoldedByKey[key] ?: listOf(current) else listOf(current)
    }
    val isSilent = persisted.isEffectivelySilent(nowMillis)

    fun showFeedback(message: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
        }
    }

    fun deleteWithUndo(removed: List<AlertHistoryItem>, message: String) {
        if (removed.isEmpty()) return
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = "撤销",
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                AlertHistoryStore.restore(appContext, removed)
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (selectionMode) "已选 ${selectedIds.size} 条" else "告警",
                            fontWeight = FontWeight.Bold
                        )
                        if (!selectionMode && selectedTab == 0 && unreadCount > 0) {
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = "$unreadCount 未读",
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }
                },
                actions = {
                    if (selectedTab == 0 && !selectionMode) {
                        IconButton(onClick = {
                            searchVisible = !searchVisible
                            if (!searchVisible) searchQuery = ""
                        }) {
                            Icon(Icons.Rounded.Search, contentDescription = "搜索")
                        }
                    }

                    IconButton(onClick = { showMuteSheet = true }) {
                        Icon(
                            imageVector = if (isSilent) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                            contentDescription = "静音控制",
                            tint = if (isSilent) colors.mutedBannerFg else MaterialTheme.colorScheme.onSurface
                        )
                    }

                    if (selectedTab == 0 && !selectionMode) {
                        Box {
                            IconButton(onClick = { showOverflowMenu = true }) {
                                Icon(Icons.Rounded.MoreVert, contentDescription = "更多操作")
                            }
                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("全部标为已读") },
                                    leadingIcon = { Icon(Icons.Rounded.DoneAll, contentDescription = null) },
                                    enabled = unreadCount > 0,
                                    onClick = {
                                        showOverflowMenu = false
                                        val count = AlertHistoryStore.markAllRead(appContext)
                                        if (count > 0) showFeedback("已将 $count 条通知标为已读")
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("多选管理") },
                                    leadingIcon = { Icon(Icons.Rounded.Checklist, contentDescription = null) },
                                    enabled = filteredHistory.isNotEmpty(),
                                    onClick = {
                                        showOverflowMenu = false
                                        selectionMode = true
                                        selectedIds = emptySet()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("快捷清理历史") },
                                    leadingIcon = { Icon(Icons.Rounded.DeleteSweep, contentDescription = null) },
                                    enabled = history.isNotEmpty(),
                                    onClick = {
                                        showOverflowMenu = false
                                        showCleanupDialog = true
                                    }
                                )
                            }
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            PrimaryTabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.surface
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Notifications,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("通知", fontWeight = FontWeight.SemiBold)
                        }
                    }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = {
                        selectedTab = 1
                        selectionMode = false
                        selectedIds = emptySet()
                    },
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("设置", fontWeight = FontWeight.SemiBold)
                        }
                    }
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2; selectionMode = false; selectedIds = emptySet() },
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("交易", fontWeight = FontWeight.SemiBold)
                        }
                    }
                )
            }

            if (selectedTab == 0) {
                NotificationTab(
                    history = history,
                    filteredHistory = filteredHistory,
                    foldedEntries = foldedEntries,
                    selectedFilter = selectedFilter,
                    onSelectFilter = { selectedFilter = it },
                    selectedCategoryFilter = selectedCategoryFilter,
                    onSelectCategoryFilter = { selectedCategoryFilter = it },
                    searchVisible = searchVisible,
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it },
                    onCloseSearch = {
                        searchQuery = ""
                        searchVisible = false
                    },
                    selectionMode = selectionMode,
                    selectedIds = selectedIds,
                    onEnterSelection = { ids ->
                        selectionMode = true
                        selectedIds = ids
                    },
                    onToggleSelect = { ids ->
                        selectedIds = if (selectedIds.containsAll(ids)) selectedIds - ids else selectedIds + ids
                        if (selectedIds.isEmpty() && selectionMode) {
                            selectionMode = false
                        }
                    },
                    onSelectAllVisible = {
                        val visibleIds = filteredHistory.map { it.id }.toSet()
                        selectedIds = if (selectedIds.containsAll(visibleIds) && visibleIds.isNotEmpty()) {
                            emptySet()
                        } else {
                            visibleIds
                        }
                    },
                    onCancelSelection = {
                        selectionMode = false
                        selectedIds = emptySet()
                    },
                    onDeleteSelected = {
                        if (selectedIds.isNotEmpty()) showBatchDeleteConfirm = true
                    },
                    ringingState = ringingState,
                    activeCriticalIds = activeCriticalIds,
                    settings = persisted,
                    nowMillis = nowMillis,
                    onAcknowledgeAllCritical = {
                        val eventIds = ActiveAlertStore(appContext).drain()
                        eventIds.forEach { eventId -> AckWorker.acknowledge(appContext, eventId) }
                        AlertHistoryStore.markAcknowledged(appContext, eventIds, alsoMarkRead = true)
                        CriticalAlarmService.stop(appContext)
                        showFeedback("已确认并停止 Critical 告警")
                    },
                    onStopRinging = {
                        CriticalAlarmService.stop(appContext)
                        UrgentAlertService.stop(appContext)
                        showFeedback("已停止当前响铃")
                    },
                    onResumeSound = {
                        scope.launch {
                            repository.updateMute(silentModeEnabled = false, muteUntilMillis = 0L)
                            nowMillis = System.currentTimeMillis()
                            showFeedback("已恢复正常响铃")
                        }
                    },
                    onOpenDetail = { entry ->
                        AlertHistoryStore.markReadMany(appContext, entry.groupedItems.map { it.id })
                        detailItemId = entry.primary.id
                    },
                    onQuickTrade = { item ->
                        TradeInput.alert(item)?.let { request ->
                            AlertHistoryStore.markRead(appContext, item.id)
                            tradeSeed = request
                            selectedTab = 2
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
            } else if (selectedTab == 2) {
                TradeTab(tradeDesk, tradeSeed, modifier = Modifier.weight(1f))
            } else {
                SettingsTab(
                    persisted = persisted,
                    repository = repository,
                    secretStore = secretStore,
                    nowMillis = nowMillis,
                    onFeedback = ::showFeedback,
                    onOpenMuteSheet = { showMuteSheet = true },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }

    detailItem?.let { item ->
        val detailDigest = remember(item.id, item.message, item.title) { AlertSummaryDigest.parse(item) }
        AlertDetailSheet(
            item = item,
            tradeDesk = tradeDesk,
            foldedSiblings = detailSiblings,
            nowMillis = nowMillis,
            onDismiss = { detailItemId = null },
            onOpenTrade = if (detailDigest.isBtc) null else TradeInput.alert(item)?.let { request ->
                { tradeSeed = request; detailItemId = null; selectedTab = 2 }
            },
            onAcknowledgeCritical = { eventId ->
                val store = ActiveAlertStore(appContext)
                store.remove(eventId)
                AckWorker.acknowledge(appContext, eventId)
                AlertHistoryStore.markAcknowledged(appContext, listOf(eventId), alsoMarkRead = true)
                if (store.list().isEmpty()) {
                    CriticalAlarmService.stop(appContext)
                }
                showFeedback("已确认 Critical 告警")
            },
            onDeleteConfirmed = { removedItem ->
                val removed = AlertHistoryStore.delete(appContext, removedItem.id)
                if (removed != null) {
                    deleteWithUndo(listOf(removed), "已删除通知")
                }
            },
            onDeleteGroup = { groupItems ->
                val removed = AlertHistoryStore.deleteMany(appContext, groupItems.map { it.id }.toSet())
                if (removed.isNotEmpty()) {
                    detailItemId = null
                    deleteWithUndo(removed, "已删除整组 ${removed.size} 条通知")
                }
            },
            onFeedback = ::showFeedback
        )
    }

    if (showMuteSheet) {
        MuteControlSheet(
            settings = persisted,
            nowMillis = nowMillis,
            onDismiss = { showMuteSheet = false },
            onSelectNormal = {
                scope.launch {
                    repository.updateMute(silentModeEnabled = false, muteUntilMillis = 0L)
                    nowMillis = System.currentTimeMillis()
                    showFeedback("已恢复正常响铃")
                }
            },
            onSelectTemporaryMinutes = { minutes ->
                scope.launch {
                    val now = System.currentTimeMillis()
                    val until = now + minutes * 60_000L
                    repository.updateMute(silentModeEnabled = false, muteUntilMillis = until)
                    nowMillis = now
                    showFeedback("已临时静音 ${AlertTextParser.formatRemainingMute(minutes * 60_000L)}")
                }
            },
            onSelectPermanentSilent = {
                scope.launch {
                    repository.updateMute(silentModeEnabled = true, muteUntilMillis = 0L)
                    nowMillis = System.currentTimeMillis()
                    showFeedback("已开启持续静音")
                }
            }
        )
    }

    if (showCleanupDialog) {
        CleanupDialog(
            history = history,
            nowMillis = nowMillis,
            onDismiss = { showCleanupDialog = false },
            onConfirmPreset = { preset ->
                val removed = AlertHistoryStore.clearMatching(appContext) { item ->
                    matchesCleanupPreset(item, preset, nowMillis)
                }
                if (removed.isNotEmpty()) {
                    deleteWithUndo(removed, "已清理 ${removed.size} 条历史记录")
                }
            }
        )
    }

    if (showBatchDeleteConfirm) {
        val idsToDelete = selectedIds
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            title = { Text("删除已选中的 ${idsToDelete.size} 条通知？") },
            text = { Text("删除后可在底部提示栏立即撤销恢复。") },
            confirmButton = {
                Button(
                    onClick = {
                        showBatchDeleteConfirm = false
                        val removed = AlertHistoryStore.deleteMany(appContext, idsToDelete)
                        selectionMode = false
                        selectedIds = emptySet()
                        deleteWithUndo(removed, "已删除 ${removed.size} 条通知")
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("确认删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteConfirm = false }) {
                    Text("取消")
                }
            }
        )
    }
}
