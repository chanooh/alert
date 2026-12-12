package dev.chanooh.alert.trade

import org.junit.Assert.*
import org.junit.Test
import java.math.BigInteger

class IndexedHoldingTest {
    private val token = "0x" + "12".repeat(20)

    @Test fun usesExactRawUnitsAndValueWhenDecimalsAvailable() {
        val holding = requireNotNull(IndexedHolding.from(token, "1234567", "99", "6", "USDC", "1.00"))
        assertEquals("1.234567 USDC", holding.balance)
        assertEquals("1.23456700", holding.usd.toString())
    }

    @Test fun acceptsFormattedBalanceWithoutRawUnitsOrDecimals() {
        val holding = requireNotNull(IndexedHolding.from(token, "", "0.123456789123456789", "", "TOKEN", "2"))
        assertEquals("0.123456789123456789 TOKEN", holding.balance)
        assertEquals("0.246913578246913578", holding.usd.toString())
        assertNull(IndexedHolding.from(token, "0", "1", "", "TOKEN", "2"))
        assertNull(IndexedHolding.from(token, BigInteger.ONE.shiftLeft(256).toString(), "1", "", "TOKEN", "2"))
        assertNull(IndexedHolding.from(token, "1", "0", "", "TOKEN", "2"))
    }

    @Test fun keepsUnpricedHoldingWithoutInventingValue() {
        val holding = requireNotNull(IndexedHolding.from(token, "1", "", "18", "TOKEN", "1e99999999"))
        assertNull(holding.usd)
    }
}
