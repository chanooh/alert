package dev.chanooh.alert.trade

import android.content.Context
import android.os.SystemClock
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

internal fun tradeRpc(profile: TradeChainProfile, relay: TradeRelay, http: TradeHttpClient): EvmWalletRpc {
    require(profile.rpcs.isNotEmpty()) { "请先为 ${profile.name} 配置 RPC" }
    val relayBase = if (relay.base.isNotEmpty() && profile.relayTarget.isNotEmpty()) TradeProfiles.https(relay.base) else null
    val endpoints = profile.rpcs.map(TradeProfiles::https)
    val primary = AtomicInteger()
    val verified = ConcurrentHashMap.newKeySet<Int>()
    val transport = EvmRpcClient.Transport { _, payload, safe ->
        var last = IOException("RPC 不可用")
        for (index in (listOf(primary.get()) + endpoints.indices).distinct()) {
            try {
                val endpoint = endpoints[index]
                val destination = if (index == 0) relayBase else null
                val route = EvmRpcClient.routed(http, destination, profile.relayTarget, relay.token)
                if (index !in verified) {
                    EvmRpcClient(endpoint, route).verifyChain(profile.id)
                    verified.add(index)
                }
                val result = route.execute(endpoint, payload, safe)
                if (result.status in 200..299) primary.set(index)
                return@Transport result
            } catch (error: IOException) {
                last = error
                if (!safe) throw error
            }
        }
        throw last
    }
    return EvmWalletRpc(EvmRpcClient(endpoints.first(), transport))
}

/** Starts a bounded, signer-free read after notification processing, even without an open activity. */
internal object TradePrefetch {
    private data class Key(val chain: TradeChainProfile, val tx: String, val owner: String)
    private data class Row(val time: Long, val digest: EvmTransactionDigest)
    private val cache = object : LinkedHashMap<Key, Row>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Key, Row>?) = size > 24
    }
    private val http = TradeHttpClient()
    private val executor = ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, LinkedBlockingQueue(6),
        ThreadPoolExecutor.DiscardOldestPolicy()).apply { allowCoreThreadTimeOut(true) }

    fun enqueue(context: Context, source: TradeInput, timestamp: Long) {
        if (source.chain == null || source.chain <= 0 || !source.tx.matches(Regex("(?i)0x[0-9a-f]{64}")) ||
            System.currentTimeMillis() - timestamp !in 0..120_000) return
        val app = context.applicationContext
        executor.execute {
            runCatching {
                if (System.currentTimeMillis() - timestamp > 120_000) return@runCatching
                val storage = TradeStorage(app)
                val chain = storage.chains().firstOrNull { it.id == source.chain && it.rpcs.isNotEmpty() } ?: return@runCatching
                val rpc = tradeRpc(chain, storage.relay(), http)
                resolve(app, chain, source.tx, source.owner, rpc)
            }
        }
    }
    fun read(chain: TradeChainProfile, tx: String, owner: String) = synchronized(cache) {
        cache[key(chain, tx, owner)]?.takeIf { SystemClock.elapsedRealtime() - it.time < 90_000 }?.digest
    }
    fun resolve(context: Context, chain: TradeChainProfile, tx: String, owner: String, rpc: EvmWalletRpc): EvmTransactionDigest {
        read(chain, tx, owner)?.let { return it }
        val stored = runCatching { TradeSnapshotStore(context).use { it.read(chain.id, tx, owner, rpc) } }.getOrNull()
        val digest = stored ?: EvmTransactionReader(rpc.rpc, chain.id).readSnapshot(tx, owner.ifBlank { null }).let { snapshot ->
            if (snapshot.digest.success) runCatching { TradeSnapshotStore(context).use { it.save(chain.id, tx, owner, snapshot) } }
            snapshot.digest
        }
        if (digest.success) synchronized(cache) { cache[key(chain, tx, owner)] = Row(SystemClock.elapsedRealtime(), digest) }
        return digest
    }
    fun clear() = synchronized(cache) { cache.clear() }
    private fun key(chain: TradeChainProfile, tx: String, owner: String) =
        Key(chain, tx.lowercase(Locale.ROOT), owner.lowercase(Locale.ROOT))
}
