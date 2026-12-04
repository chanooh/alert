package dev.chanooh.alert.security

import dev.chanooh.alert.alert.AlertEvent
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import java.util.Base64
import org.json.JSONObject

object AlertVerifier {
    /** Must match the server's bounded MQTT retry lifetime. */
    private const val MAX_DELIVERY_AGE_MS = 24 * 60 * 60 * 1000L
    private const val MAX_FUTURE_SKEW_MS = 5 * 60 * 1000L

    fun verify(
        event: AlertEvent,
        expectedDeviceId: String,
        secret: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (expectedDeviceId.isBlank() || secret.isBlank()) return false
        if (event.deviceId != expectedDeviceId) return false
        // Delivery can legitimately be delayed by a dead network or deep Doze.
        // Reject unsigned/tampered data as before, but accept a valid server event
        // throughout the same 24-hour retry window the server promises. Future
        // timestamps remain tightly bounded to prevent replay-window extension.
        val age = nowMillis - event.createdAt
        if (age > MAX_DELIVERY_AGE_MS || age < -MAX_FUTURE_SKEW_MS) return false

        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val expected = mac.doFinal(event.canonical().toByteArray(Charsets.UTF_8)).toHex()
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.US_ASCII),
            event.signature.lowercase().toByteArray(Charsets.US_ASCII)
        )
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    // Call only after the original envelope has passed verify().
    internal fun verifiedWalletEvent(event: AlertEvent, secret: String): JSONObject? {
        val blob = event.walletEvent?.takeIf { it.length in 1..10923 } ?: return null
        val signature = event.walletEventSignature?.takeIf { it.matches(Regex("[a-fA-F0-9]{64}")) } ?: return null
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val expected = mac.doFinal("wm-event-v1\n${event.signature.lowercase()}\n$blob".toByteArray(Charsets.UTF_8)).toHex()
        if (!MessageDigest.isEqual(expected.toByteArray(Charsets.US_ASCII), signature.lowercase().toByteArray(Charsets.US_ASCII))) return null
        return runCatching {
            val bytes = Base64.getUrlDecoder().decode(blob)
            if (bytes.size > 8192) null
            else JSONObject(String(bytes, Charsets.UTF_8)).takeIf { it.optInt("version") == 1 }
        }.getOrNull()
    }
}
