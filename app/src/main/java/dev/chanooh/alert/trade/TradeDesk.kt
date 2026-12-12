package dev.chanooh.alert.trade

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.chanooh.alert.alert.AlertHistoryItem
import dev.chanooh.alert.alert.AlertTextParser
import dev.chanooh.alert.alert.ExtractedEntityKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.math.BigInteger
import java.util.concurrent.ConcurrentHashMap

internal fun selectTargetToken(chainId: Long, explicitToken: String, digest: EvmTransactionDigest?): String? {
    explicitToken.takeIf(String::isNotBlank)?.let { return EvmAbi.address(it) }
    val row = digest ?: return null
    val positives = row.tokenFlows.entries.filter { it.value.signum() > 0 }.map { it.key }
    val negatives = row.tokenFlows.entries.filter { it.value.signum() < 0 }.map { it.key }
    return positives.firstOrNull { !EvmChainAssets.isQuoteToken(chainId, it) }
        ?: negatives.firstOrNull { !EvmChainAssets.isQuoteToken(chainId, it) }
        ?: positives.firstOrNull()
        ?: negatives.firstOrNull()
}

internal data class TradeInput(val chain: Long?, val tx: String, val token: String, val owner: String) {
    companion object {
        fun alert(item: AlertHistoryItem): TradeInput? {
            item.trade?.let { if (it.chainId > 0) return TradeInput(it.chainId, it.txHash, it.token, it.wallet) else return null }
            return fromMessage(item.message)
        }
        fun fromMessage(message: String): TradeInput? {
            val entities = AlertTextParser.extractEntities(message)
            val hash = entities.filter { it.kind == ExtractedEntityKind.EVM_TX }.map { it.value.lowercase() }.distinct().singleOrNull().orEmpty()
            val ca = Regex("(?im)^(?:CA|Token CA|资产|代币合约)\\s*[:：]?\\s*(0x[0-9a-f]{40})\\b")
                .find(message)?.groupValues?.get(1).orEmpty()
            val owner = Regex("(?im)^付款钱包\\s*[:：]?\\s*(0x[0-9a-f]{40})\\b")
                .find(message)?.groupValues?.get(1).orEmpty()
            if (hash.isEmpty() && ca.isEmpty()) return null
            val urlChain = entities.filter { it.kind == ExtractedEntityKind.URL }
                .mapNotNull { EvmChainAssets.chainIdFromExplorerUrl(it.value) }
                .distinct().singleOrNull()
            val headerChain = message.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
                ?.split(" · ")?.takeIf { it.size >= 2 }?.firstOrNull()
                ?.let(EvmChainAssets::chainIdFromName)
            val chain = urlChain ?: headerChain
            return TradeInput(chain, hash, ca, owner)
        }
    }
}

internal data class TradeAnalysis(
    val profile: TradeChainProfile,
    val token: String?,
    val digest: EvmTransactionDigest?,
    val inner: Market?,
    val flows: List<String> = emptyList(),
    val signatures: List<String> = emptyList(),
    val tokenSymbol: String = "",
    val tokenName: String = "",
    val outSummary: String? = null,
    val inSummary: String? = null,
    val walletTokenBalance: String? = null,
    val myTokenBalance: String? = null,
    val note: String? = null,
    val methodSignature: String = "",
    val methodArgsSummary: String = "",
    val mintPlan: SimpleMintPlan? = null
)
internal data class UsableQuote(val swap: Swap, val assetLabel: String, val receiptLabel: String, val approval: Boolean,
    val minimumLabel: String, val options: List<Pair<String, String>>)
internal data class HoldingsResult(val native: String, val tokens: List<Holding>, val source: String, val partial: Boolean)
internal data class DeskState(
    val chains: List<TradeChainProfile> = TradeProfiles.defaults(), val busy: Boolean = false, val configured: Boolean = false,
    val wallet: String? = null, val notice: String? = null, val orders: List<TradeOrder> = emptyList(),
    val unlimited: Boolean = false, val preApprove: Boolean = false, val route: RouteSource = RouteSource.AUTO
)

internal class TradeDesk(application: Application) : AndroidViewModel(application) {
    private val storage = TradeStorage(application)
    private val vault by lazy { AndroidTradeVault(application) }
    private val signer by lazy { VaultTradeSigner(vault) }
    private val http = TradeHttpClient()
    private val catalog by lazy {
        TradeCatalog(application.assets.open("signature-catalog.generated.json").bufferedReader().use { it.readText() })
    }
    private val monitor = Any()
    private val readers = ConcurrentHashMap<TradeChainProfile, EvmWalletRpc>()
    private val analyses = object : LinkedHashMap<TradeInput, Pair<Long, TradeAnalysis>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<TradeInput, Pair<Long, TradeAnalysis>>?) = size > 32
    }
    private val btcInspections = object : LinkedHashMap<String, Pair<Long, BtcInspection>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, Pair<Long, BtcInspection>>?) = size > 32
    }
    private val stateInternal = MutableStateFlow(DeskState(configured = vault.isConfigured(), chains = storage.chains(), orders = storage.all(),
        unlimited = storage.tradeFlag("unlimited"), preApprove = storage.tradeFlag("pre_approve"), route = storage.defaultRoute()))
    val state = stateInternal.asStateFlow()

    fun checkVault() {
        stateInternal.value = stateInternal.value.copy(configured = vault.isConfigured(),
            wallet = stateInternal.value.wallet.takeIf { vault.isUnlocked() })
    }
    fun unlock() = work({
        try { vault.unlock() }
        catch (_: java.security.GeneralSecurityException) { error("无法解锁，请确认设备凭据或重新导入钱包") }
        signer.address()
    }) { stateInternal.value = stateInternal.value.copy(wallet = it) }
    fun lock() {
        vault.lock()
        stateInternal.value = stateInternal.value.copy(wallet = null)
    }
    override fun onCleared() { vault.lock() }
    fun clearMessage() { stateInternal.value = stateInternal.value.copy(notice = null) }

    private fun reader(profile: TradeChainProfile): EvmWalletRpc = readers.getOrPut(profile) {
        tradeRpc(profile, storage.relay(), http)
    }

    private fun readAnalysis(profile: TradeChainProfile, input: TradeInput): TradeAnalysis {
        val key = input.copy(chain = profile.id)
        if (key.tx.isNotBlank()) synchronized(analyses) {
            analyses[key]?.takeIf { android.os.SystemClock.elapsedRealtime() - it.first < 90_000 }?.let { return it.second }
        }
        val rpc = reader(profile)
        rpc.verify(profile.id)
        val digest = input.tx.takeIf(String::isNotBlank)?.let { hash ->
            TradePrefetch.resolve(getApplication(), profile, hash, input.owner, rpc)
        }
        val token = selectTargetToken(profile.id, input.token, digest)
        val inner = token?.let { TradeRoutes(rpc, profile.id).inner(it, digest) ?: digest?.let { row ->
            runCatching { catalog.infer(it, row) }.getOrNull()
                ?: StaticBuyInference.discover(it, row, rpc)
                ?: StaticBuyInference.discoverProxyBypass(profile.id, it, row, rpc, catalog)
        } }
        val tokenMeta = token?.let { addr ->
            runCatching { rpc.token(addr) }.getOrElse {
                EvmChainAssets.knownToken(profile.id, addr)?.let { m -> EvmWalletRpc.Token(m.symbol, m.decimals) }
            }
        }
        val flows = buildList {
            if (digest != null && digest.success) {
                if (digest.nativeOutflow.signum() > 0) {
                    val est = if (digest.nativeOutflowEstimated) "~" else ""
                    add("支出 $est${TokenAmounts.format(digest.nativeOutflow, profile.decimals)} ${profile.symbol}")
                }
                if (digest.nativeInflow.signum() > 0) {
                    val est = if (digest.nativeInflowEstimated) "~" else ""
                    add("收到 $est${TokenAmounts.format(digest.nativeInflow, profile.decimals)} ${profile.symbol}")
                }
                digest.tokenFlows.entries.take(8).forEach { (addr, units) ->
                    val flow = if (units.signum() > 0) "收到" else "支出"
                    val meta = if (addr == token) tokenMeta else runCatching { rpc.token(addr) }.getOrElse {
                        EvmChainAssets.knownToken(profile.id, addr)?.let { m -> EvmWalletRpc.Token(m.symbol, m.decimals) }
                    }
                    val formatted = meta?.let { label(units.abs(), it) }
                    add("$flow ${formatted ?: "${units.abs()} 原子单位"} · ${addr.take(8)}…${addr.takeLast(4)}")
                }
            }
        }
        val outSummary = digest?.takeIf { it.success }?.let { row ->
            if (row.nativeOutflow.signum() > 0) {
                val est = if (row.nativeOutflowEstimated) "~" else ""
                "$est${TokenAmounts.format(row.nativeOutflow, profile.decimals)} ${profile.symbol}"
            } else {
                val negs = row.tokenFlows.entries.filter { it.value.signum() < 0 }
                val primary = negs.firstOrNull { it.key == token } ?: negs.firstOrNull()
                primary?.let { (addr, amt) ->
                    val meta = if (addr == token) tokenMeta else runCatching { rpc.token(addr) }.getOrElse {
                        EvmChainAssets.knownToken(profile.id, addr)?.let { m -> EvmWalletRpc.Token(m.symbol, m.decimals) }
                    }
                    meta?.let { label(amt.abs(), it) } ?: "${amt.abs()} 原子单位"
                }
            }
        }
        val inSummary = digest?.takeIf { it.success }?.let { row ->
            val poss = row.tokenFlows.entries.filter { it.value.signum() > 0 }
            val primary = poss.firstOrNull { it.key == token } ?: poss.firstOrNull()
            if (primary != null) {
                val meta = if (primary.key == token) tokenMeta else runCatching { rpc.token(primary.key) }.getOrElse {
                    EvmChainAssets.knownToken(profile.id, primary.key)?.let { m -> EvmWalletRpc.Token(m.symbol, m.decimals) }
                }
                meta?.let { label(primary.value.abs(), it) } ?: "${primary.value.abs()} 原子单位"
            } else if (row.nativeInflow.signum() > 0) {
                val est = if (row.nativeInflowEstimated) "~" else ""
                "$est${TokenAmounts.format(row.nativeInflow, profile.decimals)} ${profile.symbol}"
            } else null
        }
        val walletTokenBalance = if (token != null && tokenMeta != null && digest?.wallet?.isNotBlank() == true) {
            runCatching { label(rpc.balance(digest.wallet, token), tokenMeta) }.getOrNull()
        } else null
        val myTokenBalance = if (token != null && tokenMeta != null && vault.isUnlocked()) {
            runCatching { label(rpc.balance(signer.address(), token), tokenMeta) }.getOrNull()
        } else null
        val rawSignatures = digest?.selector?.takeIf(String::isNotBlank)?.let {
            runCatching { catalog.matchingSignatures(it) }.getOrDefault(emptyList())
        }.orEmpty()
        val resolvedMethodSignature = digest?.selector?.takeIf(String::isNotBlank)?.let { sel ->
            runCatching { catalog.resolveSignature(sel, digest.calldata.orEmpty(), allowRemote = true) }.getOrDefault("")
        }.orEmpty()
        val resolvedArgsSummary = if (resolvedMethodSignature.isNotBlank() && digest != null) {
            runCatching { catalog.formatStaticArgsSummary(resolvedMethodSignature, digest.calldata.orEmpty()) }.getOrDefault("")
        } else ""
        val myUnlockedWallet = if (vault.isUnlocked()) runCatching { signer.address() }.getOrNull() else null
        val mintPlan = digest?.let { row ->
            val shouldAnalyzeMint = row.nftContracts.isNotEmpty() ||
                resolvedMethodSignature.matches(Regex("(?i)^(mint|publicMint|freeMint|safeMint|batchMint|mintBatch|mintTo|mintNFT|mintPublic|mintTokens|mintMany|mintWithETH|reserve|reserveMint|claim|claimNFT|claimMint).*")) ||
                (!row.hasSwapEvent && outSummary == null && inSummary == null)
            if (shouldAnalyzeMint) {
                runCatching { SimpleMintEngine.analyze(profile, row, myUnlockedWallet, resolvedMethodSignature, resolvedArgsSummary, rpc) }.getOrNull()
            } else null
        }
        val suppressNoisyAbi = digest != null && (digest.hasSwapEvent || digest.nftContracts.isNotEmpty() || resolvedMethodSignature.isNotBlank() || (outSummary != null && inSummary != null))
        val signatures = if (suppressNoisyAbi) emptyList() else rawSignatures
        val note = digest?.let { row ->
            listOfNotNull(
                if (!row.success) "交易执行失败" else null,
                when (row.nativeInflowSource) {
                    "v4" -> "原生币流入来自 V4 Swap 事件"
                    "okx" -> "原生币流入来自 OKX 路由事件"
                    "unwrap" -> "原生币流入为解包估算，未核实最终收款方"
                    else -> null
                },
                if (row.nativeOutflow.signum() > 0 && row.nativeOutflowEstimated) "原生币为交易附带金额，未扣退款" else null
            ).joinToString(" · ").ifBlank { null }
        }
        return TradeAnalysis(
            profile = profile,
            token = token,
            digest = digest,
            inner = inner,
            flows = flows,
            signatures = signatures,
            tokenSymbol = tokenMeta?.symbol?.ifBlank { EvmChainAssets.knownTokenSymbol(profile.id, token).orEmpty() }
                ?: EvmChainAssets.knownTokenSymbol(profile.id, token).orEmpty(),
            tokenName = tokenMeta?.name.orEmpty(),
            outSummary = outSummary,
            inSummary = inSummary,
            walletTokenBalance = walletTokenBalance,
            myTokenBalance = myTokenBalance,
            note = note,
            methodSignature = resolvedMethodSignature,
            methodArgsSummary = resolvedArgsSummary,
            mintPlan = mintPlan
        ).also {
            if (key.tx.isNotBlank()) synchronized(analyses) { analyses[key] = android.os.SystemClock.elapsedRealtime() to it }
        }
    }

    fun analyze(profile: TradeChainProfile, input: TradeInput, done: (TradeAnalysis) -> Unit) = work({
        require(input.tx.isNotBlank() || input.token.isNotBlank()) { "请输入代币地址或交易哈希" }
        readAnalysis(profile, input)
    }, done)

    /**
     * Inline EVM inspection for the notification detail panel without switching tabs or mutating TradeTab busy state.
     */
    suspend fun inspectEvmForPanel(input: TradeInput, forceRefresh: Boolean = false): Result<TradeAnalysis> = withContext(Dispatchers.IO) {
        runCatching {
            val profile = stateInternal.value.chains.firstOrNull { it.id == input.chain }
                ?: error("不支持或未配置该 EVM 链（chainId=${input.chain ?: "?"}）")
            require(input.tx.isNotBlank() || input.token.isNotBlank()) { "缺少交易哈希或代币地址" }
            if (forceRefresh && input.tx.isNotBlank()) {
                synchronized(analyses) { analyses.remove(input.copy(chain = profile.id)) }
            }
            readAnalysis(profile, input)
        }
    }

    /**
     * Inline BTC forensic inspection directly from Esplora mirrors (cached per txid, zero server load).
     */
    suspend fun inspectBtcForPanel(txid: String, actorAddress: String = "", forceRefresh: Boolean = false): Result<BtcInspection> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = txid.trim().lowercase()
            require(clean.matches(Regex("[0-9a-f]{64}"))) { "缺少有效的 BTC 交易哈希" }
            val cacheKey = "$clean:${actorAddress.trim().lowercase()}"
            if (!forceRefresh) {
                synchronized(btcInspections) {
                    btcInspections[cacheKey]?.takeIf { android.os.SystemClock.elapsedRealtime() - it.first < 120_000 }?.let {
                        return@runCatching it.second
                    }
                }
            }
            BtcForensicInspector.inspect(clean, actorAddress).also { res ->
                synchronized(btcInspections) {
                    btcInspections[cacheKey] = android.os.SystemClock.elapsedRealtime() to res
                }
            }
        }
    }

    fun mintBurst(analysis: TradeAnalysis, count: Int, gas: Int, done: (List<TradeOrder>) -> Unit) {
        work({
            val plan = analysis.mintPlan ?: error("当前交易无可用 Mint 计划")
            check(plan.replayable && plan.replayData.isNotBlank()) { plan.reason.ifBlank { "当前 Mint 不支持直接构造" } }
            val profile = analysis.profile
            val rpc = reader(profile)
            val engine = TradeExecution(profile.id, rpc, signer, storage)
            // Rebuild calldata with unlocked wallet address if user unlocked after initial analyze
            val myAddr = signer.address()
            val finalData = if (analysis.digest != null) {
                SimpleMintEngine.inspectCalldata(
                    analysis.digest.calldata.orEmpty(),
                    analysis.digest.sender.orEmpty(),
                    analysis.digest.wallet.orEmpty(),
                    myAddr,
                    plan.methodSignature,
                    plan.to
                ).replayData.ifBlank { plan.replayData }
            } else plan.replayData
            engine.executeMintBurst(plan.to, plan.valueWei, finalData, count, gas)
        }) { sent ->
            stateInternal.value = stateInternal.value.copy(orders = storage.all())
            done(sent)
        }
    }

    private fun tokens(rpc: EvmWalletRpc, profile: TradeChainProfile, asset: String): EvmWalletRpc.Token =
        if (asset == NATIVE) EvmWalletRpc.Token(profile.symbol, profile.decimals) else rpc.token(asset)
    private fun label(amount: BigInteger?, token: EvmWalletRpc.Token) =
        amount?.let { (TokenAmounts.format(it, token.decimals) + " " + token.symbol).trim() } ?: "无可靠报价"

    private fun quote(analysis: TradeAnalysis, useInner: Boolean, buy: Boolean, amount: String, payment: String, slippage: Int, source: RouteSource): UsableQuote {
        val profile = analysis.profile
        val token = analysis.token ?: error("请指定目标代币")
        val wallet = signer.address()
        val rpc = reader(profile)
        rpc.verify(profile.id)
        val market = if (useInner) analysis.inner ?: error("没有可执行的内盘路径")
            else Market(token, "外盘", payment.ifBlank { NATIVE }.let(EvmAbi::address), source = source)
        val input = if (buy) market.payment else token
        val inMeta = tokens(rpc, profile, input)
        val units = if (!buy && amount.endsWith("%")) {
            val percent = amount.dropLast(1).toInt()
            require(percent in 1..100) { "卖出比例必须是 1% 到 100%" }
            rpc.balance(wallet, input) * BigInteger.valueOf(percent.toLong()) / BigInteger.valueOf(100)
        } else TokenAmounts.parse(amount, inMeta.decimals)
        require(units.signum() > 0) { "金额必须大于零" }
        val providers = if (useInner) null else AggregatorRoutes(profile.id, http, rpc, storage.relay(), storage.okx(), storage.kyberKey())
        val swap = TradeRoutes(rpc, profile.id, providers).swap(market, wallet, buy, units, slippage)
        val outMeta = tokens(rpc, profile, swap.outputAsset)
        val engine = TradeExecution(profile.id, rpc, signer, storage)
        return UsableQuote(swap, label(swap.input, inMeta), label(swap.output, outMeta), engine.allowance(swap) < swap.input,
            label(swap.minimum, outMeta), swap.candidates.map { (provider, units) -> provider to label(units, outMeta) })
    }
    fun preview(analysis: TradeAnalysis, useInner: Boolean, buy: Boolean, amount: String, payment: String, slip: Int, source: RouteSource, done: (UsableQuote) -> Unit) =
        work({ quote(analysis, useInner, buy, amount, payment, slip, source) }, done)

    fun place(analysis: TradeAnalysis, useInner: Boolean, buy: Boolean, amount: String, payment: String, slip: Int,
              gas: Int, unlimited: Boolean, source: RouteSource, preApprove: Boolean, done: (TradeOrder) -> Unit) {
        work({
            val profile = analysis.profile
            val rpc = reader(profile)
            val engine = TradeExecution(profile.id, rpc, signer, storage)
            val token = requireNotNull(analysis.token)
            var current = quote(analysis, useInner, buy, amount, payment, slip, source)
            if (current.approval) {
                val approvedSpender = current.swap.spender
                val approval = engine.approve(current.swap, token, gas, unlimited)
                var status = approval
                for (i in 0..11) {
                    if (status.terminal) break
                    delay(1500)
                    status = engine.refresh(status)
                }
                check(status.status == OrderStatus.CONFIRMED) { "授权未确认，本次未广播买卖；请查看订单" }
                val selectedSource = if (useInner) source else when (current.swap.label) {
                    "OKX" -> RouteSource.OKX; "KyberSwap" -> RouteSource.KYBER; else -> RouteSource.NATIVE
                }
                current = quote(analysis, useInner, buy, amount, payment, slip, selectedSource)
                check(!current.approval && current.swap.spender == approvedSpender) { "报价更新后授权已不适用；本次未广播买卖" }
            }
            val before = if (buy && preApprove) rpc.balance(signer.address(), token) else null
            val sent = engine.execute(current.swap, buy, token, gas)
            if (before == null) return@work sent
            viewModelScope.launch(Dispatchers.IO) {
                var status = sent
                try {
                    repeat(12) {
                        if (!status.terminal) {
                            delay(1500)
                            status = engine.refresh(status)
                        }
                    }
                    if (status.status == OrderStatus.CONFIRMED) {
                        val received = rpc.balance(signer.address(), token) - before
                        if (received.signum() > 0) {
                            val market = if (useInner) analysis.inner ?: return@launch else
                                Market(token, "外盘", payment.ifBlank { NATIVE }.let(EvmAbi::address), source = source)
                            val aggregators = if (useInner) null else AggregatorRoutes(profile.id, http, rpc, storage.relay(), storage.okx(), storage.kyberKey())
                            val sellRoute = TradeRoutes(rpc, profile.id, aggregators).swap(market, signer.address(), false, received, 10000)
                            if (engine.allowance(sellRoute) < received) engine.approve(sellRoute, token, gas, unlimited)
                        }
                    } else {
                        withContext(Dispatchers.Main) { stateInternal.value = stateInternal.value.copy(notice = "买单尚未确认，买后预授权未执行；请查看订单") }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    withContext(Dispatchers.Main) { stateInternal.value = stateInternal.value.copy(notice = "买单已记录，买后预授权未完成") }
                } finally {
                    withContext(Dispatchers.Main) { stateInternal.value = stateInternal.value.copy(orders = runCatching { storage.all() }.getOrDefault(stateInternal.value.orders)) }
                }
            }
            sent
        }, done)
    }

    fun updateOrder(order: TradeOrder, action: String, gas: Int = 13000, done: (TradeOrder) -> Unit = {}) =
        work({
            val profile = storage.chains().find { it.id == order.chainId } ?: error("订单对应的链尚未配置")
            val engine = TradeExecution(profile.id, reader(profile), signer, storage)
            when (action) {
                "retry" -> {
                    require(signer.address().equals(order.wallet, true)) { "请解锁发出这笔订单的钱包" }
                    engine.retry(order)
                }
                "speedup" -> engine.replace(order, false, gas)
                "cancel" -> engine.replace(order, true, gas)
                else -> engine.refresh(order)
            }
        }, done)

    fun holdings(profile: TradeChainProfile, done: (HoldingsResult) -> Unit) = work({
        val wallet = signer.address()
        val rpc = reader(profile)
        rpc.verify(profile.id)
        val native = label(rpc.balance(wallet, NATIVE), EvmWalletRpc.Token(profile.symbol, profile.decimals))
        val okx = storage.okx()
        val indexed = if (okx.configured) runCatching {
            AggregatorRoutes(profile.id, http, rpc, storage.relay(), okx, "").inventory(wallet)
        }.getOrNull() else null
        val ankr = if (indexed == null && storage.ankrKey().isNotBlank()) runCatching {
            AnkrInventory(http, storage.relay()).read(profile.id, wallet, storage.ankrKey())
        }.getOrNull() else null
        val discovered = indexed?.let { it to false } ?: ankr ?: discover(profile, wallet)
        val candidates = (storage.tracked(profile.id) + storage.all().filter { it.chainId == profile.id && it.wallet.equals(wallet, true) }
            .map { it.token }).filter { it !in discovered.first.keys }.take(30)
        val queries = candidates.map { asset -> java.util.concurrent.Callable {
                val balance = rpc.balance(wallet, asset)
                if (balance.signum() <= 0) null else {
                    val meta = rpc.token(asset)
                    Holding(asset, meta.symbol.ifBlank { asset.take(10) }, label(balance, meta))
                }
        } }
        val results = inventoryWorkers.invokeAll(queries, 18, java.util.concurrent.TimeUnit.SECONDS)
            .map { runCatching { it.get() } }
        val partial = discovered.second || candidates.size == 30 || results.any { it.isFailure }
        val checked = results.mapNotNull { it.getOrNull() }
        HoldingsResult(native, (discovered.first.values + checked).sortedByDescending { it.usd },
            if (indexed != null) "OKX + 链上余额" else if (ankr != null) "Ankr + 链上余额" else if (explorers.containsKey(profile.id)) "Blockscout + 链上余额" else "订单与自选代币", partial)
    }, done)
    private fun discover(profile: TradeChainProfile, wallet: String): Pair<Map<String, Holding>, Boolean> {
        val host = explorers[profile.id] ?: return emptyMap<String, Holding>() to true
        val result = linkedMapOf<String, Holding>()
        var next: JSONObject? = null
        repeat(4) {
            val params = next?.keys()?.asSequence()?.map { key -> key to next!!.get(key).toString() }?.toList().orEmpty()
            val query = (listOf("type" to "ERC-20") + params).joinToString("&") { (k, v) ->
                java.net.URLEncoder.encode(k, "UTF-8") + "=" + java.net.URLEncoder.encode(v, "UTF-8")
            }
            val row = try {
                val response = http.execute(TradeProfiles.https("https://$host/api/v2/addresses/$wallet/tokens?$query"), "GET",
                    null, emptyMap(), true, null, null, null)
                if (response.status != 200) return result to true
                JSONObject(response.body.toString(Charsets.UTF_8))
            } catch (_: Exception) { return result to true }
            val items = row.optJSONArray("items") ?: return result to true
            for (i in 0 until items.length()) runCatching {
                val item = items.getJSONObject(i)
                val token = item.getJSONObject("token")
                if (token.optString("type") != "ERC-20" || token.optBoolean("is_spam")) return@runCatching
                val address = EvmAbi.address(token.optString("address_hash").ifBlank { token.getString("address") })
                val quantity = item.getString("value").toBigInteger()
                if (quantity.signum() <= 0) return@runCatching
                val balance = TokenAmounts.format(quantity, token.optInt("decimals", -1))
                val usd = token.optString("exchange_rate").takeIf { it.length <= 64 }?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
                    ?.multiply(balance.toBigDecimal())
                val symbol = token.optString("symbol").replace(Regex("[\\p{C}]"), "").take(24).ifBlank { address.take(10) }
                result[address] = Holding(address, symbol, "$balance $symbol", usd)
            }
            if (row.has("next_page_params") && row.isNull("next_page_params")) return result to false
            next = row.optJSONObject("next_page_params") ?: return result to true
        }
        return result to true
    }

    fun track(chain: Long, token: String) = work({ synchronized(monitor) { storage.track(chain, token) } }) {}
    fun untrack(chain: Long, token: String) = work({ synchronized(monitor) { storage.untrack(chain, token) } }) {}
    fun mergeProfiles(json: String) = work({
        val current = storage.chains().associateBy { it.id }
        val updates = TradeProfiles.importJson(json).associateBy { it.id }
        storage.writeChains((current + updates.mapValues { (id, item) ->
            val old = current[id]
            if (old == null) item else item.copy(rpcs = (item.rpcs + old.rpcs).distinct().take(12), relayTarget = item.relayTarget.ifEmpty { old.relayTarget })
        }).values.toList())
    }) { reloadProfiles() }
    fun saveProfile(profile: TradeChainProfile) = work({
        val rows = storage.chains().associateBy { it.id } + (profile.id to TradeProfiles.validate(profile))
        storage.writeChains(rows.values.toList())
    }) { reloadProfiles() }
    fun removeProfile(id: Long) = work({
        storage.writeChains(storage.chains().filter { it.id != id })
    }) { reloadProfiles() }
    fun setRelay(base: String, token: String) = work({ storage.writeRelay(TradeRelay(base.trim(), token.trim())) }) { reloadProfiles() }
    fun setAggregators(key: String, secret: String, passphrase: String, kyber: String, ankr: String, clearOkx: Boolean, clearKyber: Boolean, clearAnkr: Boolean) =
        work({
            val fields = listOf(key.trim(), secret.trim(), passphrase.trim())
            val okx = when {
                clearOkx -> OkxAccess("", "", "")
                fields.all(String::isEmpty) -> storage.okx()
                else -> OkxAccess(fields[0], fields[1], fields[2])
            }
            val savedKyber = when { clearKyber -> ""; kyber.isBlank() -> storage.kyberKey(); else -> kyber.trim() }
            storage.writeAggregators(okx, savedKyber)
            if (clearAnkr) storage.writeAnkrKey("") else if (ankr.isNotBlank()) storage.writeAnkrKey(ankr.trim())
        }) {
            stateInternal.value = stateInternal.value.copy(notice = "行情凭据已保存")
        }
    fun tradeOptions(unlimited: Boolean, preApprove: Boolean, route: RouteSource) {
        storage.writeOptions(unlimited, preApprove, route)
        stateInternal.value = stateInternal.value.copy(unlimited = unlimited, preApprove = preApprove, route = route)
    }
    private fun reloadProfiles() {
        readers.clear()
        TradePrefetch.clear()
        synchronized(analyses) { analyses.clear() }
        stateInternal.value = stateInternal.value.copy(chains = storage.chains(), notice = "配置已保存")
    }
    private fun <T> work(action: suspend () -> T, done: (T) -> Unit) {
        if (stateInternal.value.busy) return
        stateInternal.value = stateInternal.value.copy(busy = true, notice = null)
        viewModelScope.launch {
            try { done(withContext(Dispatchers.IO) { action() }) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                val message = if (e is IllegalArgumentException || e is IllegalStateException || e is IOException) e.message else null
                stateInternal.value = stateInternal.value.copy(notice = message?.replace(Regex("https?://\\S+"), "[RPC]")?.take(170) ?: "交易请求失败")
            } finally {
                stateInternal.value = stateInternal.value.copy(busy = false, orders = runCatching { storage.all() }.getOrDefault(stateInternal.value.orders))
            }
        }
    }
    private companion object {
        val inventoryWorkers = java.util.concurrent.Executors.newFixedThreadPool(4)
        val explorers = mapOf(1L to "eth.blockscout.com", 8453L to "base.blockscout.com", 42161L to "arbitrum.blockscout.com",
            999L to "www.hyperscan.com", 4663L to "robinhoodchain.blockscout.com", 5042L to "explorer.arc.io")
    }
}
