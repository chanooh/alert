package dev.chanooh.alert.trade

import dev.chanooh.alert.trade.EvmAbi.*
import org.json.JSONArray
import org.json.JSONObject
import org.web3j.crypto.Credentials
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.Hash
import org.web3j.crypto.RawTransaction
import org.web3j.crypto.TransactionEncoder
import org.web3j.utils.Numeric
import java.math.BigInteger

internal enum class OrderStatus { STAGED, UNKNOWN, PENDING, CONFIRMED, REVERTED, REPLACED }
internal data class TradeOrder(
    val chainId: Long, val hash: String, val raw: String, val wallet: String, val to: String, val data: String,
    val value: BigInteger, val nonce: BigInteger, val gas: BigInteger, val gasPrice: BigInteger,
    val action: String, val token: String, val createdAt: Long, val status: OrderStatus = OrderStatus.STAGED,
    val replaces: String? = null
) {
    val terminal get() = status in setOf(OrderStatus.CONFIRMED, OrderStatus.REVERTED, OrderStatus.REPLACED)
    val uncertain get() = status in setOf(OrderStatus.STAGED, OrderStatus.UNKNOWN)
}

internal interface TradeOrders {
    fun all(): List<TradeOrder>
    fun write(order: TradeOrder)
}

internal interface TradeSigner {
    fun address(): String
    fun sign(chain: Long, nonce: BigInteger, price: BigInteger, gas: BigInteger, target: String, value: BigInteger, data: String): String
}

internal class VaultTradeSigner(private val vault: AndroidTradeVault) : TradeSigner {
    private fun <T> credentials(use: (Credentials) -> T): T = vault.withUnlockedKey { use(Credentials.create(ECKeyPair.create(it))) }
    override fun address(): String = credentials { it.address }
    override fun sign(chain: Long, nonce: BigInteger, price: BigInteger, gas: BigInteger, target: String, value: BigInteger, data: String): String =
        credentials { Numeric.toHexString(TransactionEncoder.signMessage(RawTransaction.createTransaction(nonce, price, gas, target, value, data), chain, it)) }
}

internal class TradeExecution(
    private val chain: Long, private val rpc: EvmWalletRpc, private val signer: TradeSigner, private val orders: TradeOrders
) {
    private val z = BigInteger.ZERO
    private fun wallet() = address(signer.address())
    private fun read(method: String, vararg args: Any) = rpc.rpc.call(method, JSONArray().also { arr -> args.forEach { arr.put(it) } })
    private fun qty(method: String, vararg args: Any) = rpc.number(method, JSONArray().also { arr -> args.forEach { arr.put(it) } })
    private fun price(gasBps: Int): BigInteger {
        require(gasBps in 10000..25000)
        return (qty("eth_gasPrice") * BigInteger.valueOf(gasBps.toLong()) + BigInteger.valueOf(9999)) / BigInteger.valueOf(10000)
    }

    fun allowance(swap: Swap): BigInteger {
        if (swap.inputAsset == NATIVE) return TokenAmounts.MAX_UINT256
        return number(rpc.view(null, swap.inputAsset, call("allowance(address,address)", addr(wallet()), addr(swap.spender)), z), 0)
    }

    fun approve(swap: Swap, token: String, gasBps: Int, unlimited: Boolean = false): TradeOrder {
        rpc.verify(chain)
        require(swap.inputAsset != NATIVE && swap.input > z)
        val allowance = allowance(swap)
        require(allowance < swap.input) { "现有授权已足够" }
        val amount = if (unlimited) TokenAmounts.MAX_UINT256 else swap.input
        val data = call("approve(address,uint256)", addr(swap.spender), uint(amount))
        return submit(swap.inputAsset, z, data, "approve", token, gasBps, checkBoolean = true)
    }

    fun execute(swap: Swap, buy: Boolean, token: String, gasBps: Int): TradeOrder {
        rpc.verify(chain)
        require(swap.input > z && rpc.balance(wallet(), swap.inputAsset) >= swap.input) { "付款资产余额不足" }
        require(allowance(swap) >= swap.input) { "授权尚未生效" }
        return submit(swap.target, swap.value, swap.data, if (buy) "buy" else "sell", token, gasBps)
    }

    private fun submit(target: String, value: BigInteger, data: String, action: String, token: String, gasBps: Int, checkBoolean: Boolean = false): TradeOrder {
        val wallet = wallet()
        for (row in orders.all().filter { it.chainId == chain && it.wallet == wallet && it.uncertain }) {
            check(!refresh(row).uncertain) { "上一笔交易结果未明，请先查看或重发该笔订单" }
        }
        val simulation = rpc.view(wallet, target, data, value)
        if (checkBoolean && simulation != "0x") require(number(simulation, 0) == BigInteger.ONE) { "代币拒绝授权" }
        val estimate = qty("eth_estimateGas", EvmWalletRpc.tx(wallet, target, data, value))
        require(estimate > z) { "Gas 估算无效" }
        val pending = qty("eth_getTransactionCount", wallet, "pending")
        val lastLocal = orders.all().filter { it.chainId == chain && it.wallet == wallet && it.status == OrderStatus.PENDING }.maxOfOrNull { it.nonce }
        val nonce = if (lastLocal != null) maxOf(lastLocal + BigInteger.ONE, pending) else pending
        val gas = estimate * BigInteger.valueOf(120) / BigInteger.valueOf(100)
        return signAndSend(wallet, target, data, value, nonce, gas, price(gasBps), action, token)
    }

    private fun signAndSend(wallet: String, target: String, data: String, value: BigInteger, nonce: BigInteger,
                            gas: BigInteger, gasPrice: BigInteger, action: String, token: String, replaces: String? = null): TradeOrder {
        require(gasPrice > z && gas > z && rpc.balance(wallet, NATIVE) >= value + gas * gasPrice) { "原生币不足以支付金额和 Gas" }
        val raw = signer.sign(chain, nonce, gasPrice, gas, target, value, data)
        val row = TradeOrder(chain, Hash.sha3(raw), raw, wallet, target, data, value, nonce, gas, gasPrice, action, token, System.currentTimeMillis(), replaces = replaces)
        orders.write(row)
        val sent = sendExisting(row)
        if (!sent.uncertain) return sent
        // Query the same hash before one retry. Never sign a new transaction for an uncertain order.
        return try { retry(sent) } catch (_: java.io.IOException) { sent }
    }

    fun refresh(row: TradeOrder): TradeOrder {
        require(row.chainId == chain)
        if (row.terminal) return row
        rpc.verify(chain)
        val receipt = read("eth_getTransactionReceipt", row.hash) as? JSONObject
        val state = if (receipt != null) {
            require(receipt.optString("transactionHash").equals(row.hash, true)) { "RPC 返回了不匹配的交易" }
            when (receipt.optString("status")) {
                "0x1" -> OrderStatus.CONFIRMED
                "0x0" -> OrderStatus.REVERTED
                else -> error("回执状态无效")
            }
        } else {
            val tx = read("eth_getTransactionByHash", row.hash) as? JSONObject
            if (tx != null) {
                require(tx.optString("hash").equals(row.hash, true)) { "RPC 返回了不匹配的交易" }
                OrderStatus.PENDING
            } else if (qty("eth_getTransactionCount", row.wallet, "latest") > row.nonce) OrderStatus.REPLACED
            else OrderStatus.UNKNOWN
        }
        val next = row.copy(status = state)
        orders.write(next)
        return next
    }

    fun retry(row: TradeOrder): TradeOrder {
        val current = refresh(row)
        return if (current.uncertain) sendExisting(current) else current
    }

    private fun sendExisting(row: TradeOrder): TradeOrder {
        val state = rpc.rpc.broadcastSigned(row.raw, row.hash)
        val next = row.copy(status = if (state == EvmRpcClient.BroadcastState.UNKNOWN) OrderStatus.UNKNOWN else OrderStatus.PENDING)
        orders.write(next)
        return next
    }

    fun replace(row: TradeOrder, cancel: Boolean, gasBps: Int): TradeOrder {
        require(row.wallet == wallet())
        val current = refresh(row)
        require(current.status == OrderStatus.PENDING) { "只有 RPC 已确认待打包的订单才能加速或取消" }
        require(orders.all().none { it.replaces == row.hash && !it.terminal }) { "已有待处理的替换交易" }
        val target = if (cancel) row.wallet else row.to
        val data = if (cancel) "0x" else row.data
        val value = if (cancel) z else row.value
        rpc.view(row.wallet, target, data, value)
        val newPrice = maxOf(price(gasBps), row.gasPrice * BigInteger.valueOf(115) / BigInteger.valueOf(100) + BigInteger.ONE)
        return signAndSend(row.wallet, target, data, value, row.nonce, if (cancel) BigInteger.valueOf(21000) else row.gas,
            newPrice, if (cancel) "cancel" else "speedup", row.token, row.hash)
    }
}
