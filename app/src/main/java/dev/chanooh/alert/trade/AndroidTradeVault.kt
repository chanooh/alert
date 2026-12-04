package dev.chanooh.alert.trade

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Stores the imported EVM key encrypted by a device-local Android Keystore key. */
class AndroidTradeVault(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val keystore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private var sessionKey: ByteArray? = null

    @Synchronized fun isConfigured(): Boolean = prefs.contains("iv") && prefs.contains("ciphertext")

    @Synchronized fun importWalletVault(envelope: ByteArray, unlockKey: ByteArray) {
        val privateKey = WalletVaultImport.decrypt(envelope, unlockKey)
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateDeviceKey())
            cipher.updateAAD(AAD)
            val ciphertext = cipher.doFinal(privateKey)
            check(prefs.edit()
                .putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .putString("ciphertext", Base64.encodeToString(ciphertext, Base64.NO_WRAP))
                .commit()) { "Could not save wallet" }
            sessionKey?.fill(0)
            sessionKey = privateKey.copyOf()
        } finally { privateKey.fill(0) }
    }

    @Synchronized fun unlock() {
        if (sessionKey != null) return
        val iv = prefs.getString("iv", null) ?: error("Wallet not configured")
        val ciphertext = prefs.getString("ciphertext", null) ?: error("Wallet not configured")
        val deviceKey = keystore.getKey(ALIAS, null) as? SecretKey ?: error("Wallet device key unavailable")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, deviceKey, GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        cipher.updateAAD(AAD)
        val clear = cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP))
        if (clear.size != 32) {
            clear.fill(0)
            error("Invalid stored wallet")
        }
        sessionKey = clear
    }

    @Synchronized fun <T> withUnlockedKey(action: (ByteArray) -> T): T {
        val copy = (sessionKey ?: error("Wallet is locked")).copyOf()
        try { return action(copy) } finally { copy.fill(0) }
    }

    @Synchronized fun lock() {
        sessionKey?.fill(0)
        sessionKey = null
    }

    private fun getOrCreateDeviceKey(): SecretKey {
        (keystore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        check(!isConfigured()) { "Wallet device key unavailable" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
            generateKey()
        }
    }

    private companion object {
        const val PREFS = "alert_trade_wallet_v1"
        const val ALIAS = "alert-trade-wallet-v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        val AAD = "alert-trade-wallet-v1".toByteArray(Charsets.UTF_8)
    }
}
