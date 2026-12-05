package dev.chanooh.alert.trade

import dev.chanooh.alert.trade.EvmAbi.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.web3j.crypto.Credentials
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.Hash
import org.web3j.crypto.RawTransaction
import org.web3j.crypto.TransactionDecoder
import org.web3j.crypto.TransactionEncoder
import org.web3j.crypto.SignedRawTransaction
import org.web3j.utils.Numeric
import java.io.IOException
import java.math.BigInteger
import java.net.URL

class TradeExecutionTest {
    private val target = "0x" + "22".repeat(20)
    private val token = "0x" + "33".repeat(20)
    private val amount = BigInteger.valueOf(12345)
    private val credentials = Credentials.create(ECKeyPair.create(BigInteger.ONE))
    private val swap = Swap("Test", target, amount, "0x12345678", NATIVE, amount, token, amount, BigInteger.ONE)

    private inner class Harness {
        val journal = linkedMapOf<String, TradeOrder>()
        val calls = mutableListOf<String>()
        val payloads = mutableListOf<String>()
        var receiptStatus: String? = null
        var pending = false
        var broadcastOffline = false
        var simulateFailure = false
        var signatures = 0
        var latestNonce = 9
        var dynamic = false
        val store = object : TradeOrders {
            override fun all() = journal.values.toList()
            override fun write(order: TradeOrder) { journal[order.hash] = order }
        }
        val rpc = EvmRpcClient(URL("https://rpc.example.invalid")) { _, body, replay ->
            val req = JSONObject(body.toString(Charsets.UTF_8))
            val method = req.getString("method")
            val args = req.getJSONArray("params")
            calls += method
            val result = when (method) {
                "eth_chainId" -> "0x38"
                "eth_call" -> if (simulateFailure) throw IOException("simulated revert") else "0x"
                "eth_getBalance" -> "0x111111111111111"
                "eth_estimateGas" -> "0x10000"
                "eth_getTransactionCount" -> if (args.optString(1) == "latest") "0x" + latestNonce.toString(16) else "0x9"
                "eth_gasPrice" -> "0x10"
                "eth_getBlockByNumber" -> if (dynamic) JSONObject().put("baseFeePerGas", "0x10") else JSONObject()
                "eth_maxPriorityFeePerGas" -> "0x2"
                "eth_getTransactionReceipt" -> receiptStatus?.let {
                    JSONObject().put("transactionHash", args.getString(0)).put("status", it)
                } ?: JSONObject.NULL
                "eth_getTransactionByHash" -> if (pending) JSONObject().put("hash", args.getString(0)) else JSONObject.NULL
                "eth_sendRawTransaction" -> {
                    val raw = args.getString(0)
                    val hash = Hash.sha3(raw)
                    assertFalse(replay)
                    assertNotNull(journal[hash])
                    payloads += raw
                    if (broadcastOffline) throw IOException("timeout")
                    hash
                }
                else -> error(method)
            }
            val response = JSONObject().put("jsonrpc", "2.0").put("id", req.getLong("id")).put("result", result)
            TradeHttpClient.Response(200, response.toString().toByteArray(), "fixture")
        }
        val signer = object : TradeSigner {
            override fun address() = credentials.address
            override fun sign(chain: Long, nonce: BigInteger, price: BigInteger, gas: BigInteger, target: String, value: BigInteger, data: String, priorityFee: BigInteger?): String {
                signatures++
                val tx = if (priorityFee == null) RawTransaction.createTransaction(nonce, price, gas, target, value, data)
                    else RawTransaction.createTransaction(chain, nonce, gas, target, value, data, priorityFee, price)
                return Numeric.toHexString(if (priorityFee == null) TransactionEncoder.signMessage(tx, chain, credentials) else TransactionEncoder.signMessage(tx, credentials))
            }
        }
        val engine = TradeExecution(56, EvmWalletRpc(rpc), signer, store)
    }

    @Test fun simulateSignBroadcastAndConfirm() {
        val h = Harness()
        val result = h.engine.execute(swap, true, token, 13000)
        assertEquals(OrderStatus.PENDING, result.status)
        assertEquals(1, h.signatures)
        assertTrue(h.calls.indexOf("eth_call") < h.calls.indexOf("eth_sendRawTransaction"))
        val decoded = TransactionDecoder.decode(h.payloads.single()) as SignedRawTransaction
        assertEquals(credentials.address, decoded.from)
        assertEquals(amount, decoded.value)
        assertEquals(9, decoded.nonce.toInt())
        assertEquals(target, decoded.to)
        h.receiptStatus = "0x1"
        assertEquals(OrderStatus.CONFIRMED, h.engine.refresh(result).status)
        h.receiptStatus = null
        assertEquals(OrderStatus.CONFIRMED, h.engine.refresh(result).status)
    }

    @Test fun timeoutResendsSameBytesAndRevertNeverSigns() {
        val h = Harness()
        h.simulateFailure = true
        assertThrows(IOException::class.java) { h.engine.execute(swap, true, token, 13000) }
        assertEquals(0, h.signatures)
        h.simulateFailure = false
        h.broadcastOffline = true
        val result = h.engine.execute(swap, true, token, 13000)
        assertEquals(OrderStatus.UNKNOWN, result.status)
        assertEquals(2, h.payloads.size)
        assertTrue(h.calls.indexOf("eth_getTransactionReceipt") > h.calls.indexOf("eth_sendRawTransaction"))
        assertThrows(IllegalStateException::class.java) { h.engine.execute(swap, true, token, 13000) }
        h.broadcastOffline = false
        val retried = h.engine.retry(result)
        assertEquals(result.hash, retried.hash)
        assertEquals(1, h.signatures)
        assertEquals(1, h.payloads.distinct().size)
    }

    @Test fun cancellationKeepsNonceAndChangesOnlyIntendedFields() {
        val h = Harness()
        val original = h.engine.execute(swap, true, token, 13000)
        h.pending = true
        val replacement = h.engine.replace(original, true, 13000)
        assertEquals(original.nonce, replacement.nonce)
        assertEquals(original.hash, replacement.replaces)
        assertEquals(credentials.address, replacement.to)
        assertEquals(BigInteger.ZERO, replacement.value)
        assertEquals("0x", replacement.data)
        assertTrue(replacement.gasPrice > original.gasPrice)
    }

    @Test fun consumedNonceCanStillResolveWhenReceiptAppears() {
        val h = Harness()
        val original = h.engine.execute(swap, true, token, 13000)
        h.latestNonce = 10
        val unknown = h.engine.refresh(original)
        assertEquals(OrderStatus.NONCE_CONSUMED, unknown.status)
        assertFalse(unknown.terminal)
        h.receiptStatus = "0x1"
        assertEquals(OrderStatus.CONFIRMED, h.engine.refresh(unknown).status)
    }

    @Test fun signsAndBumpsDynamicFeeTransactions() {
        val h = Harness()
        h.dynamic = true
        val order = h.engine.execute(swap, true, token, 13000)
        assertTrue(order.raw.startsWith("0x02"))
        assertEquals(BigInteger.valueOf(3), order.priorityFee)
        assertEquals(BigInteger.valueOf(45), order.gasPrice)
        h.pending = true
        val replacement = h.engine.replace(order, false, 13000)
        assertTrue(replacement.raw.startsWith("0x02"))
        assertTrue(replacement.priorityFee!! > order.priorityFee!!)
        assertTrue(replacement.gasPrice > order.gasPrice)
    }

    @Test fun missingPendingTransactionDoesNotCreateNonceGap() {
        val h = Harness()
        h.engine.execute(swap, true, token, 13000)
        assertThrows(IllegalStateException::class.java) { h.engine.execute(swap, true, token, 13000) }
        assertEquals(1, h.signatures)
    }
}
