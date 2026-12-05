package dev.chanooh.alert.trade

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger
import dev.chanooh.alert.trade.EvmAbi.*

internal class TradeCatalog(json: String) {
    private data class Entry(val signature: String, val types: List<String>, val names: List<Set<String>>)
    private val catalog = JSONObject(json).getJSONArray("entries").objects()
    private val signatures = catalog.map { it.getString("signature") }.distinct().groupBy { call(it).take(10) }
    private val entries: Map<String, List<Entry>> = catalog.mapNotNull { row ->
        val sig = row.getString("signature")
        if (!sig.matches(Regex("(?i)(buy|buyExactIn|buyExactInWithRecipient|buyExactNative|buyTokens|buyWithQuote|buyTokenAMAP|buyByBudget|purchaseTokenAMAP|buyEth|buyToken|purchase|buyExactETH)\\((?:address|uint256|bool)(?:,(?:address|uint256|bool))*\\)")))
            return@mapNotNull null
        val types = sig.substringAfter('(').substringBeforeLast(')').split(',')
        val names = row.getJSONArray("names")
        if (types.size != names.length() || types.size > 8) return@mapNotNull null
        Entry(sig, types, types.indices.map { i ->
            val aliases = names.getJSONArray(i)
            (0 until aliases.length()).map { aliases.getString(it).lowercase() }.toSet()
        })
    }.groupBy { call(it.signature).take(10) }

    fun matchingSignatures(selector: String) = signatures[selector].orEmpty()

    fun infer(token: String, digest: EvmTransactionDigest): Market? {
        val router = digest.target ?: return null
        if (digest.sender != digest.wallet || !digest.success || digest.nativeValue.signum() >= 0 ||
            digest.tokenFlows.entries.singleOrNull()?.let { it.key == token && it.value.signum() > 0 } != true) return null
        val paid = digest.nativeValue.abs()
        val raw = "0x" + digest.calldata.drop(10)
        val matches = entries[digest.selector].orEmpty().mapNotNull { entry ->
            if (raw.length != 2 + 64 * entry.types.size) return@mapNotNull null
            val roles = entry.types.mapIndexed { i, type ->
                val word = word(raw, i)
                val numeric = BigInteger(word, 16)
                val names = entry.names[i]
                when (type) {
                    "address" -> when (decodedAddress(raw, i)) {
                        token -> if (names.any { it in tokenNames }) "token" else null
                        digest.wallet -> if (names.any { it in recipientNames }) "wallet" else null
                        NATIVE -> if (names.any { it in setOf("referrer", "referral") }) "keep:$word" else null
                        else -> null
                    }
                    "bool" -> if (numeric in BigInteger.ZERO..BigInteger.ONE && names == setOf("expectedactive")) "keep:$word" else null
                    else -> {
                        val matches = listOfNotNull(
                            "amount".takeIf { numeric == paid && names.any { it in amountNames } },
                            "min".takeIf { names.any { it in minimumNames } },
                            "deadline".takeIf { numeric in BigInteger.valueOf(1_600_000_000)..BigInteger.valueOf(2_200_000_000) && names.any { it == "deadline" } },
                            "keep:$word".takeIf { names.isNotEmpty() && names.all { it in setOf("poolid", "id", "presetid", "options") } }
                        )
                        matches.singleOrNull()
                    }
                }
            }
            if (roles.any { it == null } || "token" !in roles || roles.count { it == "amount" } > 1) return@mapNotNull null
            InnerMarket("catalog", router, signature = entry.signature, roles = roles.filterNotNull())
        }.distinct()
        return matches.singleOrNull()?.let { Market(token, "历史 ABI 推断", NATIVE, it) }
    }
    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
    private companion object {
        val tokenNames = setOf("token", "tokenaddress", "tokenout", "outputtoken", "coin")
        val recipientNames = setOf("receiver", "recipient", "to", "beneficiary")
        val amountNames = setOf("amount", "amountin", "inputamount", "funds", "maxpayamount", "maximum", "budget", "ethamount")
        val minimumNames = setOf("minout", "minimum", "minamountout", "minoutputamount", "mintokensout", "minamount", "minimumout")
    }
}
