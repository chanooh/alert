package dev.chanooh.alert.trade;

import org.json.JSONObject;
import org.junit.Test;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;
import static org.junit.Assert.*;

public class WalletVaultImportTest {
    private byte[] fixture() throws Exception {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("wallet-vault-v1-test.json")) {
            assertNotNull(in);
            return in.readAllBytes();
        }
    }

    @Test public void importsRealWalletVaultFormat() throws Exception {
        byte[] unlock = new byte[32];
        Arrays.fill(unlock, (byte) 1);
        byte[] key = WalletVaultImport.decrypt(fixture(), unlock);
        assertEquals(32, key.length);
        for (int i = 0; i < 31; i++) assertEquals(0, key[i]);
        assertEquals(1, key[31]);
        Arrays.fill(key, (byte) 0);
    }

    @Test public void rejectsWrongKeyAndTamperedEnvelope() throws Exception {
        try { WalletVaultImport.decrypt(fixture(), new byte[32]); fail(); }
        catch (GeneralSecurityException expected) { }
        byte[] unlock = new byte[32];
        Arrays.fill(unlock, (byte) 1);
        JSONObject json = new JSONObject(new String(fixture(), StandardCharsets.UTF_8));
        byte[] tag = Base64.getDecoder().decode(json.getString("tag"));
        tag[0] ^= 1;
        json.put("tag", Base64.getEncoder().encodeToString(tag));
        try { WalletVaultImport.decrypt(json.toString().getBytes(StandardCharsets.UTF_8), unlock); fail(); }
        catch (GeneralSecurityException expected) { }
        try { WalletVaultImport.decrypt(fixture(), new byte[31]); fail(); }
        catch (GeneralSecurityException expected) { }
    }
}
