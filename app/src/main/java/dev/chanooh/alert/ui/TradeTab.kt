package dev.chanooh.alert.ui

import android.app.Activity
import android.app.KeyguardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.chanooh.alert.trade.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun TradeTab(desk: TradeDesk, seed: TradeInput?, modifier: Modifier = Modifier) {
    val state by desk.state.collectAsState()
    val context = LocalContext.current
    val clip = LocalClipboardManager.current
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
    var inner by remember { mutableStateOf(false) }
    var buy by remember { mutableStateOf(true) }
    var amount by remember { mutableStateOf("") }
    var slip by remember { mutableStateOf("100") }
    var gas by remember { mutableStateOf(13000) }
    val unlimited = state.unlimited
    val source = state.route
    var priceQuote by remember { mutableStateOf<UsableQuote?>(null) }
    var orderResult by remember { mutableStateOf<TradeOrder?>(null) }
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

    fun inputsChanged() { analysis = null; priceQuote = null; orderResult = null }
    fun inspect(profile: TradeChainProfile, input: TradeInput) {
        desk.analyze(profile, input) { finding ->
            analysis = finding
            inner = finding.inner != null
            token = finding.token ?: input.token
            priceQuote = null
        }
    }
    LaunchedEffect(Unit) { desk.checkVault() }
    LaunchedEffect(seed) {
        val fromAlert = seed ?: return@LaunchedEffect
        section = "交易"
        tx = fromAlert.tx
        token = fromAlert.token
        sourceWallet = fromAlert.owner
        inputsChanged()
        missingChainId = fromAlert.chain?.takeIf { id -> state.chains.none { it.id == id } }
        unresolvedChain = fromAlert.chain == null || missingChainId != null
        if (fromAlert.chain != null) state.chains.find { it.id == fromAlert.chain }?.let {
            chainId = it.id
            if (it.rpcs.isNotEmpty()) inspect(it, fromAlert)
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("交易", "持仓", "订单").forEach { s ->
                    FilterChip(selected = section == s, onClick = { section = s }, label = { Text(s) })
                }
            }
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TradeMenu(if (unresolvedChain) "选择链" else chain.name, state.chains.map { it.name to it.id }, !state.busy && section != "订单") {
                    chainId = it; unresolvedChain = false; missingChainId = null; inputsChanged(); holdings = null; amount = ""
                }
                TextButton(onClick = { config = true }, enabled = !state.busy) { Text("链设置") }
                TextButton(onClick = { relay = true }, enabled = !state.busy) { Text("中转") }
                TextButton(onClick = { api = true }, enabled = !state.busy) { Text("行情 API") }
            }
            if (unresolvedChain) Text(missingChainId?.let { "通知中的链 $it 尚未配置，请选择对应链或添加配置" }
                ?: "通知未提供链信息，请选择对应链", color = MaterialTheme.colorScheme.error)
            val wallet = state.wallet
            when {
                wallet != null -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssetAddress(wallet)
                    IconButton(onClick = { desk.lock(); priceQuote = null; holdings = null }, enabled = !state.busy) {
                        Icon(Icons.Rounded.Lock, "锁定钱包")
                    }
                }
                state.configured -> OutlinedButton(onClick = {
                    val keyguard = context.getSystemService(KeyguardManager::class.java)
                    @Suppress("DEPRECATION")
                    val auth = keyguard.createConfirmDeviceCredentialIntent("解锁交易钱包", null)
                    if (auth == null) authError = "请先设置手机锁屏密码" else {
                        authError = null
                        unlock.launch(auth)
                    }
                }, enabled = !state.busy) { Text("解锁钱包") }
                else -> Text("未配置钱包", style = MaterialTheme.typography.bodySmall)
            }
            (state.notice ?: authError)?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
        }
        when (section) {
            "交易" -> {
                item {
                    TradeField(token, { token = it.trim(); inputsChanged() }, "代币 CA", !state.busy)
                    TradeField(tx, { tx = it.trim(); sourceWallet = ""; inputsChanged() }, "原交易哈希", !state.busy)
                    OutlinedButton(onClick = { inspect(chain, TradeInput(chain.id, tx, token, sourceWallet)) },
                        enabled = !state.busy && !unresolvedChain && (tx.isNotBlank() || token.isNotBlank())) { Text("解析") }
                }
                val found = analysis
                if (found != null) {
                    item {
                        found.digest?.let { digest ->
                            Text(if (digest.success) "原交易资产流" else "原交易失败", style = MaterialTheme.typography.titleMedium)
                            if (digest.nativeValue.signum() != 0) {
                                Text("${digest.nativeValue.signum().flowLabel()} ${dev.chanooh.alert.trade.TokenAmounts.format(digest.nativeValue.abs(), chain.decimals)} ${chain.symbol}")
                            }
                            found.flows.forEach { flow ->
                                Text(flow, style = MaterialTheme.typography.bodySmall)
                            }
                            if (digest.nftContracts.isNotEmpty()) Text("NFT · ${digest.nftContracts.size} 个合约")
                            val details = listOfNotNull(digest.target?.let(::short), digest.selector.takeIf(String::isNotBlank))
                            if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                            found.signatures.take(3).forEach { signature ->
                                Text(signature, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    if (found.token != null) item {
                        HorizontalDivider()
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = inner, enabled = found.inner != null && !state.busy,
                                onClick = { inner = true; priceQuote = null; amount = "" }, label = { Text(found.inner?.label ?: "内盘不可用") })
                            FilterChip(selected = !inner, enabled = !state.busy, onClick = { inner = false; priceQuote = null; amount = "" }, label = { Text("外盘兑换") })
                        }
                        if (!inner) {
                            TradeMenu(source.display, RouteSource.entries.map { it.display to it }, !state.busy) {
                                desk.tradeOptions(unlimited, state.preApprove, it); priceQuote = null
                            }
                            TradeField(payment, { payment = it.trim(); priceQuote = null; amount = "" }, "计价代币 CA（空为原生币）", !state.busy)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = buy, enabled = !state.busy, onClick = { buy = true; amount = ""; priceQuote = null }, label = { Text("买入") })
                            FilterChip(selected = !buy, enabled = !state.busy && (!inner || found.inner?.inner?.protocol !in setOf("openfour", "catalog", "catalog-tuple", "static-words")),
                                onClick = { buy = false; amount = ""; priceQuote = null }, label = { Text("卖出") })
                        }
                        val payAsset = if (inner) found.inner?.payment else payment.lowercase().ifBlank { NATIVE }
                        val options = if (!buy) listOf("25%", "50%", "75%", "100%") else if (payAsset == NATIVE) chain.quickAmounts
                            else chain.assetAmounts[payAsset].orEmpty()
                        options.chunked(4).forEach { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                row.forEach { choice ->
                                    FilterChip(selected = amount == choice, enabled = !state.busy, onClick = { amount = choice; priceQuote = null },
                                        label = { Text(choice) }, modifier = Modifier.weight(1f))
                                }
                            }
                        }
                        TradeField(amount, { amount = it; priceQuote = null }, "交易金额", !state.busy, KeyboardType.Decimal)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TradeMenu("滑点 $slip%", listOf("100%" to "100", "20%" to "20", "10%" to "10", "5%" to "5", "1%" to "1"), !state.busy) {
                                slip = it; priceQuote = null
                            }
                            TradeMenu(if (gas == 13000) "快速 1.3×" else "标准", listOf("快速 1.3×" to 13000, "标准" to 10000), !state.busy) { gas = it }
                            TradeMenu(if (unlimited) "无限授权" else "精确授权", listOf("精确授权" to false, "无限授权" to true), !state.busy) {
                                desk.tradeOptions(it, state.preApprove, source)
                            }
                        }
                        if (buy) FilterChip(selected = state.preApprove, enabled = !state.busy,
                            onClick = { desk.tradeOptions(unlimited, !state.preApprove, source) }, label = { Text("买后预授权") })
                        val ready = !state.busy && amount.isNotBlank() && state.wallet != null
                        val slippage = slip.toInt() * 100
                        priceQuote?.let {
                            Text(it.swap.label, style = MaterialTheme.typography.titleSmall)
                            Text("${it.assetLabel} → ${it.receiptLabel}", style = MaterialTheme.typography.titleMedium)
                            Text("最低到手 ${it.minimumLabel}", style = MaterialTheme.typography.bodySmall)
                            if (it.options.size > 1) it.options.forEach { (provider, output) ->
                                Text("$provider · $output", style = MaterialTheme.typography.bodySmall)
                            }
                            if (it.approval) Text("需要代币授权", style = MaterialTheme.typography.bodySmall)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { desk.preview(found, inner, buy, amount, payment, slippage, source) { priceQuote = it } },
                                enabled = ready, modifier = Modifier.weight(1f)) { Text("查报价") }
                            Button(onClick = { desk.place(found, inner, buy, amount, payment, slippage, gas, unlimited, source, state.preApprove) { orderResult = it } },
                                enabled = ready, modifier = Modifier.weight(1f)) { Text(if (buy) "买入" else "卖出") }
                        }
                        orderResult?.let { out ->
                            Text("${out.status.display()} · ${short(out.hash)}")
                            TextButton(onClick = { section = "订单" }) { Text("查看订单") }
                        }
                    }
                }
            }
            "持仓" -> {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        IconButton(onClick = { desk.holdings(chain) { holdings = it } }, enabled = state.wallet != null && !state.busy) {
                            Icon(Icons.Rounded.Refresh, "刷新持仓")
                        }
                        FilterChip(selected = filterSmall, onClick = { filterSmall = !filterSmall }, label = { Text("≥ $0.10") })
                        FilterChip(selected = showUnpriced, onClick = { showUnpriced = !showUnpriced }, label = { Text("未估值") })
                    }
                    TradeField(token, { token = it.trim(); inputsChanged() }, "自选代币 CA", !state.busy)
                    TextButton(onClick = { desk.track(chain.id, token) }, enabled = !state.busy && token.isNotBlank()) { Text("加入自选") }
                    holdings?.let {
                        Text(it.native, style = MaterialTheme.typography.titleLarge)
                        Text(it.source + if (it.partial) " · 部分覆盖" else "", style = MaterialTheme.typography.bodySmall)
                    }
                }
                val rows = holdings?.tokens.orEmpty().filter {
                    it.usd?.let { usd -> !filterSmall || usd >= java.math.BigDecimal("0.10") } ?: showUnpriced
                }
                items(rows, key = { it.address }) { row ->
                    Column {
                        Text(row.balance, style = MaterialTheme.typography.titleMedium)
                        Text(listOfNotNull(short(row.address), row.usd?.let { "$" + it.setScale(2, java.math.RoundingMode.HALF_UP) }).joinToString(" · "))
                        Row {
                            TextButton(onClick = {
                                section = "交易"; token = row.address; tx = ""; sourceWallet = ""; buy = false; amount = ""; inputsChanged()
                                inspect(chain, TradeInput(chain.id, "", row.address, ""))
                            }, enabled = !state.busy) { Text("卖出") }
                            TextButton(onClick = { desk.untrack(chain.id, row.address) }, enabled = !state.busy) { Text("移出自选") }
                        }
                        HorizontalDivider()
                    }
                }
            }
            else -> {
                if (state.orders.isEmpty()) item { Text("暂无本机订单", style = MaterialTheme.typography.bodyMedium) }
                items(state.orders, key = { "${it.chainId}:${it.hash}" }) { row ->
                    Column {
                        Text("${row.action.orderAction()} · ${row.status.display()}", style = MaterialTheme.typography.titleMedium)
                        Row {
                            Text("${state.chains.find { it.id == row.chainId }?.name ?: row.chainId} · ${short(row.hash)}", modifier = Modifier.weight(1f))
                            IconButton(onClick = { clip.setText(AnnotatedString(row.hash)) }) { Icon(Icons.Rounded.ContentCopy, "复制哈希") }
                        }
                        Row {
                            if (!row.terminal) TextButton(onClick = { desk.updateOrder(row, "refresh") }, enabled = !state.busy) { Text("查询") }
                            if (row.uncertain) TextButton(onClick = { desk.updateOrder(row, "retry") },
                                enabled = !state.busy && state.wallet.equals(row.wallet, true)) { Text("重发原单") }
                            if (row.status == OrderStatus.PENDING && state.wallet.equals(row.wallet, true)) {
                                TextButton(onClick = { desk.updateOrder(row, "speedup", gas) }, enabled = !state.busy) { Text("加速") }
                                TextButton(onClick = { cancel = row }, enabled = !state.busy) { Text("取消交易") }
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
        item { androidx.compose.foundation.layout.Spacer(Modifier.padding(6.dp)) }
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
        label = { Text(label) }, keyboardOptions = KeyboardOptions(keyboardType = type))
}
@Composable private fun <T> TradeMenu(label: String, options: List<Pair<String, T>>, enabled: Boolean, onPick: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        TextButton(onClick = { expanded = true }, enabled = enabled) { Text(label) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (name, value) -> DropdownMenuItem(text = { Text(name) }, onClick = { expanded = false; onPick(value) }) }
        }
    }
}
@Composable private fun AssetAddress(value: String) {
    val clip = LocalClipboardManager.current
    TextButton(onClick = { clip.setText(AnnotatedString(value)) }) { Text(short(value)) }
}
private fun short(value: String) = if (value.length > 16) value.take(8) + "…" + value.takeLast(6) else value
private fun Int.flowLabel() = if (this > 0) "收到" else "支出"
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
