package dev.chanooh.alert.trade;

import org.junit.Test;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import static org.junit.Assert.*;

public class WalletTransferTest {
    private String fixture() throws Exception {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("wallet-transfer-v1.json")) {
            assertNotNull(in);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test public void decryptsMacFixture() throws Exception {
        byte[] key = WalletTransfer.decrypt(fixture(), "\u6d4b\u8bd5\u5bc6\u7801-123".toCharArray());
        assertEquals(32, key.length);
        for (int i = 0; i < 31; i++) assertEquals(0, key[i]);
        assertEquals(1, key[31]);
    }

    @Test public void rejectsWrongPasswordAndBadFormat() throws Exception {
        try { WalletTransfer.decrypt(fixture(), "wrong".toCharArray()); fail(); }
        catch (GeneralSecurityException expected) { }
        try { WalletTransfer.decrypt(fixture().replace("600000", "1"), "test".toCharArray()); fail(); }
        catch (GeneralSecurityException expected) { }
    }
}
