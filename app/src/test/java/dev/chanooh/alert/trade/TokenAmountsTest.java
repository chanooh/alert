package dev.chanooh.alert.trade;

import org.junit.Test;
import java.math.BigInteger;
import static org.junit.Assert.*;

public class TokenAmountsTest {
    @Test public void exactConversion() {
        assertEquals(new BigInteger("1234567"), TokenAmounts.parse("1.234567", 6));
        assertEquals("1.234567", TokenAmounts.format(new BigInteger("1234567"), 6));
        assertEquals("0.000000000000000001", TokenAmounts.format(BigInteger.ONE, 18));
        assertEquals(BigInteger.ONE, TokenAmounts.parse("0.000000000000000001", 18));
        assertEquals(BigInteger.ONE, TokenAmounts.parse("1.000", 0));
    }

    @Test public void rejectsInvalidAmounts() {
        for (String input : new String[] {"-1", "1e18", "", ".1", "1.", " 1", "0.0000001"}) {
            try { TokenAmounts.parse(input, 6); fail(input); }
            catch (IllegalArgumentException expected) { }
        }
        assertEquals(TokenAmounts.MAX_UINT256, TokenAmounts.parse(TokenAmounts.MAX_UINT256.toString(), 0));
        try { TokenAmounts.parse(TokenAmounts.MAX_UINT256.add(BigInteger.ONE).toString(), 0); fail(); }
        catch (IllegalArgumentException expected) { }
    }
}
