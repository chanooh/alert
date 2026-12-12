package dev.chanooh.alert.security

import dev.chanooh.alert.alert.AlertEvent
import dev.chanooh.alert.alert.AlertLevel
import dev.chanooh.alert.alert.AlertTradeContext
import dev.chanooh.alert.alert.walletEventSummary
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class AlertVerifierTest {
    @Test
    fun walletEventFixtureUsesOnlyIndependentlyVerifiedData() {
        val fixture = requireNotNull(javaClass.getResourceAsStream("/wallet-event-v1.json")).use { it.readBytes() }
        val event = AlertEvent.fromJson(fixture)
        assertTrue(AlertVerifier.verify(event, "device-1", "test-secret", 1710000000000L))
        val verified = requireNotNull(AlertVerifier.verifiedWalletEvent(event, "test-secret"))
        assertTrue(requireNotNull(walletEventSummary(verified)).contains("1.23 BNB"))
        val tampered = event.copy(walletEvent = event.walletEvent + "x")
        assertTrue(AlertVerifier.verify(tampered, "device-1", "test-secret", 1710000000000L))
        assertNull(AlertVerifier.verifiedWalletEvent(tampered, "test-secret"))
    }
    @Test
    fun acceptsServerTradeVectorAndRejectsTampering() {
        val trade = AlertTradeContext(
            version = 1, chainId = 33002, txHash = "0x" + "a".repeat(64),
            wallet = "0x" + "b".repeat(40), token = "0x" + "c".repeat(40),
            target = "", kind = "curve-candidate"
        )
        val event = AlertEvent(
            id = "id", deviceId = "device", level = AlertLevel.WARNING, createdAt = 1,
            title = "title", message = "message",
            signature = "3b0baa563069d161883ee2e207511a88dd5b091843d5b938b0ec6eab62910c8b",
            trade = trade
        )
        assertTrue(AlertVerifier.verify(event, "device", "secret", 1))
        assertFalse(AlertVerifier.verify(event.copy(trade = trade.copy(chainId = 56)), "device", "secret", 1))
        assertFalse(AlertVerifier.verify(event.copy(trade = trade.copy(target = "0x" + "d".repeat(40))), "device", "secret", 1))
    }

    @Test
    fun acceptsMatchingDeviceAndSignature() {
        val event = signedEvent(deviceId = "device-test", secret = "test-secret")
        assertTrue(AlertVerifier.verify(event, "device-test", "test-secret"))
    }

    @Test
    fun rejectsWrongDeviceOrSignature() {
        val event = signedEvent(deviceId = "device-test", secret = "test-secret")
        assertFalse(AlertVerifier.verify(event, "other-device", "test-secret"))
        assertFalse(AlertVerifier.verify(event.copy(signature = "00".repeat(32)), "device-test", "test-secret"))
    }

    @Test
    fun acceptsValidEventDelayedWithinServerRetryWindow() {
        val now = System.currentTimeMillis()
        val event = signedEvent(
            deviceId = "device-test",
            secret = "test-secret",
            createdAt = now - 23 * 60 * 60 * 1000L
        )
        assertTrue(AlertVerifier.verify(event, "device-test", "test-secret", now))
    }

    @Test
    fun rejectsExpiredOrFarFutureEvent() {
        val now = System.currentTimeMillis()
        val expired = signedEvent(
            deviceId = "device-test",
            secret = "test-secret",
            createdAt = now - 24 * 60 * 60 * 1000L - 1
        )
        val future = signedEvent(
            deviceId = "device-test",
            secret = "test-secret",
            createdAt = now + 5 * 60 * 1000L + 1
        )
        assertFalse(AlertVerifier.verify(expired, "device-test", "test-secret", now))
        assertFalse(AlertVerifier.verify(future, "device-test", "test-secret", now))
    }

    private fun signedEvent(
        deviceId: String,
        secret: String,
        createdAt: Long = System.currentTimeMillis()
    ): AlertEvent {
        val unsigned = AlertEvent(
            id = "evt-test",
            deviceId = deviceId,
            level = AlertLevel.CRITICAL,
            title = "Critical test",
            message = "Signed payload",
            createdAt = createdAt,
            signature = ""
        )
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val signature = mac.doFinal(unsigned.canonical().toByteArray(Charsets.UTF_8))
            .joinToString("") { String.format(Locale.US, "%02x", it.toInt() and 0xff) }
        return unsigned.copy(signature = signature)
    }
}
