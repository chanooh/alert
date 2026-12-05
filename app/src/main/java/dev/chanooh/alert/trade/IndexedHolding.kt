package dev.chanooh.alert.trade

import java.math.BigDecimal

internal object IndexedHolding {
    fun from(address: String, raw: String?, formatted: String?, decimals: String?, symbol: String?, price: String?): Holding? {
        val token = runCatching { EvmAbi.address(address) }.getOrNull() ?: return null
        if (token == NATIVE || token == "0x" + "ee".repeat(20)) return null
        val units = raw?.takeIf { it.matches(Regex("[0-9]{1,78}")) }?.toBigIntegerOrNull()
        if (units != null && units > TokenAmounts.MAX_UINT256) return null
        if (units != null && units.signum() <= 0) return null
        val precision = decimals?.toIntOrNull()?.takeIf { it in 0..255 }
        val display = when {
            units != null && precision != null -> TokenAmounts.format(units, precision)
            formatted != null && formatted.matches(Regex("[0-9]{1,100}(?:\\.[0-9]{1,255})?")) -> formatted
            else -> return null
        }
        val quantity = display.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } ?: return null
        val name = symbol.orEmpty().replace(Regex("[\\p{C}]"), "").take(24).ifBlank { token.take(10) }
        val priceValue = price?.takeIf { it.length <= 64 }?.toBigDecimalOrNull()
            ?.takeIf { it > BigDecimal.ZERO && it.precision() <= 64 && it.scale() in -255..255 }
        return Holding(token, name, "$display $name", priceValue?.multiply(quantity))
    }
}
