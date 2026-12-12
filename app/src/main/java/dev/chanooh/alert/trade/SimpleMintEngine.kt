package dev.chanooh.alert.trade

import java.math.BigInteger
import java.util.Locale

internal data class SimpleMintPlan(
    val chainId: Long,
    val txHash: String,
    val to: String,
    val selector: String,
    val methodSignature: String,
    val methodArgsSummary: String,
    val valueWei: BigInteger,
    val valueFormatted: String,
    val nativeSymbol: String,
    val replayable: Boolean,
    val mode: String,
    val replayData: String,
    val replacedWalletCount: Int,
    val simOk: Boolean,
    val simError: String,
    val reason: String
)

internal data class MintCalldataInspection(
    val replayable: Boolean,
    val mode: String,
    val replayData: String,
    val replacedWalletCount: Int,
    val reason: String
)

internal object SimpleMintEngine {
    private val HEX_DATA = Regex("^0x(?:[0-9a-fA-F]{2})+$")
    private val ADDRESS_RE = Regex("^0x[0-9a-fA-F]{40}$")
    private val PADDED_ADDR_RE = Regex("^0{24}[0-9a-f]{40}$")
    private val MAX_SMALL_UINT = BigInteger("ffffffffffffffff", 16)
    private val MIN_ADDR = BigInteger("ffff", 16)

    private fun isSimpleStaticWord(wordHex: String): Boolean {
        val v = BigInteger(wordHex, 16)
        if (v <= MAX_SMALL_UINT) return true
        if (PADDED_ADDR_RE.matches(wordHex) && v > MIN_ADDR) return true
        return false
    }

    fun inspectCalldata(
        input: String,
        sourceFrom: String,
        monitoredWallet: String,
        myAddress: String?,
        signature: String,
        to: String = ""
    ): MintCalldataInspection {
        if (!HEX_DATA.matches(input) || input.length < 10) {
            return MintCalldataInspection(false, "invalid", "", 0, "交易无有效 calldata")
        }
        val selector = input.take(10).lowercase(Locale.ROOT)
        val body = input.drop(10).lowercase(Locale.ROOT)
        val sourceSet = listOf(sourceFrom, monitoredWallet)
            .filter { ADDRESS_RE.matches(it) }
            .map { it.lowercase(Locale.ROOT) }
            .toSet()
        val allowedStaticAddrs = buildSet {
            add("0x0000000000000000000000000000000000000000")
            if (ADDRESS_RE.matches(to)) add(to.lowercase(Locale.ROOT))
            if (myAddress != null && ADDRESS_RE.matches(myAddress)) add(myAddress.lowercase(Locale.ROOT))
        }
        val myWord = myAddress?.takeIf { ADDRESS_RE.matches(it) }
            ?.lowercase(Locale.ROOT)?.removePrefix("0x")?.padStart(64, '0')

        // Block decoded signatures containing bytes / dynamic proof arrays
        if (signature.isNotBlank()) {
            val paramStr = signature.substringAfter('(', "").substringBeforeLast(')', "").trim()
            if (paramStr.isNotEmpty()) {
                val types = paramStr.split(',').map { it.trim().lowercase(Locale.ROOT) }
                if (types.any { it.contains("bytes") && !it.matches(Regex("^bytes(1|2|4|8|16)$")) || it.contains("[]") || it.contains('(') }) {
                    return MintCalldataInspection(false, "proof-blocked", "", 0, "参数含默克尔证明/链下签名或动态编码，不支持直接构造")
                }
            }
        }

        if (body.isEmpty()) {
            return MintCalldataInspection(true, "zero-arg", selector, 0, "")
        }

        if (body.length % 64 != 0 || body.length > 64 * 4) {
            return MintCalldataInspection(false, "complex-calldata", "", 0, "Calldata 过长或含动态编码结构（疑似白单/签名），暂不支持直接构造")
        }

        val words = body.chunked(64)
        val allStaticDecoded = signature.isNotBlank() && signature.substringAfter('(', "").substringBeforeLast(')', "")
            .split(',').map { it.trim().lowercase(Locale.ROOT) }
            .let { types -> types.size == words.size && types.all { it.matches(Regex("^(uint\\d*|int\\d*|address|bool)$")) } }

        if (!allStaticDecoded) {
            for (i in 0..(words.size - 3)) {
                val off = BigInteger(words[i], 16)
                val minOff = BigInteger.valueOf((i + 1) * 32L)
                if (off >= minOff && off.mod(BigInteger.valueOf(32)) == BigInteger.ZERO) {
                    val offIdx = off.divide(BigInteger.valueOf(32)).toInt()
                    if (offIdx > i && offIdx <= words.size - 2) {
                        val arrLen = BigInteger(words[offIdx], 16)
                        if (arrLen >= BigInteger.ONE && BigInteger.valueOf((offIdx + 1).toLong()) + arrLen == BigInteger.valueOf(words.size.toLong())) {
                            return MintCalldataInspection(false, "dynamic-array", "", 0, "检测到动态数组参数（疑似批量转账/白单数组），不支持直接构造跟打")
                        }
                    }
                }
            }
            if (!words.all(::isSimpleStaticWord)) {
                return MintCalldataInspection(false, "proof-blocked", "", 0, "参数含 32 字节哈希/签名等非常量字段，不支持直接构造")
            }
        }

        var replaced = 0
        val outWords = ArrayList<String>(words.size)
        for (word in words) {
            if (PADDED_ADDR_RE.matches(word) && BigInteger(word, 16) > MIN_ADDR) {
                val addr = "0x" + word.substring(24)
                if (addr in sourceSet) {
                    if (myWord != null) {
                        replaced += 1
                        outWords.add(myWord)
                    } else {
                        outWords.add(word)
                    }
                    continue
                }
                if (addr !in allowedStaticAddrs) {
                    return MintCalldataInspection(
                        false,
                        "third-party-address",
                        "",
                        0,
                        "参数含第三方地址 ${addr.take(6)}…${addr.takeLast(4)}（疑似转账/归集而非公开 Mint），已拦截防止误发给他人"
                    )
                }
            }
            outWords.add(word)
        }
        return MintCalldataInspection(
            replayable = true,
            mode = if (replaced > 0) "wallet-rewritten" else "static-replay",
            replayData = selector + outWords.joinToString(""),
            replacedWalletCount = replaced,
            reason = ""
        )
    }

    fun analyze(
        profile: TradeChainProfile,
        digest: EvmTransactionDigest,
        myAddress: String?,
        signature: String,
        argsSummary: String,
        rpc: EvmWalletRpc
    ): SimpleMintPlan? {
        val to = digest.target?.takeIf { it.isNotBlank() } ?: return null
        val input = digest.calldata.orEmpty()
        if (input.length < 10) return null
        val valueWei = digest.nativeValue.abs()
        val valueFormatted = TokenAmounts.format(valueWei, profile.decimals)
        val hasMintLog = digest.nftContracts.isNotEmpty()
        val hasMintFn = signature.matches(Regex("(?i)^(mint|publicMint|freeMint|safeMint|batchMint|mintBatch|mintTo|mintNFT|mintPublic|mintTokens|mintMany|mintWithETH|reserve|reserveMint|claim|claimNFT|claimMint|contribute|purchase)\\(.*"))
        var inspection = inspectCalldata(
            input = input,
            sourceFrom = digest.sender.orEmpty(),
            monitoredWallet = digest.wallet.orEmpty(),
            myAddress = myAddress,
            signature = signature,
            to = to
        )
        if (inspection.replayable && !hasMintLog && !hasMintFn) {
            inspection = MintCalldataInspection(
                false,
                "non-mint",
                "",
                0,
                "原交易无 Mint/Claim 日志且未匹配 Mint 方法（可能是转账/分发/自定义交互），不提供 Mint 跟打"
            )
        }

        var simOk = false
        var simError = ""
        if (inspection.replayable && !myAddress.isNullOrBlank()) {
            try {
                rpc.view(myAddress, to, inspection.replayData, valueWei)
                simOk = true
            } catch (e: Exception) {
                simOk = false
                simError = (e.message ?: "eth_call 模拟回滚").take(120)
            }
        } else if (inspection.replayable) {
            simError = "解锁钱包后可自动模拟 eth_call"
        }

        return SimpleMintPlan(
            chainId = profile.id,
            txHash = digest.transactionHash.orEmpty(),
            to = to,
            selector = digest.selector.orEmpty(),
            methodSignature = signature,
            methodArgsSummary = argsSummary,
            valueWei = valueWei,
            valueFormatted = valueFormatted,
            nativeSymbol = profile.symbol,
            replayable = inspection.replayable,
            mode = inspection.mode,
            replayData = inspection.replayData,
            replacedWalletCount = inspection.replacedWalletCount,
            simOk = simOk,
            simError = simError,
            reason = inspection.reason
        )
    }
}
