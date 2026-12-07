package dev.chanooh.alert.trade

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger
import dev.chanooh.alert.trade.EvmAbi.*

internal class TradeCatalog(json: String) {
    private data class Entry(val signature: String, val types: List<String>, val names: List<Set<String>>)
    private val catalog = JSONObject(json).getJSONArray("entries").objects()
    private val signatures = (catalog.map { it.getString("signature") } + extraRecognitionSignatures)
        .distinct().groupBy { call(it).take(10) }
    private val entries: Map<String, List<Entry>> = catalog.mapNotNull { row ->
        val sig = row.getString("signature")
        if (!sig.matches(Regex("(?i)(buy|buyExactIn|buyExactInWithRecipient|buyExactNative|buyTokens|buyWithQuote|buyTokenAMAP|buyByBudget|purchaseTokenAMAP|buyEth|buyToken|purchase|buyExactETH|swapExactInput)\\((?:address|uint(?:[0-9]+)?|bool|bytes32)(?:,(?:address|uint(?:[0-9]+)?|bool|bytes32))*\\)")))
            return@mapNotNull null
        val types = sig.substringAfter('(').substringBeforeLast(')').split(',')
        if (types.any { type ->
                if (!type.startsWith("uint")) false else {
                    val suffix = type.removePrefix("uint")
                    val width = if (suffix.isEmpty()) 256 else suffix.toIntOrNull() ?: 0
                    width !in 8..256 || width % 8 != 0
                }
            }) return@mapNotNull null
        val names = row.getJSONArray("names")
        if (types.size != names.length() || types.size > 8) return@mapNotNull null
        Entry(sig, types, types.indices.map { i ->
            val aliases = names.getJSONArray(i)
            (0 until aliases.length()).map { aliases.getString(it).lowercase().replace(Regex("[^a-z0-9]"), "") }.toSet()
        })
    }.groupBy { call(it.signature).take(10) }

    fun matchingSignatures(selector: String) = signatures[selector].orEmpty()

    fun resolveSignature(selector: String, calldata: String, allowRemote: Boolean = true): String {
        val sel = selector.lowercase()
        if (!sel.matches(Regex("0x[0-9a-f]{8}"))) return ""
        val local = signatures[sel].orEmpty()
        if (local.size == 1) return local[0]
        if (local.size > 1) return local.firstOrNull { matchesStaticWordCount(it, calldata) } ?: local[0]
        if (!allowRemote) return ""
        val remote = lookupRemote(sel)
        if (remote.isEmpty()) return ""
        val matched = remote.filter { matchesStaticWordCount(it, calldata) }
        val pool = if (matched.isNotEmpty()) matched else remote
        return pool.firstOrNull { it.matches(Regex("(?i)^(mint|publicMint|freeMint|safeMint|batchMint|mintBatch|claim|reserve|buy|purchase|swap).*")) }
            ?: pool.first()
    }

    fun formatStaticArgsSummary(signature: String, calldata: String): String {
        if (signature.isBlank() || calldata.length <= 10) return ""
        val paramStr = signature.substringAfter('(', "").substringBeforeLast(')', "").trim()
        if (paramStr.isEmpty()) return ""
        val types = paramStr.split(',').map { it.trim() }
        val raw = "0x" + calldata.drop(10)
        if (raw.length != 2 + 64 * types.size) return ""
        if (types.any { it.contains('[') || it.contains('(') || it == "bytes" || it == "string" }) return ""
        return types.take(4).mapIndexed { i, type ->
            val word = word(raw, i)
            when {
                type == "address" -> {
                    val a = decodedAddress(raw, i)
                    "${a.take(6)}…${a.takeLast(4)}"
                }
                type == "bool" -> if (BigInteger(word, 16) != BigInteger.ZERO) "true" else "false"
                type.startsWith("uint") || type.startsWith("int") -> BigInteger(word, 16).toString()
                else -> "0x${word.take(8)}…"
            }
        }.joinToString(", ") + if (types.size > 4) ", +${types.size - 4}" else ""
    }

    private fun matchesStaticWordCount(signature: String, calldata: String): Boolean {
        val paramStr = signature.substringAfter('(', "").substringBeforeLast(')', "").trim()
        val bodyLen = (calldata.length - 10).coerceAtLeast(0)
        if (paramStr.isEmpty()) return bodyLen == 0
        val types = paramStr.split(',').map { it.trim() }
        if (types.any { it.contains('[') || it.contains('(') || it == "bytes" || it == "string" }) return bodyLen >= 64 * types.size
        return bodyLen == 64 * types.size
    }

    private fun lookupRemote(selector: String): List<String> {
        remoteCache[selector]?.let { return it }
        return try {
            val conn = java.net.URL("https://api.openchain.xyz/signature-database/v1/lookup?function=$selector&filter=true")
                .openConnection() as java.net.HttpURLConnection
            conn.connectTimeout = 1500
            conn.readTimeout = 1500
            conn.requestMethod = "GET"
            try {
                if (conn.responseCode !in 200..299) return emptyList()
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                val arr = JSONObject(text).optJSONObject("result")?.optJSONObject("function")?.optJSONArray(selector)
                val out = buildList {
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val name = arr.optJSONObject(i)?.optString("name").orEmpty()
                            if (name.matches(Regex("^[A-Za-z_][A-Za-z0-9_]*\\(.*\\)$"))) add(name)
                        }
                    }
                }.distinct()
                if (remoteCache.size < 512) remoteCache[selector] = out
                out
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun infer(token: String, digest: EvmTransactionDigest): Market? {
        val router = digest.target ?: return null
        if (!digest.success || (digest.tokenFlows[token]?.signum() ?: 0) <= 0) return null
        val spent = digest.tokenFlows.filter { it.key != token && it.value.signum() < 0 }
        val payment = when {
            digest.nativeValue.signum() < 0 && spent.isEmpty() -> NATIVE
            digest.nativeValue.signum() == 0 && spent.size == 1 -> spent.keys.single()
            else -> return null
        }
        val paid = if (payment == NATIVE) digest.nativeValue.abs() else -spent.getValue(payment)
        val received = digest.tokenFlows.getValue(token)
        val raw = "0x" + digest.calldata.drop(10)
        val tupleSignature = "swapExactInput((address,address,uint256,uint256,bytes))"
        if (digest.selector == call(tupleSignature).take(10)) {
            return runCatching {
                require(raw.length == 2 + 7 * 64 && number(raw, 0) == BigInteger.valueOf(32))
                require(decodedAddress(raw, 1) == payment && decodedAddress(raw, 2) == token)
                val input = number(raw, 3)
                require(input > BigInteger.ZERO && (input == paid || payment == NATIVE && input < paid))
                require(number(raw, 4) <= received && number(raw, 5) == BigInteger.valueOf(160) && number(raw, 6) == BigInteger.ZERO)
                Market(token, "历史 ABI 推断", payment, InnerMarket("catalog-tuple", router, signature = tupleSignature,
                    amountNumerator = input.takeIf { it != paid }, amountDenominator = paid.takeIf { input != paid }))
            }.getOrNull()
        }
        val matches = entries[digest.selector].orEmpty().mapNotNull { entry ->
            if (raw.length != 2 + 64 * entry.types.size) return@mapNotNull null
            var numerator: BigInteger? = null
            val roles = entry.types.mapIndexed { i, type ->
                val word = word(raw, i)
                val numeric = BigInteger(word, 16)
                val names = entry.names[i]
                if (type.startsWith("uint")) {
                    val width = type.removePrefix("uint").takeIf(String::isNotEmpty)?.toIntOrNull() ?: 256
                    if (width !in 8..256 || width % 8 != 0 || numeric.bitLength() > width) return@mapIndexed null
                }
                when (type) {
                    "address" -> when (decodedAddress(raw, i)) {
                        token -> "token"
                        digest.wallet, digest.sender -> if (names.any { it in referrerNames }) "keep:$word" else "wallet"
                        else -> if (names.any { it in recipientNames }) null else "keep:$word"
                    }
                    "bool" -> if (numeric in BigInteger.ZERO..BigInteger.ONE) "keep:$word" else null
                    "bytes32" -> "keep:$word"
                    else -> {
                        val matches = listOfNotNull(
                            "amount".takeIf { names.any { it in amountNames } && (numeric == paid || payment == NATIVE && numeric > BigInteger.ZERO && numeric < paid) },
                            "min".takeIf { names.any { it in minimumNames } && numeric <= received },
                            "deadline".takeIf { numeric in BigInteger.valueOf(1_600_000_000)..BigInteger.valueOf(2_200_000_000) && names.any { it in deadlineNames } },
                            "keep:$word".takeIf { names.isNotEmpty() && names.all { it in constantNames } }
                        )
                        matches.singleOrNull().also { if (it == "amount" && numeric != paid) numerator = numeric }
                    }
                }
            }
            if (roles.any { it == null } || "token" !in roles || roles.count { it == "amount" } > 1 ||
                roles.count { it == "min" } > 1 || roles.count { it == "deadline" } > 1 ||
                payment != NATIVE && "amount" !in roles) return@mapNotNull null
            if (entry.signature.startsWith("swapExactInput(", true) && entry.types.indices.none { i ->
                    entry.types[i] == "bool" && "buy" in entry.names[i] && number(raw, i) == BigInteger.ONE
                }) return@mapNotNull null
            InnerMarket("catalog", router, signature = entry.signature, roles = roles.filterNotNull(),
                amountNumerator = numerator, amountDenominator = if (numerator != null) paid else null, types = entry.types)
        }.distinct()
        return matches.singleOrNull()?.let { Market(token, "历史 ABI 推断", payment, it) }
    }
    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
    private companion object {
        val referrerNames = setOf("referrer", "referral", "tradereferrer", "ref", "refcode")
        val constantNames = setOf("poolid", "id", "presetid", "options", "option", "marketid", "flags", "mode", "preset", "profile", "profileid")
        val deadlineNames = setOf("deadline", "expiry", "expiration", "expiresat", "validuntil", "endtime")
        val tokenNames = setOf("token", "tokenaddress", "tokenout", "outputtoken", "coin")
        val recipientNames = setOf("receiver", "recipient", "to", "beneficiary")
        val amountNames = setOf("amount", "amountin", "inputamount", "funds", "maxpayamount", "maxpairin", "maxtotalcost", "quotein", "usdcin", "maximum", "budget", "ethamount")
        val minimumNames = setOf("minout", "minimum", "minamountout", "minoutputamount", "mintokensout", "minamount", "minimumout",
            "amountoutmin", "mintoken", "mintokens", "minnet", "mineth", "minusdc", "minquote", "minarc", "mincollateral", "slippagelimit")
        val remoteCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()
        val extraRecognitionSignatures = listOf(
            "depositNative(address,bytes32)",
            "depositErc20(address,address,uint256,bytes32)",
            "depositErc20(address,address,bytes32)",
            "depositERC20(address,address,uint256,bytes32)",
            "depositERC20(address,address,bytes32)",
            "execute(bytes,bytes[],uint256)",
            "execute(bytes,bytes[])",
            "multicall(uint256,bytes[])",
            "multicall(bytes[])",
            "claim(address)",
            "claim()",
            "claim(uint256)",
            "claim(address,uint256)",
            "claimNFT()",
            "claimMint()",
            "contribute()",
            "contribute(uint256)",
            "stake(uint256)",
            "stake()",
            "mint()",
            "mint(uint256)",
            "mint(address)",
            "mint(address,uint256)",
            "mint(uint256,uint256)",
            "mint(address,uint256,uint256)",
            "mint(address,uint256,uint256,bytes)",
            "publicMint()",
            "publicMint(uint256)",
            "publicMint(address,uint256)",
            "freeMint()",
            "freeMint(uint256)",
            "freeMint(address)",
            "safeMint(address)",
            "safeMint(address,uint256)",
            "batchMint(uint256)",
            "batchMint(address,uint256)",
            "mintBatch(uint256)",
            "mintBatch(address,uint256)",
            "mintTo(address)",
            "mintTo(address,uint256)",
            "mintNFT()",
            "mintNFT(uint256)",
            "mintPublic()",
            "mintPublic(uint256)",
            "mintTokens(uint256)",
            "mintMany(uint256)",
            "mintWithETH()",
            "mintWithETH(uint256)",
            "reserve()",
            "reserve(uint256)",
            "reserveMint()",
            "reserveMint(uint256)",
            "purchase()",
            "purchase(uint256)",
            "purchase(address,uint256)",
            "buy(uint256)",
            "buyWithBNB(address,uint256,address,uint256)",
            "buy(address,uint256,uint256,address,uint256)"
        )
    }
}
