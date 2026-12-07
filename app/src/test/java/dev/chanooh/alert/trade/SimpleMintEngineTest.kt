package dev.chanooh.alert.trade

import org.junit.Assert.*
import org.junit.Test
import java.math.BigInteger

class SimpleMintEngineTest {
    private val sourceWallet = "0x" + "11".repeat(20)
    private val myWallet = "0x" + "22".repeat(20)

    @Test
    fun supportsZeroArgStaticAndWalletRewrittenMintsAndBlocksMerkleProofs() {
        // 1. Zero-arg reserve()
        val reserveSel = EvmAbi.call("reserve()")
        val zero = SimpleMintEngine.inspectCalldata(reserveSel, sourceWallet, sourceWallet, myWallet, "reserve()")
        assertTrue(zero.replayable)
        assertEquals("zero-arg", zero.mode)
        assertEquals(reserveSel, zero.replayData)

        // 2. Static mint(uint256)
        val mintQty = EvmAbi.call("mint(uint256)", EvmAbi.uint(BigInteger.valueOf(5)))
        val staticMint = SimpleMintEngine.inspectCalldata(mintQty, sourceWallet, sourceWallet, myWallet, "mint(uint256)")
        assertTrue(staticMint.replayable)
        assertEquals("static-replay", staticMint.mode)
        assertEquals(mintQty, staticMint.replayData)

        // 3. Wallet-rewritten mint(address,uint256)
        val mintTo = EvmAbi.call("mint(address,uint256)", EvmAbi.addr(sourceWallet), EvmAbi.uint(BigInteger.valueOf(2)))
        val expectedTo = EvmAbi.call("mint(address,uint256)", EvmAbi.addr(myWallet), EvmAbi.uint(BigInteger.valueOf(2)))
        val rewritten = SimpleMintEngine.inspectCalldata(mintTo, sourceWallet, sourceWallet, myWallet, "mint(address,uint256)")
        assertTrue(rewritten.replayable)
        assertEquals("wallet-rewritten", rewritten.mode)
        assertEquals(1, rewritten.replacedWalletCount)
        assertEquals(expectedTo, rewritten.replayData)

        // 4. Merkle proof blocked
        val blocked = SimpleMintEngine.inspectCalldata(
            EvmAbi.call("whitelistMint(uint256,bytes32[])") + "00".repeat(96),
            sourceWallet, sourceWallet, myWallet, "whitelistMint(uint256,bytes32[])"
        )
        assertFalse(blocked.replayable)
        assertEquals("proof-blocked", blocked.mode)
    }

    @Test
    fun catalogRecognizesMintFunctionsAndFormatsStaticArgs() {
        val catalog = TradeCatalog("""{"version":1,"entries":[]}""")
        val data = EvmAbi.call("mint(address,uint256)", EvmAbi.addr(sourceWallet), EvmAbi.uint(BigInteger.valueOf(3)))
        val sig = catalog.resolveSignature(data.take(10), data, allowRemote = false)
        assertEquals("mint(address,uint256)", sig)
        assertEquals("0x1111…1111, 3", catalog.formatStaticArgsSummary(sig, data))
    }
}
