package dev.chanooh.alert.trade

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigDecimal
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale

data class BtcAlkaneEdict(
    val id: String,
    val label: String,
    val amount: String,
    val output: Int
)

data class BtcProtostoneStep(
    val index: Int,
    val protocolTag: String,
    val pointer: Int?,
    val refund: Int?,
    val contract: String,
    val opcode: String,
    val action: String,
    val tokenId: String,
    val path: List<String>,
    val amountIn: String?,
    val minOut: String?,
    val deadline: String?,
    val summary: String,
    val edicts: List<BtcAlkaneEdict>
)

data class BtcRuneMint(
    val id: String,
    val name: String,
    val symbol: String,
    val defaultAmount: String?
)

data class BtcRuneEtching(
    val name: String,
    val symbol: String,
    val terms: Boolean,
    val divisibility: Int,
    val premine: String?,
    val cap: String?,
    val amount: String?
)

data class BtcRuneEdict(
    val id: String,
    val name: String,
    val symbol: String,
    val amount: String,
    val output: Int
)

data class BtcRunestoneInfo(
    val action: String,
    val cenotaph: Boolean,
    val mint: BtcRuneMint?,
    val etching: BtcRuneEtching?,
    val edicts: List<BtcRuneEdict>
)

data class BtcOrdinalsInfo(
    val contentType: String,
    val bodyLength: Int,
    val encoding: String?,
    val parent: String?,
    val delegate: String?,
    val metaprotocol: String?,
    val imageWidth: Int?,
    val imageHeight: Int?,
    val imageBytes: ByteArray?,
    val textPreview: String?,
    val jsonKind: String?,
    val pointer: Long? = null
)

data class BtcTransferredAsset(
    val assetType: String, // "ordinals", "alkanes", "runes"
    val inscriptionId: String?,
    val originTxid: String,
    val originBlockHeight: Long?,
    val hops: Int,
    val voutIndex: Int,
    val recipient: String,
    val sats: Long,
    val summary: String,
    val ordinals: BtcOrdinalsInfo?
)

data class BtcOpReturnNote(
    val protocol: String,
    val summary: String,
    val rawHex: String
)

data class BtcUtxoRow(
    val index: Int,
    val address: String,
    val scriptType: String,
    val sats: Long,
    val btcText: String,
    val tags: List<String>
)

data class BtcLineageItem(
    val relation: String, // "parent-commit" or "child-reveal"
    val txid: String,
    val vout: Int?,
    val confirmed: Boolean,
    val blockHeight: Long?,
    val summary: String
)

data class BtcWalletStats(
    val address: String,
    val confirmedBtc: String,
    val mempoolDeltaBtc: String,
    val txCount: Int,
    val fundedCount: Int
)

data class BtcInspection(
    val txid: String,
    val mirror: String,
    val confirmed: Boolean,
    val blockHeight: Long?,
    val blockTime: Long?,
    val feeSats: Long,
    val vsize: Double,
    val feeRateSatVb: Double,
    val totalInSats: Long,
    val totalOutSats: Long,
    val rbf: Boolean,
    val protocols: List<String>,
    val protostones: List<BtcProtostoneStep>,
    val runestone: BtcRunestoneInfo?,
    val ordinals: List<BtcOrdinalsInfo>,
    val otherOpReturns: List<BtcOpReturnNote>,
    val inputs: List<BtcUtxoRow>,
    val outputs: List<BtcUtxoRow>,
    val lineage: List<BtcLineageItem>,
    val actorStats: BtcWalletStats?,
    val transferredAssets: List<BtcTransferredAsset> = emptyList(),
    val actionHeadline: String = ""
)

/**
 * Pure-Kotlin local BTC forensic inspector mirroring Mac TradeRuntime/btc-runtime.mjs.
 * Queries public Esplora mirrors directly from the device (zero server load) with failover.
 */
object BtcForensicInspector {
    private const val ORD_DROPZ_FEE = "33htoblb5xghkohbycr7kzp7hy57znrcjw"
    private const val ALKANES_FUN_VAULT = "bc1p5lushqjk7kxpqa87ppwn0dealucyqa6t40ppdkhpqm3grcpqvw9s3wdsx7"
    private const val SATFLOW_FEE = "bc1q5g6q4e5c8f3x6k2e7p2m8z0n6j4q2l3s7x5r9y"

    private val ESPLORA_MIRRORS = listOf(
        "mempool.space" to "https://mempool.space/api",
        "blockstream.info" to "https://blockstream.info/api",
        "btcscan.org" to "https://btcscan.org/api",
        "bullbitcoin" to "https://mempool.bullbitcoin.com/api",
        "mempool.ninja" to "https://mempool.ninja/api"
    )

    private val KNOWN_ALKANES = mapOf(
        "32:0" to "frBTC (32:0)",
        "2:98931" to "MAGA (2:98931)"
    )

    private val KNOWN_RUNES = mapOf(
        "1:0" to Triple("UNCOMMON•GOODS", "⧉", "1"),
        "840000:1" to Triple("Z•Z•Z•Z•Z•FEHU•Z•Z•Z•Z•Z", "ᚠ", null),
        "840000:3" to Triple("DOG•GO•TO•THE•MOON", "🐕", null),
        "840000:22" to Triple("BILLION•DOLLAR•CAT", "🐱", null),
        "840000:28" to Triple("PUPS•WORLD•PEACE", "🐕", null),
        "840000:45" to Triple("LOBO•THE•WOLF•PUP", "🐺", null),
        "840000:94" to Triple("SATOSHI•NAKAMOTO", "丰", null),
        "840000:846" to Triple("RSIC•GENESIS•RUNE", "⧈", null)
    )

    private val U128_MAX = BigInteger.ONE.shiftLeft(128).subtract(BigInteger.ONE)

    @Throws(IOException::class)
    fun inspect(txidRaw: String, actorAddressRaw: String = ""): BtcInspection {
        val txid = txidRaw.trim().lowercase(Locale.ROOT)
        if (!txid.matches(Regex("[0-9a-f]{64}"))) {
            throw IOException("无效的 BTC 交易哈希")
        }
        val (mirrorName, txBody) = fetchFirstOk("/tx/$txid")
        val tx = JSONObject(txBody)
        val actor = actorAddressRaw.trim()
        val inspection = parseTxJson(tx, mirrorName, actor)

        // Live Commit <-> Reveal lineage enrichment (best-effort, non-fatal)
        val lineage = ArrayList<BtcLineageItem>()
        try {
            if (inspection.ordinals.isNotEmpty()) {
                val vins = tx.optJSONArray("vin")
                val parentTxid = vins?.optJSONObject(0)?.optString("txid").orEmpty().lowercase(Locale.ROOT)
                val parentVout = vins?.optJSONObject(0)?.optInt("vout", -1)?.takeIf { it >= 0 }
                if (parentTxid.matches(Regex("[0-9a-f]{64}"))) {
                    val parentRaw = runCatching { fetchFirstOk("/tx/$parentTxid").second }.getOrNull()
                    if (parentRaw != null) {
                        val pTx = JSONObject(parentRaw)
                        val pStatus = pTx.optJSONObject("status")
                        val pConfirmed = pStatus?.optBoolean("confirmed", false) == true
                        val pHeight = pStatus?.optLong("block_height", 0L)?.takeIf { pConfirmed && it > 0L }
                        val pVoutCount = pTx.optJSONArray("vout")?.length() ?: 0
                        val pP2trCount = (0 until pVoutCount).count {
                            pTx.optJSONArray("vout").optJSONObject(it)?.optString("scriptpubkey_type") == "v1_p2tr"
                        }
                        lineage.add(
                            BtcLineageItem(
                                relation = "parent-commit",
                                txid = parentTxid,
                                vout = parentVout,
                                confirmed = pConfirmed,
                                blockHeight = pHeight,
                                summary = if (pP2trCount >= 5) "父 Commit 拆分交易（含 $pP2trCount 个 P2TR 输出）" else "父 Commit 交易（$pVoutCount 输出）"
                            )
                        )
                    }
                }
            } else {
                // Check if any P2TR output is spent by a Reveal tx
                val p2trVouts = inspection.outputs.filter { it.scriptType == "v1_p2tr" && !it.tags.contains("找零") }.take(6)
                if (p2trVouts.isNotEmpty()) {
                    val outspendsRaw = runCatching { fetchFirstOk("/tx/$txid/outspends").second }.getOrNull()
                    if (outspendsRaw != null) {
                        val arr = JSONArray(outspendsRaw)
                        val seenReveals = HashSet<String>()
                        for (row in p2trVouts) {
                            val sp = arr.optJSONObject(row.index) ?: continue
                            if (sp.optBoolean("spent", false)) {
                                val childTxid = sp.optString("txid").lowercase(Locale.ROOT)
                                if (childTxid.matches(Regex("[0-9a-f]{64}")) && seenReveals.add(childTxid)) {
                                    val childRaw = runCatching { fetchFirstOk("/tx/$childTxid").second }.getOrNull()
                                    var summary = "子花费交易"
                                    var confirmed = false
                                    var height: Long? = null
                                    if (childRaw != null) {
                                        val cTx = JSONObject(childRaw)
                                        val cParsed = parseTxJson(cTx, mirrorName, actor)
                                        confirmed = cParsed.confirmed
                                        height = cParsed.blockHeight
                                        val ord = cParsed.ordinals.firstOrNull()
                                        summary = when {
                                            ord != null -> "Reveal 铭文 · ${ord.contentType}${if (ord.imageWidth != null) " (${ord.imageWidth}×${ord.imageHeight})" else ""}"
                                            cParsed.protocols.isNotEmpty() -> "子交易 · ${cParsed.protocols.joinToString(" + ")}"
                                            else -> "子花费交易 (${formatSatsBtc(cParsed.feeSats)} BTC fee)"
                                        }
                                    }
                                    lineage.add(
                                        BtcLineageItem(
                                            relation = "child-reveal",
                                            txid = childTxid,
                                            vout = row.index,
                                            confirmed = confirmed,
                                            blockHeight = height,
                                            summary = summary
                                        )
                                    )
                                    if (lineage.size >= 3) break
                                }
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // Best-effort enrichment
        }

        // Live actor wallet stats (best-effort)
        val actorTarget = actor.ifBlank { inspection.inputs.firstOrNull()?.address.orEmpty() }
        val stats = if (actorTarget.isNotBlank()) {
            runCatching {
                val raw = fetchFirstOk("/address/$actorTarget").second
                val obj = JSONObject(raw)
                val cs = obj.optJSONObject("chain_stats")
                val ms = obj.optJSONObject("mempool_stats")
                val confBal = (cs?.optLong("funded_txo_sum", 0L) ?: 0L) - (cs?.optLong("spent_txo_sum", 0L) ?: 0L)
                val memBal = (ms?.optLong("funded_txo_sum", 0L) ?: 0L) - (ms?.optLong("spent_txo_sum", 0L) ?: 0L)
                BtcWalletStats(
                    address = actorTarget,
                    confirmedBtc = formatSatsBtc(confBal),
                    mempoolDeltaBtc = if (memBal == 0L) "0" else (if (memBal > 0) "+" else "-") + formatSatsBtc(kotlin.math.abs(memBal)),
                    txCount = (cs?.optInt("tx_count", 0) ?: 0) + (ms?.optInt("tx_count", 0) ?: 0),
                    fundedCount = (cs?.optInt("funded_txo_count", 0) ?: 0) - (cs?.optInt("spent_txo_count", 0) ?: 0)
                )
            }.getOrNull()
        } else null

        // Ordinal Theory FIFO multi-hop provenance tracer for transferred/purchased inscriptions (non-Mint!)
        val transferredAssets = if (inspection.ordinals.isEmpty() && inspection.protostones.isEmpty() && inspection.runestone == null) {
            runCatching {
                traceTransferredAssets(tx, maxHops = 8) { prevTxid ->
                    runCatching { JSONObject(fetchFirstOk("/tx/$prevTxid").second) }.getOrNull()
                }
            }.getOrDefault(emptyList())
        } else emptyList()

        val headline = buildActionHeadline(inspection, transferredAssets)
        return inspection.copy(
            lineage = lineage,
            actorStats = stats,
            transferredAssets = transferredAssets,
            actionHeadline = headline
        )
    }

    internal fun buildActionHeadline(
        inspection: BtcInspection,
        transferredAssets: List<BtcTransferredAsset> = inspection.transferredAssets
    ): String {
        val uniqueInAddrs = inspection.inputs.map { it.address.lowercase(Locale.ROOT) }.filter { it.isNotBlank() && !it.startsWith("(") }.distinct()
        return when {
            inspection.protostones.isNotEmpty() -> inspection.protostones.map { it.summary }.filter { it.isNotBlank() }.joinToString(" → ")
            inspection.runestone != null -> {
                val rs = inspection.runestone
                when {
                    rs.cenotaph -> "Runes Cenotaph（异常符文，已失效）"
                    rs.etching != null -> "Runes 蚀刻新符文 ${rs.etching.name}"
                    rs.mint != null -> "Runes Mint ${rs.mint.name} (${rs.mint.id})"
                    rs.edicts.isNotEmpty() -> "Runes 转账 ${rs.edicts.first().name} ×${rs.edicts.first().amount}"
                    else -> "Runes 符文交易"
                }
            }
            inspection.ordinals.isNotEmpty() -> {
                val ord = inspection.ordinals.first()
                val sizeStr = if (ord.imageWidth != null && ord.imageHeight != null) " (${ord.imageWidth}×${ord.imageHeight})" else ""
                "Ordinals 铭刻 (Mint/Reveal) · ${ord.jsonKind ?: ord.contentType.substringBefore(';')}$sizeStr"
            }
            transferredAssets.isNotEmpty() -> {
                val first = transferredAssets.first()
                val prefix = if (uniqueInAddrs.size >= 2) "PSBT 市场成交（非 Mint）" else "已铭刻资产转移/交付（非 Mint）"
                "$prefix · ${first.summary}"
            }
            inspection.otherOpReturns.isNotEmpty() -> "${inspection.otherOpReturns.first().protocol} · ${inspection.otherOpReturns.first().summary}"
            uniqueInAddrs.size >= 2 -> "PSBT 多方交易（非 Mint）"
            else -> "BTC 链上交易"
        }
    }

    /**
     * Ordinal Theory FIFO backward sat-offset tracer (pure Esplora, zero paid indexers).
     * Walks spent dust/postage UTXOs (330..10,000 sats) up to maxHops back to their Reveal tx,
     * matching exact envelope pointer offsets in multi-inscription batches!
     */
    internal fun traceTransferredAssets(
        tx: JSONObject,
        maxHops: Int = 8,
        fetchTx: (String) -> JSONObject?
    ): List<BtcTransferredAsset> {
        val txid = tx.optString("txid").lowercase(Locale.ROOT)
        val vins = tx.optJSONArray("vin") ?: return emptyList()
        val vouts = tx.optJSONArray("vout") ?: return emptyList()

        data class Candidate(val startTxid: String, val startVout: Int, val currentVout: Int, val recipient: String, val sats: Long)
        val candidates = ArrayList<Candidate>()
        var cumIn = 0L
        for (vi in 0 until vins.length()) {
            val vin = vins.optJSONObject(vi) ?: continue
            val prev = vin.optJSONObject("prevout")
            val vVal = prev?.optLong("value", 0L) ?: 0L
            val sType = prev?.optString("scriptpubkey_type").orEmpty()
            val prevTxid = vin.optString("txid").lowercase(Locale.ROOT)
            val prevVout = vin.optInt("vout", 0)
            if (candidates.size < 2 && prevTxid.matches(Regex("[0-9a-f]{64}")) &&
                vVal in 330L..10_000L && sType in setOf("v1_p2tr", "v0_p2wsh", "v0_p2wpkh")
            ) {
                var outCum = 0L
                var outIdx = -1
                for (oi in 0 until vouts.length()) {
                    val ov = vouts.optJSONObject(oi)?.optLong("value", 0L) ?: 0L
                    if (cumIn >= outCum && cumIn < outCum + ov) {
                        outIdx = oi
                        break
                    }
                    outCum += ov
                }
                val resolvedOut = if (outIdx >= 0) outIdx else 0
                val outObj = vouts.optJSONObject(resolvedOut)
                candidates.add(
                    Candidate(
                        startTxid = prevTxid,
                        startVout = prevVout,
                        currentVout = resolvedOut,
                        recipient = outObj?.optString("scriptpubkey_address").orEmpty(),
                        sats = outObj?.optLong("value", vVal) ?: vVal
                    )
                )
            }
            cumIn += vVal
        }
        if (candidates.isEmpty()) return emptyList()

        val results = ArrayList<BtcTransferredAsset>()
        val seenOrigin = HashSet<String>()
        for (cand in candidates) {
            var curTxid = cand.startTxid
            var curVout = cand.startVout
            var satOffset = 0L
            val visited = hashSetOf(txid)

            for (hop in 1..maxHops) {
                if (!curTxid.matches(Regex("[0-9a-f]{64}")) || !visited.add(curTxid)) break
                val anc = fetchTx(curTxid) ?: break
                val ancVouts = anc.optJSONArray("vout") ?: break
                val ancVins = anc.optJSONArray("vin") ?: break
                val ancParsed = parseTxJson(anc, "trace", "")

                var outOffset = satOffset
                for (oi in 0 until minOf(curVout, ancVouts.length())) {
                    outOffset += ancVouts.optJSONObject(oi)?.optLong("value", 0L) ?: 0L
                }

                // 1. Ancestor is an Ordinals Reveal! Match exact envelope by pointer sat-offset.
                if (ancParsed.ordinals.isNotEmpty()) {
                    var matchedIdx = ancParsed.ordinals.indexOfFirst { ins ->
                        val ptr = ins.pointer ?: if (ancParsed.ordinals.indexOf(ins) == 0) 0L else null
                        ptr == outOffset
                    }
                    if (matchedIdx < 0) {
                        matchedIdx = if (ancParsed.ordinals.size == 1) 0 else minOf(curVout, ancParsed.ordinals.lastIndex)
                    }
                    val matched = ancParsed.ordinals[matchedIdx]
                    val insId = "${curTxid}i$matchedIdx"
                    if (seenOrigin.add(insId)) {
                        val ctShort = matched.contentType.substringBefore(';').trim()
                        val dimStr = if (matched.imageWidth != null && matched.imageHeight != null) " (${matched.imageWidth}×${matched.imageHeight})" else ""
                        val txtStr = if (matched.imageBytes == null && !matched.textPreview.isNullOrBlank()) " · ${matched.textPreview.take(48)}" else ""
                        val summary = matched.jsonKind ?: "$ctShort$dimStr$txtStr"
                        results.add(
                            BtcTransferredAsset(
                                assetType = "ordinals",
                                inscriptionId = insId,
                                originTxid = curTxid,
                                originBlockHeight = ancParsed.blockHeight,
                                hops = hop,
                                voutIndex = cand.currentVout,
                                recipient = cand.recipient,
                                sats = cand.sats,
                                summary = summary,
                                ordinals = matched
                            )
                        )
                    }
                    break
                }

                // 2. Hop 1..2 ancestor carried Alkanes / Runes OP_RETURN
                if (hop <= 2) {
                    if (ancParsed.protostones.isNotEmpty()) {
                        results.add(
                            BtcTransferredAsset(
                                assetType = "alkanes",
                                inscriptionId = null,
                                originTxid = curTxid,
                                originBlockHeight = ancParsed.blockHeight,
                                hops = hop,
                                voutIndex = cand.currentVout,
                                recipient = cand.recipient,
                                sats = cand.sats,
                                summary = ancParsed.protostones.joinToString(" → ") { it.summary }.ifBlank { "Alkanes 资产" },
                                ordinals = null
                            )
                        )
                        break
                    }
                    val rs = ancParsed.runestone
                    if (rs != null && !rs.cenotaph) {
                        val rsSummary = when {
                            rs.mint != null -> "Mint ${rs.mint.name} (${rs.mint.id})"
                            rs.etching != null -> "Etch ${rs.etching.name}"
                            rs.edicts.isNotEmpty() -> "Runes ${rs.edicts.first().name} ×${rs.edicts.first().amount}"
                            else -> "Runes 资产"
                        }
                        results.add(
                            BtcTransferredAsset(
                                assetType = "runes",
                                inscriptionId = null,
                                originTxid = curTxid,
                                originBlockHeight = ancParsed.blockHeight,
                                hops = hop,
                                voutIndex = cand.currentVout,
                                recipient = cand.recipient,
                                sats = cand.sats,
                                summary = rsSummary,
                                ordinals = null
                            )
                        )
                        break
                    }
                }

                // 3. Step backward via Ordinal Theory FIFO input mapping
                var inCum = 0L
                var stepped = false
                for (vi in 0 until ancVins.length()) {
                    val pv = ancVins.optJSONObject(vi) ?: continue
                    val pval = pv.optJSONObject("prevout")?.optLong("value", 0L) ?: 0L
                    if (outOffset >= inCum && outOffset < inCum + pval) {
                        satOffset = outOffset - inCum
                        curTxid = pv.optString("txid").lowercase(Locale.ROOT)
                        curVout = pv.optInt("vout", 0)
                        stepped = true
                        break
                    }
                    inCum += pval
                }
                if (!stepped) break
            }
        }
        return results
    }

    internal fun parseTxJson(tx: JSONObject, mirrorName: String, actorAddress: String = ""): BtcInspection {
        val txid = tx.optString("txid").lowercase(Locale.ROOT)
        val status = tx.optJSONObject("status")
        val confirmed = status?.optBoolean("confirmed", false) == true
        val blockHeight = status?.optLong("block_height", 0L)?.takeIf { confirmed && it > 0L }
        val blockTime = status?.optLong("block_time", 0L)?.takeIf { confirmed && it > 0L }
        val feeSats = tx.optLong("fee", 0L)
        val weight = tx.optLong("weight", tx.optLong("size", 0L) * 4L)
        val vsize = if (weight > 0L) weight / 4.0 else 0.0
        val feeRate = if (vsize > 0.0) kotlin.math.round((feeSats / vsize) * 100.0) / 100.0 else 0.0

        val actorLower = actorAddress.lowercase(Locale.ROOT)
        val vins = tx.optJSONArray("vin") ?: JSONArray()
        val vouts = tx.optJSONArray("vout") ?: JSONArray()

        val inputAddrs = HashSet<String>()
        val inputs = ArrayList<BtcUtxoRow>()
        val ordinals = ArrayList<BtcOrdinalsInfo>()
        var totalIn = 0L
        var rbf = false

        for (i in 0 until vins.length()) {
            val vin = vins.optJSONObject(i) ?: continue
            val seq = vin.optLong("sequence", 0xffffffffL)
            if (seq < 0xfffffffeL) rbf = true
            val prev = vin.optJSONObject("prevout")
            val addr = prev?.optString("scriptpubkey_address").orEmpty()
            val sType = prev?.optString("scriptpubkey_type").orEmpty()
            val sats = prev?.optLong("value", 0L) ?: 0L
            totalIn += sats
            if (addr.isNotEmpty()) inputAddrs.add(addr.lowercase(Locale.ROOT))
            val tags = buildList {
                if (actorLower.isNotEmpty() && addr.equals(actorLower, ignoreCase = true)) add("监控钱包")
                if (sats in 1L..600L) add("邮资 $sats sats")
            }
            inputs.add(BtcUtxoRow(i, addr.ifEmpty { "(coinbase/未知)" }, sType, sats, formatSatsBtc(sats), tags))

            val witness = vin.optJSONArray("witness")
            if (witness != null) {
                for (w in 0 until witness.length()) {
                    val hex = witness.optString(w)
                    if (hex.length >= 24 && hex.contains("0063036f7264", ignoreCase = true)) {
                        ordinals.addAll(parseOrdinalsEnvelopes(hex))
                    }
                }
            }
        }

        val outputs = ArrayList<BtcUtxoRow>()
        val protostones = ArrayList<BtcProtostoneStep>()
        var runestone: BtcRunestoneInfo? = null
        val otherOps = ArrayList<BtcOpReturnNote>()
        var totalOut = 0L

        for (i in 0 until vouts.length()) {
            val vout = vouts.optJSONObject(i) ?: continue
            val addr = vout.optString("scriptpubkey_address").orEmpty()
            val sType = vout.optString("scriptpubkey_type").orEmpty()
            val sats = vout.optLong("value", 0L)
            totalOut += sats
            val hex = vout.optString("scriptpubkey").lowercase(Locale.ROOT)
            val addrLower = addr.lowercase(Locale.ROOT)
            val tags = buildList {
                if (sType == "op_return" || hex.startsWith("6a")) add("OP_RETURN")
                if (actorLower.isNotEmpty() && addrLower == actorLower) add("监控钱包")
                else if (addrLower.isNotEmpty() && addrLower in inputAddrs) add("找零")
                if (addrLower == ORD_DROPZ_FEE) add("Ord Dropz 平台费")
                if (addrLower == ALKANES_FUN_VAULT) add(if (sats >= 10_000L) "alkanes.fun 金库付款" else "frBTC/Alkanes 金库邮资")
                if (addrLower == SATFLOW_FEE) add("SATFLOW 手续费")
                if (sats in 1L..600L && sType != "op_return") add("邮资 $sats sats")
            }
            outputs.add(
                BtcUtxoRow(
                    index = i,
                    address = if (sType == "op_return" || hex.startsWith("6a")) "OP_RETURN" else addr.ifEmpty { sType },
                    scriptType = sType,
                    sats = sats,
                    btcText = formatSatsBtc(sats),
                    tags = tags
                )
            )

            if (sType == "op_return" || hex.startsWith("6a")) {
                if (hex.startsWith("6a5d")) {
                    val ps = decodeProtostones(hex)
                    if (ps.isNotEmpty()) protostones.addAll(ps)
                    val rs = decodeRunestone(hex)
                    if (rs != null && (rs.cenotaph || rs.mint != null || rs.etching != null || rs.edicts.isNotEmpty())) {
                        runestone = rs
                    }
                } else {
                    decodeOtherOpReturn(hex)?.let { otherOps.add(it) }
                }
            }
        }

        val protocols = LinkedHashSet<String>()
        if (protostones.isNotEmpty()) protocols.add("Alkanes")
        if (runestone != null) {
            protocols.add(if (runestone.cenotaph) "Runes (Cenotaph)" else "Runes")
        }
        if (ordinals.isNotEmpty()) {
            val jsonKind = ordinals.firstNotNullOfOrNull { it.jsonKind }
            protocols.add(jsonKind ?: "Ordinals")
        }
        otherOps.forEach { protocols.add(it.protocol) }
        if (outputs.any { it.address.equals(ORD_DROPZ_FEE, ignoreCase = true) }) protocols.add("Ord Dropz")
        if (protocols.isEmpty()) protocols.add("BTC")

        return BtcInspection(
            txid = txid,
            mirror = mirrorName,
            confirmed = confirmed,
            blockHeight = blockHeight,
            blockTime = blockTime,
            feeSats = feeSats,
            vsize = vsize,
            feeRateSatVb = feeRate,
            totalInSats = totalIn,
            totalOutSats = totalOut,
            rbf = rbf,
            protocols = protocols.toList(),
            protostones = protostones,
            runestone = runestone,
            ordinals = ordinals,
            otherOpReturns = otherOps,
            inputs = inputs,
            outputs = outputs,
            lineage = emptyList(),
            actorStats = null
        )
    }

    // =========================================================================
    // Low-level Bitcoin Script, LEB128, Runestone, Protostone & Ordinals codecs
    // =========================================================================

    internal fun decodeRuneName(num: BigInteger, spacers: BigInteger = BigInteger.ZERO): String {
        if (num.signum() < 0) return ""
        val chars = StringBuilder()
        var x = num.add(BigInteger.ONE)
        val twentySix = BigInteger.valueOf(26)
        while (x.signum() > 0) {
            val dec = x.subtract(BigInteger.ONE)
            val divRem = dec.divideAndRemainder(twentySix)
            chars.append(('A'.code + divRem[1].toInt()).toChar())
            x = divRem[0]
        }
        chars.reverse()
        if (spacers.signum() <= 0) return chars.toString()
        val out = StringBuilder()
        for (i in 0 until chars.length) {
            out.append(chars[i])
            if (i < chars.length - 1 && spacers.testBit(i)) out.append('•')
        }
        return out.toString()
    }

    internal fun decodeRunestone(opReturnHex: String): BtcRunestoneInfo? {
        val hex = opReturnHex.trim().lowercase(Locale.ROOT)
        if (!hex.startsWith("6a5d")) return null
        if (hex.length % 2 != 0) return BtcRunestoneInfo("cenotaph", true, null, null, emptyList())
        val buf = hexToBytes(hex)
        val payload = readStrictRunestonePayload(buf, 2)
            ?: return BtcRunestoneInfo("cenotaph", true, null, null, emptyList())
        if (payload.isEmpty()) return BtcRunestoneInfo("empty", false, null, null, emptyList())
        val (ints, malformed) = decodeLeb128Strict(payload)
        if (malformed) return BtcRunestoneInfo("cenotaph", true, null, null, emptyList())

        val fields = LinkedHashMap<BigInteger, MutableList<BigInteger>>()
        var i = 0
        while (i < ints.size) {
            val tag = ints[i++]
            if (tag == BigInteger.ZERO) break
            if (i >= ints.size) return BtcRunestoneInfo("cenotaph", true, null, null, emptyList())
            val v = ints[i++]
            fields.getOrPut(tag) { ArrayList() }.add(v)
        }
        if ((ints.size - i) % 4 != 0) {
            return BtcRunestoneInfo("cenotaph", true, null, null, emptyList())
        }
        val edicts = ArrayList<BtcRuneEdict>()
        var cb = BigInteger.ZERO
        var ct = BigInteger.ZERO
        while (i + 3 < ints.size) {
            val db = ints[i++]
            val dt = ints[i++]
            val amt = ints[i++]
            val out = ints[i++]
            if (db == BigInteger.ZERO) {
                ct = ct.add(dt)
            } else {
                cb = cb.add(db)
                ct = dt
            }
            val id = "$cb:$ct"
            val known = KNOWN_RUNES[id]
            edicts.add(BtcRuneEdict(id, known?.first ?: "Rune $id", known?.second.orEmpty(), amt.toString(), out.toInt()))
        }

        val mintVals = fields[BigInteger.valueOf(20)]
        val mint = if (mintVals != null && mintVals.size >= 2) {
            val id = "${mintVals[0]}:${mintVals[1]}"
            val known = KNOWN_RUNES[id]
            BtcRuneMint(id, known?.first ?: "Rune $id", known?.second.orEmpty(), known?.third)
        } else null

        val flags = fields[BigInteger.valueOf(2)]?.firstOrNull() ?: BigInteger.ZERO
        val etching = if (flags.testBit(0)) {
            val runeInt = fields[BigInteger.valueOf(4)]?.firstOrNull()
            val spacers = fields[BigInteger.valueOf(3)]?.firstOrNull() ?: BigInteger.ZERO
            val symCode = fields[BigInteger.valueOf(5)]?.firstOrNull()
            val symbol = if (symCode != null && symCode > BigInteger.ZERO && symCode <= BigInteger.valueOf(0x10ffff)) {
                runCatching { String(Character.toChars(symCode.toInt())) }.getOrDefault("")
            } else ""
            // Runes specification: tag 6 = Premine, tag 8 = Cap, tag 10 = Amount
            BtcRuneEtching(
                name = runeInt?.let { decodeRuneName(it, spacers) } ?: "(unnamed)",
                symbol = symbol,
                terms = flags.testBit(1),
                divisibility = fields[BigInteger.ONE]?.firstOrNull()?.toInt() ?: 0,
                premine = fields[BigInteger.valueOf(6)]?.firstOrNull()?.toString(),
                cap = fields[BigInteger.valueOf(8)]?.firstOrNull()?.toString(),
                amount = fields[BigInteger.valueOf(10)]?.firstOrNull()?.toString()
            )
        } else null

        // Pure Protostone carrier (only tag 16383, no Rune mint/etch/edicts)
        if (mint == null && etching == null && edicts.isEmpty() && fields.containsKey(BigInteger.valueOf(16383))) {
            return null
        }
        val action = when {
            etching != null -> "etch"
            mint != null -> "mint"
            edicts.isNotEmpty() -> "transfer"
            else -> "unknown"
        }
        return BtcRunestoneInfo(action, false, mint, etching, edicts)
    }

    internal fun decodeProtostones(opReturnHex: String): List<BtcProtostoneStep> {
        val hex = opReturnHex.trim().lowercase(Locale.ROOT)
        if (!hex.startsWith("6a5d") || hex.length % 2 != 0) return emptyList()
        val buf = hexToBytes(hex)
        val payload = readStrictRunestonePayload(buf, 2) ?: return emptyList()
        if (payload.isEmpty()) return emptyList()
        val ints = decodeLeb128Strict(payload).first
        val protoChunks = ArrayList<BigInteger>()
        var i = 0
        while (i < ints.size) {
            val tag = ints[i++]
            if (tag == BigInteger.ZERO) break
            if (i >= ints.size) break
            val v = ints[i++]
            if (tag == BigInteger.valueOf(16383)) protoChunks.add(v)
        }
        if (protoChunks.isEmpty()) return emptyList()

        val pInts = decodeLeb128Strict(unpack15ByteChunks(protoChunks)).first
        val steps = ArrayList<BtcProtostoneStep>()
        var p = 0
        var carriedEdicts = emptyList<BtcAlkaneEdict>()
        var idx = 0
        while (p + 1 < pInts.size) {
            val protocolTag = pInts[p++]
            val len = pInts[p++].toInt()
            if (len < 0 || p + len > pInts.size) break
            val body = pInts.subList(p, p + len)
            p += len

            var pointer: Int? = null
            var refund: Int? = null
            val msgChunks = ArrayList<BigInteger>()
            val edicts = ArrayList<BtcAlkaneEdict>()
            var j = 0
            while (j < body.size) {
                val ft = body[j++]
                if (ft == BigInteger.ZERO) {
                    var cb = BigInteger.ZERO
                    var ct = BigInteger.ZERO
                    while (j + 3 < body.size) {
                        val db = body[j++]
                        val dt = body[j++]
                        val amt = body[j++]
                        val out = body[j++]
                        if (db == BigInteger.ZERO) ct = ct.add(dt) else { cb = cb.add(db); ct = dt }
                        val id = "$cb:$ct"
                        edicts.add(BtcAlkaneEdict(id, formatAlkaneId(id), formatUnits8(amt), out.toInt()))
                    }
                    break
                }
                if (j >= body.size) break
                val fv = body[j++]
                when (ft.toLong()) {
                    91L -> pointer = fv.toInt()
                    93L -> refund = fv.toInt()
                    81L -> msgChunks.add(fv)
                }
            }
            val cellpack = if (msgChunks.isNotEmpty()) decodeLeb128Strict(unpack15ByteChunks(msgChunks)).first else emptyList()
            val effectiveEdicts = if (edicts.isNotEmpty()) edicts else carriedEdicts
            if (edicts.isNotEmpty() && cellpack.isEmpty()) carriedEdicts = edicts
            val step = interpretCellpack(idx++, protocolTag.toString(), pointer, refund, cellpack, effectiveEdicts, edicts)
            steps.add(step)
        }
        return steps
    }

    private fun interpretCellpack(
        index: Int,
        protocolTag: String,
        pointer: Int?,
        refund: Int?,
        cellpack: List<BigInteger>,
        effectiveEdicts: List<BtcAlkaneEdict>,
        ownEdicts: List<BtcAlkaneEdict>
    ): BtcProtostoneStep {
        if (cellpack.size < 3) {
            val summary = if (ownEdicts.isNotEmpty()) {
                "转移 " + ownEdicts.joinToString(", ") { "${it.amount} ${it.label} → out#${it.output}" }
            } else "Protostone #${index + 1}"
            return BtcProtostoneStep(index, protocolTag, pointer, refund, "", "", "edict", "", emptyList(), null, null, null, summary, ownEdicts)
        }
        val tb = cellpack[0]
        val tt = cellpack[1]
        val op = cellpack[2]
        val args = cellpack.subList(3, cellpack.size)
        val contract = "$tb:$tt"
        val label = formatAlkaneId(contract)

        if (contract == "32:0") {
            if (op == BigInteger.valueOf(77)) {
                return BtcProtostoneStep(index, protocolTag, pointer, refund, contract, "77", "wrap", "32:0", emptyList(), null, null, null, "Wrap BTC → frBTC (32:0)", ownEdicts)
            }
            if (op == BigInteger.valueOf(78)) {
                return BtcProtostoneStep(index, protocolTag, pointer, refund, contract, "78", "unwrap", "32:0", emptyList(), null, null, null, "Unwrap frBTC (32:0) → BTC", ownEdicts)
            }
        }

        // AMM Router SwapExactTokensForTokens (op=13): supports both Layout B (4:65522) and Layout A (4:333052)
        if (op == BigInteger.valueOf(13) && args.size >= 5) {
            val path = ArrayList<String>()
            val amountIn: BigInteger
            val minOut: BigInteger
            val deadline: BigInteger
            val pLenB = args[0].toInt()
            if (pLenB in 2..6 && args.size >= 1 + pLenB * 2 + 3) {
                for (k in 0 until pLenB) {
                    val pb = args[1 + k * 2]
                    val pt = args[2 + k * 2]
                    path.add("$pb:$pt")
                }
                amountIn = args[1 + pLenB * 2]
                minOut = args[2 + pLenB * 2]
                deadline = args[3 + pLenB * 2]
            } else {
                amountIn = args[0]
                minOut = args[1]
                deadline = args[2]
                val pLenA = args[3].toInt()
                if (pLenA in 2..6) {
                    for (k in 0 until pLenA) {
                        val pb = args.getOrNull(4 + k * 2) ?: break
                        val pt = args.getOrNull(5 + k * 2) ?: BigInteger.ZERO
                        path.add("$pb:$pt")
                    }
                }
            }
            val pathStr = path.joinToString(" → ") { formatAlkaneId(it) }.ifEmpty { label }
            val isBuy = path.firstOrNull() == "32:0"
            val isSell = path.lastOrNull() == "32:0"
            val action = if (isBuy) "swap-buy" else if (isSell) "swap-sell" else "swap"
            val tokenId = if (isBuy) path.lastOrNull() ?: contract else path.firstOrNull() ?: contract
            val inStr = formatUnits8(amountIn)
            val minStr = formatUnits8(minOut)
            return BtcProtostoneStep(
                index, protocolTag, pointer, refund, contract, "13", action, tokenId, path,
                inStr, minStr, deadline.toString(),
                "AMM Swap $pathStr (输入 $inStr · 最低输出 $minStr · 截止 #$deadline)",
                ownEdicts
            )
        }

        if (op == BigInteger.valueOf(3)) {
            val minOut = if (args.size >= 2) args[1] else args.firstOrNull()
            val sold = effectiveEdicts.firstOrNull()
            val soldStr = if (sold != null) "${sold.amount} ${sold.label} → " else ""
            val minStr = minOut?.let { formatUnits8(it) }
            return BtcProtostoneStep(
                index, protocolTag, pointer, refund, contract, "3",
                if (sold != null) "swap-sell" else "swap",
                sold?.id ?: contract, emptyList(), sold?.amount, minStr, null,
                "Pool Swap $soldStr$label${if (minStr != null) " (最低输出 $minStr)" else ""}",
                ownEdicts
            )
        }

        if (op == BigInteger.ONE && tb == BigInteger.valueOf(2)) {
            return BtcProtostoneStep(index, protocolTag, pointer, refund, contract, "1", "buy", contract, emptyList(), null, null, null, "Buy $label", ownEdicts)
        }
        if (op == BigInteger.valueOf(2) && tb == BigInteger.valueOf(2)) {
            return BtcProtostoneStep(index, protocolTag, pointer, refund, contract, "2", "sell", contract, emptyList(), null, null, null, "Sell $label", ownEdicts)
        }
        if (op == BigInteger.valueOf(77) && tb == BigInteger.valueOf(2)) {
            return BtcProtostoneStep(index, protocolTag, pointer, refund, contract, "77", "mint", contract, emptyList(), null, null, null, "Mint $label", ownEdicts)
        }
        if (op == BigInteger.valueOf(11)) {
            return BtcProtostoneStep(index, protocolTag, pointer, refund, contract, "11", "add-liquidity", contract, emptyList(), null, null, null, "AddLiquidity $label", ownEdicts)
        }
        if (op == BigInteger.valueOf(12)) {
            return BtcProtostoneStep(index, protocolTag, pointer, refund, contract, "12", "remove-liquidity", contract, emptyList(), null, null, null, "RemoveLiquidity $label", ownEdicts)
        }
        val argNote = if (args.isNotEmpty()) "(${args.take(4).joinToString(", ")})" else ""
        return BtcProtostoneStep(index, protocolTag, pointer, refund, contract, op.toString(), "call", contract, emptyList(), null, null, null, "Call $label op=$op$argNote", ownEdicts)
    }

    internal fun parseOrdinalsEnvelopes(witnessHex: String): List<BtcOrdinalsInfo> {
        val hex = witnessHex.trim().lowercase(Locale.ROOT)
        if (hex.length % 2 != 0) return emptyList()
        val buf = hexToBytes(hex)
        val marker = byteArrayOf(0x00, 0x63, 0x03, 0x6f, 0x72, 0x64) // OP_FALSE OP_IF "ord"
        val results = ArrayList<BtcOrdinalsInfo>()
        var pos = 0
        while (pos <= buf.size - marker.size) {
            val found = indexOfBytes(buf, marker, pos)
            if (found < 0) break
            val (pushes, nextPos) = readEnvelopePushes(buf, found + marker.size)
            pos = maxOf(nextPos, found + marker.size)

            var contentType = "application/octet-stream"
            var pointer: Long? = null
            var encoding: String? = null
            var parent: String? = null
            var delegate: String? = null
            var metaprotocol: String? = null
            val bodyChunks = ArrayList<ByteArray>()
            var inBody = false
            var idx = 0
            while (idx < pushes.size) {
                val item = pushes[idx++]
                if (inBody) {
                    bodyChunks.add(item.second)
                    continue
                }
                if (item.first == 0x00 && item.second.isEmpty()) {
                    inBody = true
                    continue
                }
                val tag = if (item.first in 0x51..0x60) item.first - 0x50
                else if (item.second.size == 1) item.second[0].toInt() and 0xff
                else -1
                val value = if (idx < pushes.size) pushes[idx++].second else ByteArray(0)
                when (tag) {
                    1 -> contentType = String(value, StandardCharsets.UTF_8).trim().ifEmpty { contentType }
                    2 -> {
                        var ptr = 0L
                        for (b in 0 until minOf(value.size, 7)) {
                            ptr = ptr or ((value[b].toLong() and 0xffL) shl (b * 8))
                        }
                        pointer = ptr
                    }
                    3 -> parent = formatInscriptionId(value)
                    7 -> metaprotocol = String(value, StandardCharsets.UTF_8).trim().ifEmpty { null }
                    9 -> encoding = String(value, StandardCharsets.UTF_8).trim().ifEmpty { null }
                    11 -> delegate = formatInscriptionId(value)
                }
            }
            val body = concatBytes(bodyChunks)
            val mimeBase = contentType.substringBefore(';').trim().lowercase(Locale.ROOT)
            var imgW: Int? = null
            var imgH: Int? = null
            var imgBytes: ByteArray? = null
            if (mimeBase == "image/png" && body.size >= 24 &&
                body[0] == 0x89.toByte() && body[1] == 0x50.toByte() && body[2] == 0x4e.toByte() && body[3] == 0x47.toByte()
            ) {
                imgW = readIntBE(body, 16)
                imgH = readIntBE(body, 20)
                if (body.size <= 512 * 1024) imgBytes = body
            } else if ((mimeBase == "image/jpeg" || mimeBase == "image/webp" || mimeBase == "image/gif") && body.size in 16..(512 * 1024)) {
                imgBytes = body
            }

            var textPreview: String? = null
            var jsonKind: String? = null
            if (mimeBase.startsWith("text/") || mimeBase.contains("json") || (body.isNotEmpty() && body.size <= 4096 && imgBytes == null)) {
                val decoded = String(body, StandardCharsets.UTF_8).trim()
                if (decoded.isNotEmpty() && decoded.count { it.code < 32 && it != '\n' && it != '\r' && it != '\t' } == 0) {
                    textPreview = decoded.take(600)
                    if (decoded.startsWith("{")) {
                        runCatching {
                            val obj = JSONObject(decoded)
                            val p = obj.optString("p").lowercase(Locale.ROOT)
                            if (p == "brc-20" || p == "qbrc-20" || p == "orc-20") {
                                val op = obj.optString("op")
                                val tick = obj.optString("tick")
                                jsonKind = "${p.uppercase(Locale.ROOT)}${if (op.isNotBlank()) " $op" else ""}${if (tick.isNotBlank()) " $tick" else ""}"
                            }
                        }
                    }
                }
            }
            results.add(
                BtcOrdinalsInfo(
                    contentType = contentType,
                    bodyLength = body.size,
                    encoding = encoding,
                    parent = parent,
                    delegate = delegate,
                    metaprotocol = metaprotocol,
                    imageWidth = imgW,
                    imageHeight = imgH,
                    imageBytes = imgBytes,
                    textPreview = textPreview,
                    jsonKind = jsonKind,
                    pointer = pointer
                )
            )
        }
        return results
    }

    private fun decodeOtherOpReturn(hex: String): BtcOpReturnNote? {
        if (!hex.startsWith("6a") || hex.length < 4 || hex.length % 2 != 0) return null
        val buf = hexToBytes(hex)
        val payload = readStrictRunestonePayload(buf, 1) ?: return null
        if (payload.isEmpty()) return null
        val ascii = String(payload, StandardCharsets.UTF_8).trim()
        return when {
            ascii.startsWith("SHORD", ignoreCase = true) -> BtcOpReturnNote("SHORD", ascii.take(120), hex)
            ascii.startsWith("{") && ascii.contains("\"crc-20\"", ignoreCase = true) -> BtcOpReturnNote("CRC-20", ascii.take(160), hex)
            ascii.startsWith("SFDK") || ascii.contains("SATFLOW", ignoreCase = true) -> BtcOpReturnNote("SATFLOW", ascii.take(120), hex)
            ascii.isNotEmpty() && ascii.all { it.code in 32..126 } -> BtcOpReturnNote("OP_RETURN", ascii.take(160), hex)
            else -> BtcOpReturnNote("OP_RETURN", "${payload.size} bytes (0x${hex.drop(2).take(48)})", hex)
        }
    }

    private fun readStrictRunestonePayload(buf: ByteArray, start: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        var i = start
        while (i < buf.size) {
            val op = buf[i++].toInt() and 0xff
            when {
                op == 0x00 -> Unit
                op in 0x01..0x4b -> {
                    if (i + op > buf.size) return null
                    out.write(buf, i, op)
                    i += op
                }
                op == 0x4c -> {
                    if (i + 1 > buf.size) return null
                    val len = buf[i++].toInt() and 0xff
                    if (i + len > buf.size) return null
                    out.write(buf, i, len)
                    i += len
                }
                op == 0x4d -> {
                    if (i + 2 > buf.size) return null
                    val len = (buf[i].toInt() and 0xff) or ((buf[i + 1].toInt() and 0xff) shl 8)
                    i += 2
                    if (i + len > buf.size) return null
                    out.write(buf, i, len)
                    i += len
                }
                op == 0x4e -> {
                    if (i + 4 > buf.size) return null
                    val len = (buf[i].toInt() and 0xff) or
                        ((buf[i + 1].toInt() and 0xff) shl 8) or
                        ((buf[i + 2].toInt() and 0xff) shl 16) or
                        ((buf[i + 3].toInt() and 0xff) shl 24)
                    i += 4
                    if (len < 0 || i + len > buf.size) return null
                    out.write(buf, i, len)
                    i += len
                }
                else -> return null
            }
        }
        return out.toByteArray()
    }

    private fun readEnvelopePushes(buf: ByteArray, start: Int): Pair<List<Pair<Int, ByteArray>>, Int> {
        val items = ArrayList<Pair<Int, ByteArray>>()
        var i = start
        while (i < buf.size) {
            val op = buf[i++].toInt() and 0xff
            if (op == 0x68) break // OP_ENDIF
            when {
                op == 0x00 -> items.add(0x00 to ByteArray(0))
                op in 0x51..0x60 -> items.add(op to byteArrayOf((op - 0x50).toByte()))
                op in 0x01..0x4b -> {
                    if (i + op > buf.size) break
                    items.add(op to buf.copyOfRange(i, i + op))
                    i += op
                }
                op == 0x4c -> {
                    if (i + 1 > buf.size) break
                    val len = buf[i++].toInt() and 0xff
                    if (i + len > buf.size) break
                    items.add(op to buf.copyOfRange(i, i + len))
                    i += len
                }
                op == 0x4d -> {
                    if (i + 2 > buf.size) break
                    val len = (buf[i].toInt() and 0xff) or ((buf[i + 1].toInt() and 0xff) shl 8)
                    i += 2
                    if (i + len > buf.size) break
                    items.add(op to buf.copyOfRange(i, i + len))
                    i += len
                }
                op == 0x4e -> {
                    if (i + 4 > buf.size) break
                    val len = (buf[i].toInt() and 0xff) or
                        ((buf[i + 1].toInt() and 0xff) shl 8) or
                        ((buf[i + 2].toInt() and 0xff) shl 16) or
                        ((buf[i + 3].toInt() and 0xff) shl 24)
                    i += 4
                    if (len < 0 || i + len > buf.size) break
                    items.add(op to buf.copyOfRange(i, i + len))
                    i += len
                }
                else -> break
            }
        }
        return items to i
    }

    private fun decodeLeb128Strict(buf: ByteArray): Pair<List<BigInteger>, Boolean> {
        val ints = ArrayList<BigInteger>()
        var i = 0
        while (i < buf.size) {
            var v = BigInteger.ZERO
            var shift = 0
            var terminated = false
            while (i < buf.size) {
                val b = buf[i++].toInt() and 0xff
                if (shift > 126 || (shift == 126 && (b and 0x7f) > 3)) {
                    return ints to true
                }
                v = v.or(BigInteger.valueOf((b and 0x7f).toLong()).shiftLeft(shift))
                if ((b and 0x80) == 0) {
                    terminated = true
                    break
                }
                shift += 7
            }
            if (!terminated || v > U128_MAX) return ints to true
            ints.add(v)
        }
        return ints to false
    }

    private fun unpack15ByteChunks(chunks: List<BigInteger>): ByteArray {
        val out = ByteArrayOutputStream(chunks.size * 15)
        for ((idx, chunk) in chunks.withIndex()) {
            var v = chunk
            val block = ByteArray(15)
            var lastNonZero = -1
            for (b in 0 until 15) {
                val byteVal = v.and(BigInteger.valueOf(0xff)).toInt()
                block[b] = byteVal.toByte()
                if (byteVal != 0) lastNonZero = b
                v = v.shiftRight(8)
            }
            if (idx < chunks.size - 1) {
                out.write(block)
            } else if (lastNonZero >= 0) {
                out.write(block, 0, lastNonZero + 1)
            }
        }
        return out.toByteArray()
    }

    private fun formatAlkaneId(id: String): String = KNOWN_ALKANES[id] ?: id

    internal fun formatSatsBtc(sats: Long): String {
        val sign = if (sats < 0) "-" else ""
        val abs = kotlin.math.abs(sats)
        val whole = abs / 100_000_000L
        val frac = (abs % 100_000_000L).toString().padStart(8, '0').trimEnd('0')
        return if (frac.isEmpty()) "$sign$whole" else "$sign$whole.$frac"
    }

    internal fun formatUnits8(amount: BigInteger): String {
        val bd = BigDecimal(amount, 8).stripTrailingZeros()
        return bd.toPlainString()
    }

    private fun formatInscriptionId(raw: ByteArray): String? {
        if (raw.size < 32) return null
        val txid = raw.copyOfRange(0, 32).reversedArray().joinToString("") { "%02x".format(it) }
        var index = 0L
        for (k in 32 until minOf(raw.size, 36)) {
            index = index or ((raw[k].toLong() and 0xff) shl ((k - 32) * 8))
        }
        return "${txid}i$index"
    }

    private fun hexToBytes(hex: String): ByteArray {
        val len = hex.length / 2
        val out = ByteArray(len)
        for (i in 0 until len) {
            val hi = Character.digit(hex[i * 2], 16)
            val lo = Character.digit(hex[i * 2 + 1], 16)
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray, from: Int): Int {
        outer@ for (i in from..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun concatBytes(chunks: List<ByteArray>): ByteArray {
        val total = chunks.sumOf { it.size }
        val out = ByteArray(total)
        var pos = 0
        for (c in chunks) {
            System.arraycopy(c, 0, out, pos, c.size)
            pos += c.size
        }
        return out
    }

    private fun readIntBE(buf: ByteArray, offset: Int): Int =
        ((buf[offset].toInt() and 0xff) shl 24) or
            ((buf[offset + 1].toInt() and 0xff) shl 16) or
            ((buf[offset + 2].toInt() and 0xff) shl 8) or
            (buf[offset + 3].toInt() and 0xff)

    @Throws(IOException::class)
    private fun fetchFirstOk(path: String): Pair<String, String> {
        var lastError: Exception? = null
        for ((name, base) in ESPLORA_MIRRORS) {
            try {
                val conn = (URL("$base$path").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 6000
                    readTimeout = 8000
                    setRequestProperty("Accept", "application/json, text/plain")
                    setRequestProperty("User-Agent", "WalletMonitor/1.6")
                }
                try {
                    val code = conn.responseCode
                    if (code == 200) {
                        val body = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                        return name to body
                    }
                    lastError = IOException("$name HTTP $code")
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw IOException("所有 BTC 节点均查询失败: ${lastError?.message ?: "unknown"}", lastError)
    }
}
