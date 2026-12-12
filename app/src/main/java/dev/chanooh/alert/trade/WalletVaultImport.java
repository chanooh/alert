package dev.chanooh.alert.trade;

import org.json.JSONException;
import org.json.JSONObject;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Imports only the EVM key from a tttbot WalletVault v1 envelope. */
public final class WalletVaultImport {
    public static final int MAX_ENVELOPE_BYTES = 1024 * 1024;
    private static final byte[] AAD = "tttbot-wallet-vault-v1".getBytes(StandardCharsets.UTF_8);
    private static final BigInteger ORDER = new BigInteger("fffffffffffffffffffffffffffffffebaaedce6af48a03bbfd25e8cd0364141", 16);
    private WalletVaultImport() {}

    public static byte[] decrypt(byte[] envelope, byte[] unlockKey) throws GeneralSecurityException {
        if (envelope == null || envelope.length == 0 || envelope.length > MAX_ENVELOPE_BYTES || unlockKey == null || unlockKey.length != 32) throw new GeneralSecurityException("Invalid WalletVault files");
        byte[] clear = null;
        try {
            JSONObject data = new JSONObject(new String(envelope, StandardCharsets.UTF_8));
            if (data.getInt("version") != 1 || !"aes-256-gcm".equals(data.getString("algorithm"))) throw new GeneralSecurityException("Unsupported WalletVault format");
            byte[] iv = decode(data.getString("iv"), 12);
            byte[] tag = decode(data.getString("tag"), 16);
            byte[] ciphertext = decode(data.getString("data"), -1);
            if (ciphertext.length > MAX_ENVELOPE_BYTES) throw new GeneralSecurityException("Invalid WalletVault files");
            byte[] combined = Arrays.copyOf(ciphertext, ciphertext.length + tag.length);
            System.arraycopy(tag, 0, combined, ciphertext.length, tag.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(unlockKey, "AES"), new GCMParameterSpec(128, iv));
            cipher.updateAAD(AAD);
            clear = cipher.doFinal(combined);
            JSONObject values = new JSONObject(new String(clear, StandardCharsets.UTF_8));
            String hex = values.getString("PRIVATE_KEY");
            if (hex.startsWith("0x")) hex = hex.substring(2);
            if (!hex.matches("[0-9a-fA-F]{64}")) throw new GeneralSecurityException("Invalid EVM wallet key");
            BigInteger value = new BigInteger(hex, 16);
            if (value.signum() == 0 || value.compareTo(ORDER) >= 0) throw new GeneralSecurityException("Invalid EVM wallet key");
            byte[] key = new byte[32];
            for (int i = 0; i < 32; i++) key[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
            return key;
        } catch (JSONException | IllegalArgumentException e) {
            throw new GeneralSecurityException("Invalid WalletVault files");
        } finally { if (clear != null) Arrays.fill(clear, (byte) 0); }
    }

    private static byte[] decode(String value, int expectedLength) throws GeneralSecurityException {
        try {
            byte[] result = Base64.getDecoder().decode(value);
            if ((expectedLength >= 0 && result.length != expectedLength) || !Base64.getEncoder().encodeToString(result).equals(value)) throw new GeneralSecurityException("Invalid WalletVault files");
            return result;
        } catch (IllegalArgumentException e) { throw new GeneralSecurityException("Invalid WalletVault files"); }
    }
}
