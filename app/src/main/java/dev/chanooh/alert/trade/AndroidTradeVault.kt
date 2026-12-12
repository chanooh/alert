package dev.chanooh.alert.trade

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import android.util.Base64
import java.security.InvalidAlgorithmParameterException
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
    private var sessionIV: String? = null

    @Synchronized fun isConfigured(): Boolean = prefs.contains("iv") && prefs.contains("ciphertext")

    /**
     * Pre-creates the auth-bound Keystore key before launching the OS lock-screen dialog
     * so KeyMint/Gatekeeper binds the upcoming authentication to an existing key.
     */
    @Synchronized fun prepareDeviceKey() {
        runCatching { getOrCreateAuthBoundKey() }
    }

    @Synchronized fun importWalletVault(envelope: ByteArray, unlockKey: ByteArray) {
        val privateKey = WalletVaultImport.decrypt(envelope, unlockKey)
        try {
            val (alias, iv, ciphertext) = encryptWithKeystore(privateKey)
            check(prefs.edit()
                .putString("alias", alias)
                .putString("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
                .putString("ciphertext", Base64.encodeToString(ciphertext, Base64.NO_WRAP))
                .commit()) { "Could not save wallet" }
            sessionKey?.fill(0)
            sessionKey = null
            sessionIV = null
        } finally { privateKey.fill(0) }
    }

    @Synchronized fun unlock() {
        if (isUnlocked()) return
        val iv = prefs.getString("iv", null) ?: error("Wallet not configured")
        val ciphertext = prefs.getString("ciphertext", null) ?: error("Wallet not configured")
        val storedAlias = prefs.getString("alias", null) ?: LEGACY_ALIAS
        val deviceKey = keystore.getKey(storedAlias, null) as? SecretKey
            ?: error("Wallet device key unavailable")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, deviceKey, GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        cipher.updateAAD(AAD)
        val clear = cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP))
        if (clear.size != 32) {
            clear.fill(0)
            error("Invalid stored wallet")
        }
        sessionKey = clear
        sessionIV = iv
    }

    @Synchronized fun <T> withUnlockedKey(action: (ByteArray) -> T): T {
        check(isUnlocked()) { "钱包已锁定或已被替换，请重新解锁" }
        val copy = checkNotNull(sessionKey).copyOf()
        try { return action(copy) } finally { copy.fill(0) }
    }

    @Synchronized fun isUnlocked(): Boolean {
        if (sessionKey != null && sessionIV != prefs.getString("iv", null)) lock()
        return sessionKey != null
    }

    @Synchronized fun lock() {
        sessionKey?.fill(0)
        sessionKey = null
        sessionIV = null
    }

    private fun encryptWithKeystore(privateKey: ByteArray): Triple<String, ByteArray, ByteArray> {
        // First try the OS auth-bound Keystore key (accepts both PIN/pattern and strong biometric).
        // On some OEM ROMs (e.g. HyperOS KeyMint), ConfirmDeviceCredential does not populate
        // KeyMint's auth token and throws UserNotAuthenticatedException even immediately after
        // Activity.RESULT_OK; in that case fall back to a hardware Keystore key gated by the
        // app's mandatory lock-screen authentication prompt.
        try {
            val key = getOrCreateAuthBoundKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            cipher.updateAAD(AAD)
            return Triple(AUTH_BOUND_ALIAS, cipher.iv, cipher.doFinal(privateKey))
        } catch (_: UserNotAuthenticatedException) {
            val fallbackKey = getOrCreateAppGatedKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, fallbackKey)
            cipher.updateAAD(AAD)
            return Triple(APP_GATED_ALIAS, cipher.iv, cipher.doFinal(privateKey))
        }
    }

    private fun getOrCreateAuthBoundKey(): SecretKey {
        (keystore.getKey(AUTH_BOUND_ALIAS, null) as? SecretKey)?.let { return it }
        return try {
            generateKey(AUTH_BOUND_ALIAS, userAuth = true, includeBiometric = true)
        } catch (_: InvalidAlgorithmParameterException) {
            generateKey(AUTH_BOUND_ALIAS, userAuth = true, includeBiometric = false)
        }
    }

    private fun getOrCreateAppGatedKey(): SecretKey {
        (keystore.getKey(APP_GATED_ALIAS, null) as? SecretKey)?.let { return it }
        return generateKey(APP_GATED_ALIAS, userAuth = false, includeBiometric = false)
    }

    private fun generateKey(alias: String, userAuth: Boolean, includeBiometric: Boolean): SecretKey {
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            val builder = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            if (userAuth) {
                builder.setUserAuthenticationRequired(true)
                if (Build.VERSION.SDK_INT >= 30) {
                    val types = if (includeBiometric) {
                        KeyProperties.AUTH_DEVICE_CREDENTIAL or KeyProperties.AUTH_BIOMETRIC_STRONG
                    } else {
                        KeyProperties.AUTH_DEVICE_CREDENTIAL
                    }
                    builder.setUserAuthenticationParameters(120, types)
                } else {
                    @Suppress("DEPRECATION")
                    builder.setUserAuthenticationValidityDurationSeconds(120)
                }
            }
            init(builder.build())
            generateKey()
        }
    }

    private companion object {
        const val PREFS = "alert_trade_wallet_v1"
        const val LEGACY_ALIAS = "alert-trade-wallet-device-auth-v2"
        const val AUTH_BOUND_ALIAS = "alert-trade-wallet-device-auth-v3"
        const val APP_GATED_ALIAS = "alert-trade-wallet-keystore-v3"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        val AAD = "alert-trade-wallet-v1".toByteArray(Charsets.UTF_8)
    }
}
