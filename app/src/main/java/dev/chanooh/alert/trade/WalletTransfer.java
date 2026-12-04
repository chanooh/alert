package dev.chanooh.alert.trade;

import org.json.JSONException;
import org.json.JSONObject;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/** Reads the password-encrypted EVM transfer format produced on the Mac. */
public final class WalletTransfer {
    private static final int ITERATIONS = 600_000;
    private static final byte[] AAD = "alert-wallet-export:v1:evm".getBytes(StandardCharsets.UTF_8);
    private static final BigInteger ORDER = new BigInteger("fffffffffffffffffffffffffffffffebaaedce6af48a03bbfd25e8cd0364141", 16);
    private WalletTransfer() {}

    public static byte[] decrypt(String json, char[] password) throws GeneralSecurityException {
        if (json == null || json.length() > 4096 || password == null || password.length == 0 || password.length > 1024) throw new GeneralSecurityException("Invalid wallet export");
        PBEKeySpec spec = null;
        byte[] key = null;
        try {
            JSONObject data = new JSONObject(json);
            if (data.getInt("version") != 1 || !"evm".equals(data.getString("kind")) || !"pbkdf2-sha256".equals(data.getString("kdf")) || data.getInt("iterations") != ITERATIONS) throw new GeneralSecurityException("Unsupported wallet export");
            byte[] salt = decode(data.getString("salt"), 16);
            byte[] iv = decode(data.getString("iv"), 12);
            byte[] ciphertext = decode(data.getString("ciphertext"), 48);
            spec = new PBEKeySpec(password, salt, ITERATIONS, 256);
            key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            cipher.updateAAD(AAD);
            byte[] secret = cipher.doFinal(ciphertext);
            BigInteger value = new BigInteger(1, secret);
            if (secret.length != 32 || value.signum() == 0 || value.compareTo(ORDER) >= 0) {
                Arrays.fill(secret, (byte) 0);
                throw new GeneralSecurityException("Invalid wallet key");
            }
            return secret;
        } catch (JSONException | IllegalArgumentException e) {
            throw new GeneralSecurityException("Invalid wallet export");
        } finally {
            if (spec != null) spec.clearPassword();
            if (key != null) Arrays.fill(key, (byte) 0);
        }
    }

    private static byte[] decode(String value, int length) throws GeneralSecurityException {
        try {
            byte[] bytes = Base64.getDecoder().decode(value);
            if (bytes.length != length || !Base64.getEncoder().encodeToString(bytes).equals(value)) throw new GeneralSecurityException("Invalid wallet export");
            return bytes;
        } catch (IllegalArgumentException e) { throw new GeneralSecurityException("Invalid wallet export"); }
    }
}
