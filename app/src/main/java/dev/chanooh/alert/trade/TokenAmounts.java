package dev.chanooh.alert.trade;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;

/** Exact conversion between displayed token quantities and EVM atomic units. */
public final class TokenAmounts {
    public static final BigInteger MAX_UINT256 = BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE);

    private TokenAmounts() {}

    public static BigInteger parse(String input, int decimals) {
        checkDecimals(decimals);
        if (input == null || !input.matches("[0-9]+(?:\\.[0-9]+)?")) {
            throw new IllegalArgumentException("Invalid token amount");
        }
        try {
            BigInteger units = new BigDecimal(input).movePointRight(decimals)
                    .setScale(0, RoundingMode.UNNECESSARY).toBigIntegerExact();
            checkUnits(units);
            return units;
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException("Amount exceeds token precision", ex);
        }
    }

    public static String format(BigInteger units, int decimals) {
        checkDecimals(decimals);
        checkUnits(units);
        return new BigDecimal(units, decimals).stripTrailingZeros().toPlainString();
    }

    private static void checkDecimals(int decimals) {
        if (decimals < 0 || decimals > 255) {
            throw new IllegalArgumentException("Invalid token decimals");
        }
    }

    private static void checkUnits(BigInteger units) {
        if (units == null || units.signum() < 0 || units.compareTo(MAX_UINT256) > 0) {
            throw new IllegalArgumentException("Amount outside uint256 range");
        }
    }
}
