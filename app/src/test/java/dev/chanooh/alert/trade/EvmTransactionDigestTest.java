package dev.chanooh.alert.trade;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.math.BigInteger;
import static org.junit.Assert.*;

public class EvmTransactionDigestTest {
    private static final String OWNER = "0x" + "11".repeat(20);
    private static final String OTHER = "0x" + "22".repeat(20);
    private static final String TOKEN = "0x" + "33".repeat(20);
    private static final String HASH = "0x" + "44".repeat(32);
    private static final String TRANSFER = "0xddf252ad1be2c89b69c2b068fc378daa952ba7f163c4a11628f55a4df523b3ef";
    private static String topic(String addr) { return "0x" + "0".repeat(24) + addr.substring(2); }
    private static JSONObject transfer(String from, String to, long amount) throws org.json.JSONException {
        return new JSONObject().put("address", TOKEN).put("topics", new JSONArray().put(TRANSFER).put(topic(from)).put(topic(to))).put("data", String.format("0x%064x", amount));
    }

    @Test public void netsMultipleTransfersAndSeparatesNft() throws Exception {
        JSONObject tx = new JSONObject().put("hash", HASH).put("from", OWNER).put("to", OTHER).put("value", "0x64").put("input", "0x12345678");
        JSONObject nft = new JSONObject().put("address", OTHER).put("topics", new JSONArray().put(TRANSFER).put(topic(OTHER)).put(topic(OWNER)).put("0x" + "00".repeat(32))).put("data", "0x");
        JSONObject receipt = new JSONObject().put("transactionHash", HASH).put("status", "0x1").put("logs", new JSONArray().put(transfer(OTHER, OWNER, 100)).put(transfer(OWNER, OTHER, 30)).put(nft));
        EvmTransactionDigest result = EvmTransactionDigest.parse(tx, receipt, OWNER);
        assertEquals(BigInteger.valueOf(-100), result.nativeValue);
        assertEquals(BigInteger.valueOf(70), result.tokenFlows.get(TOKEN));
        assertEquals(1, result.nftContracts.size());
        assertEquals("0x12345678", result.selector);
    }

    @Test public void failedTransactionsDoNotShowFlows() throws Exception {
        JSONObject tx = new JSONObject().put("hash", HASH).put("from", OWNER).put("to", OTHER).put("value", "0x64");
        JSONObject receipt = new JSONObject().put("transactionHash", HASH).put("status", "0x0").put("logs", new JSONArray().put(transfer(OTHER, OWNER, 10)));
        EvmTransactionDigest result = EvmTransactionDigest.parse(tx, receipt, OWNER);
        assertFalse(result.success);
        assertEquals(BigInteger.ZERO, result.nativeValue);
        assertTrue(result.tokenFlows.isEmpty());
    }

    @Test public void rejectsReceiptFromDifferentBlock() throws Exception {
        JSONObject tx = new JSONObject().put("hash", HASH).put("from", OWNER).put("to", OTHER).put("value", "0x0")
            .put("blockHash", "0x" + "55".repeat(32)).put("blockNumber", "0x1");
        JSONObject receipt = new JSONObject().put("transactionHash", HASH).put("status", "0x1").put("logs", new JSONArray())
            .put("blockHash", "0x" + "66".repeat(32)).put("blockNumber", "0x1");
        assertThrows(java.io.IOException.class, () -> EvmTransactionDigest.parse(tx, receipt, OWNER));
    }
}
