package dev.chanooh.alert.trade

import dev.chanooh.alert.trade.EvmAbi.*
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger

internal object StaticBuyInference {
    private const val IMPLEMENTATION_SLOT = "0x360894a13ba1a3210667c828492db98dca3e2076cc3735a920a3ca505d382bbc"
    private data class Evidence(val roles: List<String>, val payment: String, val amount: BigInteger)

    fun infer(token: String, original: EvmTransactionDigest, samples: List<EvmTransactionDigest>, runtime: String): Market? {
        if (!hasSelector(runtime, original.selector)) return null
        val first = inspect(token, original) ?: return null
        val distinct = mutableSetOf(first.amount)
        var count = 1
        for (sample in samples.distinctBy { it.transactionHash }) {
            if (sample.transactionHash == original.transactionHash || sample.target != original.target || sample.selector != original.selector) continue
            val evidence = inspect(token, sample) ?: continue
            if (evidence.roles != first.roles || evidence.payment != first.payment) continue
            distinct.add(evidence.amount)
            count++
        }
        if (count < 2 || distinct.size < 2) return null
        return Market(token, "多笔交易参数推断", first.payment,
            InnerMarket("static-words", original.target ?: return null, signature = original.selector, roles = first.roles))
    }

    private fun inspect(token: String, digest: EvmTransactionDigest): Evidence? {
        if (!digest.success || digest.wallet != digest.sender || digest.target == null || digest.calldata.length != 266) return null
        val received = digest.tokenFlows[token] ?: return null
        if (received.signum() <= 0) return null
        val spent = digest.tokenFlows.filter { it.key != token && it.value.signum() < 0 }
        val (payment, amount) = when {
            digest.nativeValue.signum() < 0 && spent.isEmpty() -> NATIVE to digest.nativeValue.abs()
            digest.nativeValue.signum() == 0 && spent.size == 1 -> {
                val asset = spent.keys.single(); val paid = -spent.getValue(asset)
                if (digest.directPayments[asset] != paid) return null
                asset to paid
            }
            else -> return null
        }
        val args = "0x" + digest.calldata.drop(10)
        val words = (0..3).map { word(args, it).lowercase() }
        val numbers = words.map { BigInteger(it, 16) }
        val tokenIndex = words.indices.filter { words[it] == addr(token) }.singleOrNull() ?: return null
        val walletIndex = words.indices.filter { words[it] == addr(digest.wallet) }.singleOrNull() ?: return null
        val amountIndex = words.indices.filter { numbers[it] == amount }.singleOrNull() ?: return null
        if (setOf(tokenIndex, walletIndex, amountIndex).size != 3) return null
        val minIndex = words.indices.single { it !in setOf(tokenIndex, walletIndex, amountIndex) }
        if (numbers[minIndex] > received) return null
        return Evidence(words.indices.map { when (it) {
            tokenIndex -> "token"; walletIndex -> "wallet"; amountIndex -> "amount"; else -> "min"
        } }, payment, amount)
    }

    fun discover(token: String, original: EvmTransactionDigest, rpc: EvmWalletRpc): Market? {
        if (original.target == null || original.calldata.length != 266 || original.blockNumber.isEmpty() || inspect(token, original) == null) return null
        return runCatching {
            val target = original.target
            var code = rpc.string("eth_getCode", JSONArray().put(target).put("latest"))
            if (!hasSelector(code, original.selector)) {
                val storage = rpc.string("eth_getStorageAt", JSONArray().put(target).put(IMPLEMENTATION_SLOT).put("latest"))
                val implementation = decodedAddress(storage, 0)
                if (implementation == NATIVE) return@runCatching null
                code = rpc.string("eth_getCode", JSONArray().put(implementation).put("latest"))
                if (!hasSelector(code, original.selector)) return@runCatching null
            }
            val height = EvmRpcClient.quantity(original.blockNumber)
            val samples = mutableListOf<EvmTransactionDigest>()
            var fetched = 0
            for (n in listOf(height, height - BigInteger.ONE).filter { it.signum() >= 0 }) {
                val number = "0x" + n.toString(16)
                val block = rpc.rpc.call("eth_getBlockByNumber", JSONArray().put(number).put(true)) as? JSONObject ?: continue
                if (!SnapshotAnchor.validBlock(block) || !block.optString("number").equals(number, true)) continue
                val blockHash = block.optString("hash")
                val transactions = block.optJSONArray("transactions") ?: continue
                for (i in 0 until transactions.length()) {
                    if (fetched >= 6) break
                    val tx = transactions.optJSONObject(i) ?: continue
                    val hash = tx.optString("hash").lowercase()
                    if (hash == original.transactionHash || !hash.matches(Regex("0x[0-9a-f]{64}")) ||
                        !tx.optString("to").equals(target, true) || !tx.optString("input").startsWith(original.selector, true) ||
                        !tx.optString("blockHash").equals(blockHash, true) || !tx.optString("blockNumber").equals(number, true)) continue
                    fetched++
                    val receipt = rpc.rpc.call("eth_getTransactionReceipt", JSONArray().put(hash)) as? JSONObject ?: continue
                    if (!receipt.optString("blockHash").equals(blockHash, true) || !receipt.optString("blockNumber").equals(number, true)) continue
                    val sample = runCatching { EvmTransactionDigest.parse(tx, receipt, tx.optString("from")) }.getOrNull() ?: continue
                    samples.add(sample)
                    infer(token, original, samples, code)?.let { return@runCatching it }
                }
            }
            null
        }.getOrNull()
    }

    internal fun hasSelector(code: String, selector: String): Boolean {
        if (!EvmRpcClient.hexBytes(code, 1, 131072) || !selector.matches(Regex("(?i)0x[0-9a-f]{8}"))) return false
        val bytes = code.substring(2)
        var i = 0
        while (i + 2 <= bytes.length) {
            val op = bytes.substring(i, i + 2).toInt(16)
            i += 2
            if (op == 0x63 && i + 8 <= bytes.length && bytes.substring(i, i + 8).equals(selector.substring(2), true)) return true
            if (op in 0x60..0x7f) i += (op - 0x5f) * 2
        }
        return false
    }
}
