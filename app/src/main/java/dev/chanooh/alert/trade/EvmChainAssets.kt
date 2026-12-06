package dev.chanooh.alert.trade

import java.util.Locale

data class KnownTokenMeta(val symbol: String, val decimals: Int)

/**
 * Single source of truth for per-chain wrapped native assets, quote tokens,
 * explorers, and DexScreener slugs — synced with WalletMonitor/chains.mjs & Mac Alert v0.8.0.
 */
object EvmChainAssets {
    private val wrappedByChain = mapOf(
        1L to "0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2",
        56L to "0xbb4cdb9cbd36b01bd1cbaebf2de08d9173bc095c",
        196L to "0xe538905cf8410324e03a5a23c1c177a474d59b2b",
        999L to "0x5555555555555555555555555555555555555555",
        4663L to "0x0bd7d308f8e1639fab988df18a8011f41eacad73",
        8453L to "0x4200000000000000000000000000000000000006",
        42161L to "0x82af49447d8a07e3bd95bd0d56f35241523fbab1",
        43114L to "0xb31f66aa3c1e785363f0875a1b74e27b85fd66c7",
        99901L to "0xba876237b0f021a6c6d852d6c26e107997cc5e81"
    )

    private val knownTokensByChain: Map<Long, Map<String, KnownTokenMeta>> = mapOf(
        1L to mapOf(
            "0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2" to KnownTokenMeta("WETH", 18),
            "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48" to KnownTokenMeta("USDC", 6),
            "0xdac17f958d2ee523a2206206994597c13d831ec7" to KnownTokenMeta("USDT", 6),
            "0x6b175474e89094c44da98b954eedeac495271d0f" to KnownTokenMeta("DAI", 18)
        ),
        56L to mapOf(
            "0xbb4cdb9cbd36b01bd1cbaebf2de08d9173bc095c" to KnownTokenMeta("WBNB", 18),
            "0x55d398326f99059ff775485246999027b3197955" to KnownTokenMeta("USDT", 18),
            "0x8ac76a51cc950d9822d68b83fe1ad97b32cd580d" to KnownTokenMeta("USDC", 18),
            "0x8d0d000ee44948fc98c9b98a4fa4921476f08b0d" to KnownTokenMeta("USD1", 18)
        ),
        196L to mapOf(
            "0xe538905cf8410324e03a5a23c1c177a474d59b2b" to KnownTokenMeta("WOKB", 18),
            "0x1e4a5963abfd975d8c9021ce480b42188849d41d" to KnownTokenMeta("USDT", 6),
            "0x74b7f16337b8972027f6196a17a631ac6de26d22" to KnownTokenMeta("USDC", 6)
        ),
        999L to mapOf(
            "0x5555555555555555555555555555555555555555" to KnownTokenMeta("WHYPE", 18),
            "0xb88339cb7199b77e23db6e890353e22632ba630f" to KnownTokenMeta("USDC", 6)
        ),
        4663L to mapOf(
            "0x0bd7d308f8e1639fab988df18a8011f41eacad73" to KnownTokenMeta("WETH", 18),
            "0x5fc5360d0400a0fd4f2af552add042d716f1d168" to KnownTokenMeta("USDG", 6)
        ),
        8453L to mapOf(
            "0x4200000000000000000000000000000000000006" to KnownTokenMeta("WETH", 18),
            "0x833589fcd6edb6e08f4c7c32d4f71b54bda02913" to KnownTokenMeta("USDC", 6)
        ),
        42161L to mapOf(
            "0x82af49447d8a07e3bd95bd0d56f35241523fbab1" to KnownTokenMeta("WETH", 18),
            "0xaf88d065e77c8cc2239327c5edb3a432268e5831" to KnownTokenMeta("USDC", 6),
            "0xfd086bc7cd5c481dcc9c85ebe478a1c0b69fcbb9" to KnownTokenMeta("USDT", 6)
        ),
        43114L to mapOf(
            "0xb31f66aa3c1e785363f0875a1b74e27b85fd66c7" to KnownTokenMeta("WAVAX", 18),
            "0xb97ef9ef8734c71904d8002f8b6bc66dd9c48a6e" to KnownTokenMeta("USDC", 6),
            "0x9702230a8ea53601f5cd2dc00fdbc13d4df4a8c7" to KnownTokenMeta("USDT", 6)
        ),
        99901L to mapOf(
            "0xba876237b0f021a6c6d852d6c26e107997cc5e81" to KnownTokenMeta("WHYPE", 18)
        )
    )

    private val allKnownSymbols: Map<String, String> = knownTokensByChain.values
        .flatMap { it.entries }
        .associate { (addr, meta) -> addr to meta.symbol }

    private val nativeSymbols = mapOf(
        1L to "ETH",
        56L to "BNB",
        8453L to "ETH",
        42161L to "ETH",
        43114L to "AVAX",
        196L to "OKB",
        999L to "HYPE",
        4663L to "ETH",
        5042L to "USDC",
        99901L to "HYPE",
        33002L to "ZRO"
    )

    private val chainNames = mapOf(
        1L to "Ethereum",
        56L to "BSC",
        8453L to "Base",
        42161L to "Arbitrum",
        43114L to "Avalanche",
        196L to "X Layer",
        999L to "HyperEVM",
        4663L to "Robinhood",
        5042L to "Arc",
        99901L to "Elysium",
        33002L to "Zero"
    )

    private val nameToChainId = mapOf(
        "ethereum" to 1L, "eth" to 1L,
        "bsc" to 56L, "bnb" to 56L,
        "base" to 8453L,
        "arbitrum" to 42161L, "arb" to 42161L,
        "avalanche" to 43114L, "avax" to 43114L,
        "xlayer" to 196L, "x layer" to 196L, "x-layer" to 196L,
        "hyperevm" to 999L,
        "robinhood" to 4663L,
        "arc" to 5042L,
        "elysium" to 99901L,
        "zero" to 33002L
    )

    private val explorerHostToChainId = mapOf(
        "etherscan.io" to 1L,
        "eth.blockscout.com" to 1L,
        "bscscan.com" to 56L,
        "basescan.org" to 8453L,
        "base.blockscout.com" to 8453L,
        "arbiscan.io" to 42161L,
        "arbitrum.blockscout.com" to 42161L,
        "snowscan.xyz" to 43114L,
        "snowtrace.io" to 43114L,
        "hyperevmscan.io" to 999L,
        "hyperscan.com" to 999L,
        "purrsec.com" to 999L,
        "robinhoodchain.blockscout.com" to 4663L,
        "explorer.mainnet.chain.robinhood.com" to 4663L,
        "explorer.testnet.chain.robinhood.com" to 4663L,
        "explorer.arc.io" to 5042L,
        "explorer.elysium.kinetiq.xyz" to 99901L,
        "elysiumscan.io" to 99901L,
        "oklink.com" to 196L,
        "zeroscan.org" to 33002L,
        "explorer.zero.network" to 33002L
    )

    private val explorerBaseByChain = mapOf(
        1L to "https://etherscan.io",
        56L to "https://bscscan.com",
        8453L to "https://basescan.org",
        42161L to "https://arbiscan.io",
        43114L to "https://snowscan.xyz",
        196L to "https://www.oklink.com/xlayer",
        999L to "https://hyperevmscan.io",
        4663L to "https://robinhoodchain.blockscout.com",
        5042L to "https://explorer.arc.io",
        99901L to "https://explorer.elysium.kinetiq.xyz",
        33002L to "https://explorer.zero.network"
    )

    private val dexScreenerSlugs = mapOf(
        1L to "ethereum",
        56L to "bsc",
        8453L to "base",
        42161L to "arbitrum",
        43114L to "avalanche",
        196L to "xlayer",
        999L to "hyperevm"
    )

    @JvmStatic
    fun wrappedNative(chainId: Long): String? = wrappedByChain[chainId]

    @JvmStatic
    fun quoteTokens(chainId: Long): Set<String> = knownTokensByChain[chainId]?.keys.orEmpty()

    @JvmStatic
    fun isQuoteToken(chainId: Long, address: String?): Boolean {
        if (address.isNullOrBlank()) return false
        val lower = address.lowercase(Locale.ROOT)
        val perChain = knownTokensByChain[chainId]
        return if (perChain != null) lower in perChain else lower in allKnownSymbols
    }

    @JvmStatic
    fun knownToken(chainId: Long?, address: String?): KnownTokenMeta? {
        if (address.isNullOrBlank()) return null
        val lower = address.lowercase(Locale.ROOT)
        return chainId?.let { knownTokensByChain[it]?.get(lower) }
    }

    @JvmStatic
    fun knownTokenSymbol(chainId: Long?, address: String?): String? {
        if (address.isNullOrBlank()) return null
        val lower = address.lowercase(Locale.ROOT)
        return chainId?.let { knownTokensByChain[it]?.get(lower)?.symbol } ?: allKnownSymbols[lower]
    }

    @JvmStatic
    fun nativeSymbol(chainId: Long?): String = chainId?.let { nativeSymbols[it] } ?: "原生币"

    @JvmStatic
    fun chainName(chainId: Long?): String = chainId?.let { chainNames[it] ?: "链 $it" } ?: ""

    @JvmStatic
    fun chainIdFromName(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        return nameToChainId[raw.trim().lowercase(Locale.ROOT)]
    }

    @JvmStatic
    fun chainIdFromExplorerUrl(url: String?): Long? {
        if (url.isNullOrBlank()) return null
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase(Locale.ROOT)?.removePrefix("www.") ?: return null
        if (host == "oklink.com") {
            val path = uri.path.orEmpty().lowercase(Locale.ROOT)
            return when {
                path.contains("/xlayer") || path.contains("/x-layer") -> 196L
                path.contains("/bsc") -> 56L
                path.contains("/eth") -> 1L
                path.contains("/base") -> 8453L
                path.contains("/arbitrum") -> 42161L
                path.contains("/avax") -> 43114L
                else -> 196L
            }
        }
        return explorerHostToChainId[host]
    }

    @JvmStatic
    fun explorerTxUrl(chainId: Long?, txHash: String): String {
        if (txHash.isBlank()) return ""
        val base = chainId?.let { explorerBaseByChain[it] } ?: return ""
        return "$base/tx/$txHash"
    }

    @JvmStatic
    fun explorerAddressUrl(chainId: Long?, address: String): String {
        if (address.isBlank()) return ""
        val base = chainId?.let { explorerBaseByChain[it] } ?: return ""
        return "$base/address/$address"
    }

    @JvmStatic
    fun explorerTokenUrl(chainId: Long?, token: String): String {
        if (token.isBlank()) return ""
        val base = chainId?.let { explorerBaseByChain[it] } ?: return ""
        return "$base/token/$token"
    }

    @JvmStatic
    fun dexScreenerUrl(chainId: Long?, token: String): String {
        if (token.isBlank()) return ""
        val slug = chainId?.let { dexScreenerSlugs[it] } ?: return ""
        return "https://dexscreener.com/$slug/$token"
    }
}
