package dev.chanooh.alert.ui

import android.app.Activity
import android.app.KeyguardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chanooh.alert.trade.*
import dev.chanooh.alert.ui.theme.LocalAlertColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TradeTab(desk: TradeDesk, seed: TradeInput?, modifier: Modifier = Modifier) {
    val state by desk.state.collectAsState()
    val context = LocalContext.current
    val colors = LocalAlertColors.current
    val buyColor = Color(0xFF16A34A)
    val sellColor = Color(0xFFDC2626)

    var section by remember { mutableStateOf("交易") }
    var chainId by remember { mutableStateOf<Long?>(null) }
    var unresolvedChain by remember { mutableStateOf(false) }
    var missingChainId by remember { mutableStateOf<Long?>(null) }
    val chain = state.chains.firstOrNull { it.id == chainId } ?: state.chains.first()
    var tx by remember { mutableStateOf("") }
    var sourceWallet by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var payment by remember { mutableStateOf("") }
    var analysis by remember { mutableStateOf<TradeAnalysis?>(null) }
    var editInputsExpanded by remember { mutableStateOf(true) }
    var inner by remember { mutableStateOf(false) }
    var buy by remember { mutableStateOf(true) }
    var amount by remember { mutableStateOf("") }
    var slip by remember { mutableStateOf("100") }
    var gas by remember { mutableStateOf(13000) }
    val unlimited = state.unlimited
    val source = state.route
    var priceQuote by remember { mutableStateOf<UsableQuote?>(null) }
    var orderResult by remember { mutableStateOf<TradeOrder?>(null) }
    var mintBurstResults by remember { mutableStateOf<List<TradeOrder>>(emptyList()) }
    var cancel by remember { mutableStateOf<TradeOrder?>(null) }
    var holdings by remember { mutableStateOf<HoldingsResult?>(null) }
    var filterSmall by remember { mutableStateOf(true) }
    var showUnpriced by remember { mutableStateOf(false) }
    var config by remember { mutableStateOf(false) }
    var relay by remember { mutableStateOf(false) }
    var api by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }
    val unlock = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) desk.unlock()
    }

    fun inputsChanged() { analysis = null; priceQuote = null; orderResult = null; mintBurstResults = emptyList() }
    fun inspect(profile: TradeChainProfile, input: TradeInput) {
        desk.analyze(profile, input) { finding ->
            analysis = finding
            inner = finding.inner != null
            token = finding.token ?: input.token
            priceQuote = null
            editInputsExpanded = false
        }
    }
    LaunchedEffect(Unit) { desk.checkVault() }
    LaunchedEffect(seed) {
        val fromAlert = seed ?: return@LaunchedEffect
        section = "交易"
        tx = fromAlert.tx
        token = fromAlert.token
        sourceWallet = fromAlert.owner
        editInputsExpanded = true
        inputsChanged()
        missingChainId = fromAlert.chain?.takeIf { id -> state.chains.none { it.id == id } }
        unresolvedChain = fromAlert.chain == null || missingChainId != null
        if (fromAlert.chain != null) state.chains.find { it.id == fromAlert.chain }?.let {
            chainId = it.id
            if (it.rpcs.isNotEmpty()) inspect(it, fromAlert)
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 10.dp)
    ) {
        // Compact Mobile Top Control Card: Section + Chain + Wallet + Settings
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("交易", "持仓", "订单").forEach { s ->
                                FilterChip(
                                    selected = section == s,
                                    onClick = { section = s },
                                    label = {
                                        Text(
                                            text = if (s == "订单" && state.orders.any { !it.terminal }) "订单·${state.orders.count { !it.terminal }}" else s,
                                            fontWeight = if (section == s) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    shape = RoundedCornerShape(10.dp)
                                )
                            }
                        }
                        TradeMenu(
                            label = if (unresolvedChain) "选择链" else chain.name,
                            options = state.chains.map { it.name to it.id },
                            enabled = !state.busy && section != "订单"
                        ) {
                            chainId = it; unresolvedChain = false; missingChainId = null; inputsChanged(); holdings = null; amount = ""
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val wallet = state.wallet
                        when {
                            wallet != null -> Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(colors.success)
                                )
                                Surface(
                                    onClick = { copyToClipboard(context, "主钱包", wallet) },
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                                ) {
                                    Text(
                                        text = short(wallet),
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                CompactIconBox(Icons.Rounded.Lock, "锁定钱包") {
                                    if (!state.busy) { desk.lock(); priceQuote = null; holdings = null }
                                }
                            }
                            state.configured -> OutlinedButton(
                                onClick = {
                                    val keyguard = context.getSystemService(KeyguardManager::class.java)
                                    @Suppress("DEPRECATION")
                                    val auth = keyguard.createConfirmDeviceCredentialIntent("解锁交易钱包", null)
                                    if (auth == null) authError = "请先设置手机锁屏密码" else {
                                        authError = null
                                        unlock.launch(auth)
                                    }
                                },
                                enabled = !state.busy,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Rounded.LockOpen, null, Modifier.size(15.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("解锁钱包", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            }
                            else -> Text(
                                text = "未导入钱包（前往设置）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            TextButton(onClick = { config = true }, enabled = !state.busy, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("链") }
                            TextButton(onClick = { relay = true }, enabled = !state.busy, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("中转") }
                            TextButton(onClick = { api = true }, enabled = !state.busy, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("API") }
                        }
                    }

                    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (unresolvedChain) {
                        Text(
                            text = missingChainId?.let { "通知中的链 $it 尚未配置，请选择对应链或添加配置" }
                                ?: "通知未提供链信息，请选择对应链",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    (state.notice ?: authError)?.let {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.errorContainer
                        ) {
                            Text(
                                text = it,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }

        when (section) {
            "交易" -> {
                // Collapsible Source Input Card (auto-collapses after analysis to keep Buy/Sell above fold)
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (analysis == null) "解析交易或代币" else "输入目标（点击编辑）",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (analysis != null) {
                                        CompactIconBox(Icons.Rounded.Edit, "编辑输入") {
                                            editInputsExpanded = !editInputsExpanded
                                        }
                                        CompactIconBox(Icons.Rounded.Refresh, "重新解析") {
                                            if (!state.busy && !unresolvedChain && (tx.isNotBlank() || token.isNotBlank())) {
                                                inspect(chain, TradeInput(chain.id, tx, token, sourceWallet))
                                            }
                                        }
                                    }
                                }
                            }
                            AnimatedVisibility(visible = editInputsExpanded || analysis == null) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TradeField(token, { token = it.trim(); inputsChanged() }, "代币 CA", !state.busy)
                                    TradeField(tx, { tx = it.trim(); sourceWallet = ""; inputsChanged() }, "原交易哈希（可选）", !state.busy)
                                    Button(
                                        onClick = { inspect(chain, TradeInput(chain.id, tx, token, sourceWallet)) },
                                        enabled = !state.busy && !unresolvedChain && (tx.isNotBlank() || token.isNotBlank()),
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text("解析链上数据", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }

                val found = analysis
                if (found != null) {
                    // Mobile Hero Analysis Card
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(9.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        val titleText = buildString {
                                            if (found.tokenSymbol.isNotEmpty()) append(found.tokenSymbol)
                                            else if (found.token != null) append(short(found.token))
                                            else append("交易摘要")
                                            if (found.tokenName.isNotEmpty() && !found.tokenName.equals(found.tokenSymbol, true)) {
                                                append(" · ${found.tokenName}")
                                            }
                                        }
                                        Text(
                                            text = titleText,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        found.token?.let { ca ->
                                            Text(
                                                text = short(ca),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = FontFamily.Monospace,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        found.token?.let { ca ->
                                            CompactIconBox(Icons.Rounded.ContentCopy, "复制 CA") {
                                                copyToClipboard(context, "代币 CA", ca)
                                            }
                                            val tokenUrl = EvmChainAssets.explorerTokenUrl(found.profile.id, ca)
                                            if (tokenUrl.isNotEmpty()) {
                                                CompactIconBox(Icons.Rounded.OpenInNew, "浏览器") {
                                                    openUrlInBrowser(context, tokenUrl)
                                                }
                                            }
                                            val dexUrl = EvmChainAssets.dexScreenerUrl(found.profile.id, ca)
                                            if (dexUrl.isNotEmpty()) {
                                                CompactIconBox(Icons.Rounded.ShowChart, "DexScreener", tint = MaterialTheme.colorScheme.primary) {
                                                    openUrlInBrowser(context, dexUrl)
                                                }
                                            }
                                        }
                                    }
                                }

                                // Prominent Out -> In Hero Flow Banner
                                if (found.outSummary != null || found.inSummary != null) {
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = found.outSummary ?: "流出",
                                                modifier = Modifier.weight(1f),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = found.inSummary ?: "流入",
                                                modifier = Modifier.weight(1f),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                color = buyColor,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                } else if (found.digest != null && !found.digest.success) {
                                    Text("原交易执行失败", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                                }

                                // Wallet Balance & My Balance
                                if (found.walletTokenBalance != null || found.myTokenBalance != null) {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        found.walletTokenBalance?.let {
                                            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                                Text(
                                                    text = "对方持仓 $it",
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontFamily = FontFamily.Monospace
                                                )
                                            }
                                        }
                                        found.myTokenBalance?.let {
                                            Surface(shape = RoundedCornerShape(8.dp), color = colors.successContainer) {
                                                Text(
                                                    text = "我的持仓 $it",
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.Bold,
                                                    color = colors.success
                                                )
                                            }
                                        }
                                    }
                                }

                                if (found.methodSignature.isNotBlank() || found.digest?.selector?.isNotBlank() == true) {
                                    val fnTitle = found.methodSignature.ifBlank { found.digest?.selector.orEmpty() }
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                        ) {
                                            Text(
                                                text = "ƒ $fnTitle",
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (found.methodArgsSummary.isNotBlank()) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                                            ) {
                                                Text(
                                                    text = found.methodArgsSummary,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }

                                found.note?.let { note ->
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Icon(Icons.Rounded.Info, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }

                                if (found.signatures.isNotEmpty()) {
                                    found.signatures.take(2).forEach { sig ->
                                        Text(
                                            text = "ABI 候选 · $sig",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Simple Mint Burst Card (0-arg / static calldata / wallet-rewritten)
                    val mintPlan = found.mintPlan
                    if (mintPlan != null) item {
                        val mintTint = Color(0xFF0D9488)
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.2.dp, mintTint.copy(alpha = 0.4f))
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "⚡ 一键跟打 Mint",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = mintTint
                                    )
                                    val isFree = mintPlan.valueWei == java.math.BigInteger.ZERO
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = (if (isFree) buyColor else Color(0xFFEA580C)).copy(alpha = 0.14f)
                                    ) {
                                        Text(
                                            text = if (isFree) "Free Mint · 0 ${mintPlan.nativeSymbol}" else "单笔 ${mintPlan.valueFormatted} ${mintPlan.nativeSymbol}",
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isFree) buyColor else Color(0xFFEA580C)
                                        )
                                    }
                                }

                                if (!mintPlan.replayable) {
                                    Text(
                                        text = mintPlan.reason.ifBlank { "当前交易不支持直接构造跟打" },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFFD97706)
                                    )
                                } else {
                                    val simText = when {
                                        mintPlan.simOk -> "✓ eth_call 模拟通过"
                                        state.wallet == null -> "请先解锁钱包后发起 Mint"
                                        else -> "⚠ 模拟回滚：${mintPlan.simError.ifBlank { "未知原因" }}（可按需强打）"
                                    }
                                    Text(
                                        text = simText,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (mintPlan.simOk) buyColor else Color(0xFFD97706)
                                    )
                                    if (mintPlan.replacedWalletCount > 0) {
                                        Text(
                                            text = "已自动将原钱包接收地址替换为你的主钱包",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        listOf(1, 3, 5, 10).forEach { count ->
                                            Button(
                                                onClick = {
                                                    desk.mintBurst(found, count, gas) { sent ->
                                                        mintBurstResults = sent + mintBurstResults
                                                    }
                                                },
                                                enabled = !state.busy && state.wallet != null,
                                                modifier = Modifier.weight(1f),
                                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                                                shape = RoundedCornerShape(10.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = if (count == 1) mintTint else if (mintPlan.simOk) Color(0xFF0F766E) else Color(0xFFD97706)
                                                )
                                            ) {
                                                Text(
                                                    text = if (count == 1) "Mint×1" else "×$count",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                }

                                if (mintBurstResults.isNotEmpty()) {
                                    HorizontalDivider()
                                    mintBurstResults.take(10).forEach { row ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "nonce ${row.nonce} · ${short(row.hash)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = FontFamily.Monospace
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = if (row.status == OrderStatus.PENDING) "已广播" else row.status.name,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (row.status == OrderStatus.PENDING) buyColor else Color(0xFFD97706)
                                                )
                                                val txUrl = EvmChainAssets.explorerTxUrl(row.chainId, row.hash)
                                                if (txUrl.isNotEmpty()) {
                                                    CompactIconBox(Icons.Rounded.OpenInNew, "浏览器") {
                                                        openUrlInBrowser(context, txUrl)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // One-Hand Quick Trade Card
                    if (found.token != null) item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.2.dp, (if (buy) buyColor else sellColor).copy(alpha = 0.35f))
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                // Inner/Outer + Buy/Sell segmented rows
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(
                                        selected = inner,
                                        enabled = found.inner != null && !state.busy,
                                        onClick = { inner = true; priceQuote = null; amount = "" },
                                        label = { Text(found.inner?.label ?: "内盘不可用", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(10.dp)
                                    )
                                    FilterChip(
                                        selected = !inner,
                                        enabled = !state.busy,
                                        onClick = { inner = false; priceQuote = null; amount = "" },
                                        label = { Text("外盘兑换") },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(10.dp)
                                    )
                                }

                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(
                                        selected = buy,
                                        enabled = !state.busy,
                                        onClick = { buy = true; amount = ""; priceQuote = null },
                                        label = { Text("买入", fontWeight = FontWeight.Bold) },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(10.dp),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = buyColor.copy(alpha = 0.18f),
                                            selectedLabelColor = buyColor
                                        )
                                    )
                                    FilterChip(
                                        selected = !buy,
                                        enabled = !state.busy && (!inner || found.inner?.inner?.protocol !in setOf("openfour", "fistgen-zap", "catalog", "catalog-tuple", "static-words")),
                                        onClick = { buy = false; amount = ""; priceQuote = null },
                                        label = { Text("卖出", fontWeight = FontWeight.Bold) },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(10.dp),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = sellColor.copy(alpha = 0.18f),
                                            selectedLabelColor = sellColor
                                        )
                                    )
                                }

                                if (!inner) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                        TradeMenu("路由 · ${source.display}", RouteSource.entries.map { it.display to it }, !state.busy) {
                                            desk.tradeOptions(unlimited, state.preApprove, it); priceQuote = null
                                        }
                                        Text(
                                            text = if (payment.isBlank()) "计价：${chain.symbol}" else "计价：${short(payment)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    TradeField(payment, { payment = it.trim(); priceQuote = null; amount = "" }, "计价代币 CA（空为 ${chain.symbol}）", !state.busy)
                                }

                                val payAsset = if (inner) found.inner?.payment else payment.lowercase().ifBlank { NATIVE }
                                val options = if (!buy) listOf("25%", "50%", "75%", "100%") else if (payAsset == NATIVE) chain.quickAmounts
                                else chain.assetAmounts[payAsset].orEmpty()
                                options.chunked(4).forEach { row ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        row.forEach { choice ->
                                            FilterChip(
                                                selected = amount == choice,
                                                enabled = !state.busy,
                                                onClick = { amount = choice; priceQuote = null },
                                                label = { Text(choice, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold) },
                                                modifier = Modifier.weight(1f),
                                                shape = RoundedCornerShape(10.dp)
                                            )
                                        }
                                    }
                                }
                                TradeField(
                                    value = amount,
                                    change = { amount = it; priceQuote = null },
                                    label = if (buy) "买入金额 (${if (payAsset == NATIVE) chain.symbol else EvmChainAssets.knownTokenSymbol(chain.id, payAsset) ?: "代币"})" else "卖出数量或百分比",
                                    enabled = !state.busy,
                                    type = KeyboardType.Decimal
                                )

                                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    TradeMenu("滑点 $slip%", listOf("100%" to "100", "20%" to "20", "10%" to "10", "5%" to "5", "1%" to "1"), !state.busy) {
                                        slip = it; priceQuote = null
                                    }
                                    TradeMenu(if (gas == 13000) "快速 1.3×" else "标准", listOf("快速 1.3×" to 13000, "标准" to 10000), !state.busy) { gas = it }
                                    TradeMenu(if (unlimited) "无限授权" else "精确授权", listOf("精确授权" to false, "无限授权" to true), !state.busy) {
                                        desk.tradeOptions(it, state.preApprove, source)
                                    }
                                    if (buy) {
                                        FilterChip(
                                            selected = state.preApprove,
                                            enabled = !state.busy,
                                            onClick = { desk.tradeOptions(unlimited, !state.preApprove, source) },
                                            label = { Text("买后预授权") },
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                    }
                                }

                                priceQuote?.let { q ->
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                    ) {
                                        Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(q.swap.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                            Text("${q.assetLabel} → ${q.receiptLabel}", style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                                            Text("最低到手 ${q.minimumLabel}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            if (q.options.size > 1) {
                                                q.options.forEach { (provider, output) ->
                                                    Text("$provider · $output", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                            }
                                            if (q.approval) Text("首次交易将先广播代币授权", style = MaterialTheme.typography.labelSmall, color = colors.warning, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }

                                val ready = !state.busy && amount.isNotBlank() && state.wallet != null
                                val slippage = slip.toInt() * 100
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = { desk.preview(found, inner, buy, amount, payment, slippage, source) { priceQuote = it } },
                                        enabled = ready,
                                        modifier = Modifier
                                            .weight(0.9f)
                                            .height(48.dp),
                                        shape = RoundedCornerShape(13.dp)
                                    ) { Text("查报价", fontWeight = FontWeight.SemiBold) }
                                    Button(
                                        onClick = { desk.place(found, inner, buy, amount, payment, slippage, gas, unlimited, source, state.preApprove) { orderResult = it } },
                                        enabled = ready,
                                        modifier = Modifier
                                            .weight(1.3f)
                                            .height(48.dp),
                                        shape = RoundedCornerShape(13.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = if (buy) buyColor else sellColor)
                                    ) {
                                        Icon(Icons.Rounded.Bolt, null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(if (buy) "模拟并买入" else "模拟并卖出", fontWeight = FontWeight.Bold)
                                    }
                                }

                                orderResult?.let { out ->
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(12.dp),
                                        color = colors.successContainer
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = "${out.status.display()} · ${short(out.hash)}",
                                                style = MaterialTheme.typography.labelLarge,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                color = colors.success
                                            )
                                            TextButton(onClick = { section = "订单" }) { Text("查看订单") }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            "持仓" -> {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    FilterChip(selected = filterSmall, onClick = { filterSmall = !filterSmall }, label = { Text("≥ $0.10") })
                                    FilterChip(selected = showUnpriced, onClick = { showUnpriced = !showUnpriced }, label = { Text("未估值") })
                                }
                                OutlinedButton(
                                    onClick = { desk.holdings(chain) { holdings = it } },
                                    enabled = state.wallet != null && !state.busy,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("刷新")
                                }
                            }
                            holdings?.let {
                                Text(it.native, style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                                Text(it.source + if (it.partial) " · 部分覆盖" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedTextField(
                                    value = token,
                                    onValueChange = { token = it.trim(); inputsChanged() },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                    enabled = !state.busy,
                                    label = { Text("自选代币 CA") }
                                )
                                TextButton(onClick = { desk.track(chain.id, token) }, enabled = !state.busy && token.isNotBlank()) { Text("加入") }
                            }
                        }
                    }
                }
                val rows = holdings?.tokens.orEmpty().filter {
                    it.usd?.let { usd -> !filterSmall || usd >= java.math.BigDecimal("0.10") } ?: showUnpriced
                }
                items(rows, key = { it.address }) { row ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(row.balance, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                                Text(
                                    text = listOfNotNull(short(row.address), row.usd?.let { "$" + it.setScale(2, java.math.RoundingMode.HALF_UP) }).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Button(
                                    onClick = {
                                        section = "交易"; token = row.address; tx = ""; sourceWallet = ""; buy = false; amount = ""; inputsChanged()
                                        inspect(chain, TradeInput(chain.id, "", row.address, ""))
                                    },
                                    enabled = !state.busy,
                                    colors = ButtonDefaults.buttonColors(containerColor = sellColor),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    shape = RoundedCornerShape(10.dp)
                                ) { Text("卖出") }
                                TextButton(onClick = { desk.untrack(chain.id, row.address) }, enabled = !state.busy) { Text("移除") }
                            }
                        }
                    }
                }
            }

            else -> {
                if (state.orders.isEmpty()) item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        Text(
                            text = "暂无本机订单",
                            modifier = Modifier.padding(20.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                items(state.orders, key = { "${it.chainId}:${it.hash}" }) { row ->
                    val statusColor = when (row.status) {
                        OrderStatus.CONFIRMED -> colors.success
                        OrderStatus.REVERTED -> MaterialTheme.colorScheme.error
                        OrderStatus.PENDING -> colors.info
                        else -> colors.warning
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("${row.action.orderAction()} · ${state.chains.find { it.id == row.chainId }?.name ?: row.chainId}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Surface(shape = RoundedCornerShape(7.dp), color = statusColor.copy(alpha = 0.14f)) {
                                    Text(row.status.display(), modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = statusColor)
                                }
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(short(row.hash), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    CompactIconBox(Icons.Rounded.ContentCopy, "复制哈希") {
                                        copyToClipboard(context, "TxHash", row.hash)
                                    }
                                    val txUrl = EvmChainAssets.explorerTxUrl(row.chainId, row.hash)
                                    if (txUrl.isNotEmpty()) {
                                        CompactIconBox(Icons.Rounded.OpenInNew, "浏览器") {
                                            openUrlInBrowser(context, txUrl)
                                        }
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (!row.terminal) TextButton(onClick = { desk.updateOrder(row, "refresh") }, enabled = !state.busy) { Text("查询") }
                                if (row.uncertain) TextButton(
                                    onClick = { desk.updateOrder(row, "retry") },
                                    enabled = !state.busy && state.wallet.equals(row.wallet, true)
                                ) { Text("重发原单") }
                                if (row.status == OrderStatus.PENDING && state.wallet.equals(row.wallet, true)) {
                                    TextButton(onClick = { desk.updateOrder(row, "speedup", gas) }, enabled = !state.busy) { Text("加速") }
                                    TextButton(onClick = { cancel = row }, enabled = !state.busy) { Text("取消交易", color = MaterialTheme.colorScheme.error) }
                                }
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(10.dp)) }
    }
    if (config) ChainDialog(desk, chain, state.busy) { config = false }
    if (relay) RelayDialog(desk, state.busy) { relay = false }
    if (api) ApiDialog(desk, state.busy) { api = false }
    cancel?.let { row ->
        AlertDialog(onDismissRequest = { cancel = null }, title = { Text("取消待处理交易？") },
            text = { Text(short(row.hash)) },
            confirmButton = { Button(onClick = { cancel = null; desk.updateOrder(row, "cancel", gas) }) { Text("确认取消") } },
            dismissButton = { TextButton(onClick = { cancel = null }) { Text("返回") } })
    }
}

@Composable private fun ApiDialog(desk: TradeDesk, busy: Boolean, close: () -> Unit) {
    var okx by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var kyber by remember { mutableStateOf("") }
    var ankr by remember { mutableStateOf("") }
    var clearOkx by remember { mutableStateOf(false) }
    var clearKyber by remember { mutableStateOf(false) }
    var clearAnkr by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = close, title = { Text("行情 API") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SecretTradeField(okx, { okx = it }, "OKX API Key", !busy)
                SecretTradeField(secret, { secret = it }, "OKX Secret", !busy)
                SecretTradeField(pass, { pass = it }, "OKX Passphrase", !busy)
                SecretTradeField(kyber, { kyber = it }, "KyberSwap API Key（可选）", !busy)
                SecretTradeField(ankr, { ankr = it }, "Ankr Multichain API Key（可选）", !busy)
                Text("留空保持现有凭据；更新 OKX 时请填写全部三项。", style = MaterialTheme.typography.bodySmall)
                FilterChip(selected = clearOkx, onClick = { clearOkx = !clearOkx }, label = { Text("清除 OKX 凭据") })
                FilterChip(selected = clearKyber, onClick = { clearKyber = !clearKyber }, label = { Text("清除 KyberSwap 凭据") })
                FilterChip(selected = clearAnkr, onClick = { clearAnkr = !clearAnkr }, label = { Text("清除 Ankr 凭据") })
            }
        },
        confirmButton = { Button(onClick = { desk.setAggregators(okx, secret, pass, kyber, ankr, clearOkx, clearKyber, clearAnkr); close() }, enabled = !busy) { Text("保存") } },
        dismissButton = { TextButton(onClick = close) { Text("返回") } })
}

@Composable private fun SecretTradeField(value: String, change: (String) -> Unit, label: String, enabled: Boolean) {
    OutlinedTextField(value, change, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = enabled,
        label = { Text(label) }, visualTransformation = PasswordVisualTransformation())
}

@Composable private fun ChainDialog(desk: TradeDesk, chain: TradeChainProfile, busy: Boolean, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var id by remember { mutableStateOf(chain.id.toString()) }
    var name by remember { mutableStateOf(chain.name) }
    var symbol by remember { mutableStateOf(chain.symbol) }
    var decimals by remember { mutableStateOf(chain.decimals.toString()) }
    var rpcs by remember { mutableStateOf(chain.rpcs.joinToString("\n")) }
    var quick by remember { mutableStateOf(chain.quickAmounts.joinToString(", ")) }
    var target by remember { mutableStateOf(chain.relayTarget) }
    var issue by remember { mutableStateOf("") }
    val dialogState by desk.state.collectAsState()
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val json = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val length = input.read(buffer)
                            if (length == -1) break
                            check(out.size() + length <= 2 * 1024 * 1024)
                            out.write(buffer, 0, length)
                        }
                        out.toString("UTF-8")
                    }
                }.getOrNull()
            }
            if (json == null) issue = "无法读取配置文件" else { desk.mergeProfiles(json); close() }
        }
    }
    AlertDialog(onDismissRequest = close, title = { Text("链与 RPC") }, text = {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                TextButton(onClick = { importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }, enabled = !busy) { Text("导入 Mac 配置") }
                TradeField(id, { id = it }, "链 ID", !busy, KeyboardType.Number)
                TradeField(name, { name = it }, "链名", !busy)
                TradeField(symbol, { symbol = it }, "原生币", !busy)
                TradeField(decimals, { decimals = it }, "原生币精度", !busy, KeyboardType.Number)
                OutlinedTextField(rpcs, { rpcs = it }, Modifier.fillMaxWidth(), enabled = !busy, label = { Text("HTTPS RPC") }, minLines = 2, maxLines = 4, visualTransformation = PasswordVisualTransformation())
                TradeField(quick, { quick = it }, "快捷金额（逗号分隔）", !busy)
                TradeField(target, { target = it }, "中转 RPC 目标 ID", !busy)
                if (issue.isNotBlank()) Text(issue, color = MaterialTheme.colorScheme.error)
            }
        }
    }, confirmButton = {
        Button(enabled = !busy, onClick = {
            val number = id.toLongOrNull()
            val scale = decimals.toIntOrNull()
            if (number == null || scale == null) issue = "链 ID 或精度无效"
            else {
                desk.saveProfile(TradeChainProfile(number, name.trim(), symbol.trim(), scale, TradeProfiles.split(rpcs),
                    TradeProfiles.split(quick), if (number == chain.id) chain.assetAmounts else emptyMap(), target.trim()))
                close()
            }
        }) { Text("保存") }
    }, dismissButton = {
        Row {
            TextButton(onClick = { desk.removeProfile(chain.id); close() }, enabled = !busy && dialogState.chains.size > 1) { Text("删除当前链") }
            TextButton(onClick = close) { Text("返回") }
        }
    })
}

@Composable private fun RelayDialog(desk: TradeDesk, busy: Boolean, close: () -> Unit) {
    var base by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = close, title = { Text("认证 HTTPS 中转") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TradeField(base, { base = it }, "HTTPS 根地址", !busy, KeyboardType.Uri)
                OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth(), singleLine = true, enabled = !busy,
                    label = { Text("设备令牌") }, visualTransformation = PasswordVisualTransformation())
            }
        }, confirmButton = { Button(onClick = { desk.setRelay(base, token); close() }, enabled = !busy && base.isNotBlank() && token.isNotBlank()) { Text("保存") } },
        dismissButton = { TextButton(onClick = { desk.setRelay("", ""); close() }, enabled = !busy) { Text("关闭中转") } })
}

@Composable private fun TradeField(value: String, change: (String) -> Unit, label: String, enabled: Boolean,
                                    type: KeyboardType = KeyboardType.Ascii) {
    OutlinedTextField(value, change, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = enabled,
        label = { Text(label) }, keyboardOptions = KeyboardOptions(keyboardType = type), shape = RoundedCornerShape(12.dp))
}
@Composable private fun <T> TradeMenu(label: String, options: List<Pair<String, T>>, enabled: Boolean, onPick: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }, enabled = enabled) { Text(label, fontWeight = FontWeight.SemiBold) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (name, value) -> DropdownMenuItem(text = { Text(name) }, onClick = { expanded = false; onPick(value) }) }
        }
    }
}
private fun short(value: String) = if (value.length > 16) value.take(8) + "…" + value.takeLast(6) else value
private fun String.orderAction() = when (this) {
    "buy" -> "买入"; "sell" -> "卖出"; "approve" -> "授权"; "cancel" -> "取消"; "speedup" -> "加速"; else -> this
}
private fun OrderStatus.display() = when (this) {
    OrderStatus.STAGED, OrderStatus.UNKNOWN -> "结果待核对"
    OrderStatus.PENDING -> "待打包"
    OrderStatus.CONFIRMED -> "已确认"
    OrderStatus.REVERTED -> "执行回滚"
    OrderStatus.REPLACED -> "Nonce 已由其他交易使用"
    OrderStatus.NONCE_CONSUMED -> "Nonce 已使用，交易结果待核实"
}
