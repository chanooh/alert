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

    private static String uintWord(long v) { return String.format("%064x", v); }
    private static String intWord(BigInteger v) {
        BigInteger u = v.signum() < 0 ? BigInteger.ONE.shiftLeft(256).add(v) : v;
        String hex = u.toString(16);
        return "0".repeat(Math.max(0, 64 - hex.length())) + hex;
    }
    private static String addrWord(String addr) { return "0".repeat(24) + addr.substring(2).toLowerCase(); }

    @Test public void parsesV4SingleHopAndMultiHopNativeSell() throws Exception {
        String v4Topic = "0x40e9cecb9f5f1f1c5b9c97dec2917b7ee92e57ba5563708daca94dd84ad7112f";
        String poolMgr = "0x" + "99".repeat(20);
        JSONObject tx = new JSONObject().put("hash", HASH).put("from", OWNER).put("to", OTHER).put("value", "0x0").put("input", "0x3593564c");
        JSONObject v4Log = new JSONObject().put("address", poolMgr)
            .put("topics", new JSONArray().put(v4Topic).put("0x" + "aa".repeat(32)).put(topic(OTHER)))
            .put("data", "0x" + intWord(BigInteger.valueOf(-500)) + intWord(BigInteger.valueOf(777)) + uintWord(0) + uintWord(0) + uintWord(0) + uintWord(3000));
        JSONObject receipt = new JSONObject().put("transactionHash", HASH).put("status", "0x1")
            .put("logs", new JSONArray().put(transfer(OWNER, OTHER, 500)).put(v4Log));
        EvmTransactionDigest result = EvmTransactionDigest.parse(tx, receipt, OWNER, 1L);
        assertTrue(result.hasSwapEvent);
        assertEquals(BigInteger.valueOf(777), result.v4NativeIn);
        assertEquals(BigInteger.valueOf(777), result.nativeInflow);
        assertFalse(result.nativeInflowEstimated);
        assertEquals("v4", result.nativeInflowSource);

        // Multi-hop with WETH intermediate transfer
        String weth = "0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2";
        JSONObject wethTransfer = new JSONObject().put("address", weth)
            .put("topics", new JSONArray().put(TRANSFER).put(topic(poolMgr)).put(topic(OTHER)))
            .put("data", String.format("0x%064x", 888));
        JSONObject hop1 = new JSONObject().put("address", poolMgr)
            .put("topics", new JSONArray().put(v4Topic).put("0x" + "aa".repeat(32)).put(topic(OTHER)))
            .put("data", "0x" + intWord(BigInteger.valueOf(-500)) + intWord(BigInteger.valueOf(888)) + uintWord(0) + uintWord(0) + uintWord(0) + uintWord(3000));
        JSONObject hop2 = new JSONObject().put("address", poolMgr)
            .put("topics", new JSONArray().put(v4Topic).put("0x" + "bb".repeat(32)).put(topic(OTHER)))
            .put("data", "0x" + intWord(BigInteger.valueOf(-888)) + intWord(BigInteger.valueOf(999)) + uintWord(0) + uintWord(0) + uintWord(0) + uintWord(500));
        JSONObject multiReceipt = new JSONObject().put("transactionHash", HASH).put("status", "0x1")
            .put("logs", new JSONArray().put(transfer(OWNER, OTHER, 500)).put(wethTransfer).put(hop1).put(hop2));
        EvmTransactionDigest multi = EvmTransactionDigest.parse(tx, multiReceipt, OWNER, 1L);
        assertEquals(BigInteger.valueOf(999), multi.v4NativeIn);
        assertEquals("v4", multi.nativeInflowSource);
    }

    @Test public void parsesOkxOrderRecordAndWrappedWithdrawalAndCurveExactCost() throws Exception {
        String okxTopic = "0x1bb43f2da90e35f7b0cf38521ca95a49e68eb42fac49924930a5bd73cdf7576c";
        String nativeSentinel = "0xeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee";
        JSONObject sellTx = new JSONObject().put("hash", HASH).put("from", OWNER).put("to", OTHER).put("value", "0x0").put("input", "0x12345678");
        JSONObject orderLog = new JSONObject().put("address", OTHER)
            .put("topics", new JSONArray().put(okxTopic))
            .put("data", "0x" + addrWord(TOKEN) + addrWord(nativeSentinel) + addrWord(OWNER) + uintWord(250) + uintWord(4200));
        JSONObject okxReceipt = new JSONObject().put("transactionHash", HASH).put("status", "0x1")
            .put("logs", new JSONArray().put(transfer(OWNER, OTHER, 250)).put(orderLog));
        EvmTransactionDigest okx = EvmTransactionDigest.parse(sellTx, okxReceipt, OWNER, 56L);
        assertTrue(okx.hasSwapEvent);
        assertEquals(BigInteger.valueOf(4200), okx.okxNativeReturn);
        assertEquals(BigInteger.valueOf(4200), okx.nativeInflow);
        assertFalse(okx.nativeInflowEstimated);
        assertEquals("okx", okx.nativeInflowSource);

        // Wrapped native withdrawal fallback
        String wbnb = "0xbb4cdb9cbd36b01bd1cbaebf2de08d9173bc095c";
        String withdrawTopic = "0x7fcf532c15f0a6db0bd6d0e038bea71d30d808c7d98cb3bf7268a95bf5081b65";
        JSONObject wLog = new JSONObject().put("address", wbnb)
            .put("topics", new JSONArray().put(withdrawTopic).put(topic(OTHER)))
            .put("data", "0x" + uintWord(3333));
        JSONObject wReceipt = new JSONObject().put("transactionHash", HASH).put("status", "0x1")
            .put("logs", new JSONArray().put(transfer(OWNER, OTHER, 250)).put(wLog));
        EvmTransactionDigest unwrapped = EvmTransactionDigest.parse(sellTx, wReceipt, OWNER, 56L);
        assertEquals(BigInteger.valueOf(3333), unwrapped.nativeInflow);
        assertTrue(unwrapped.nativeInflowEstimated);
        assertEquals("unwrap", unwrapped.nativeInflowSource);

        // Four.meme TokenPurchase exact native cost <= tx.value
        String fourTopic = "0x7db52723a3b2cdd6164364b3b766e65e540d7be48ffa89582956d8eaebe62942";
        JSONObject buyTx = new JSONObject().put("hash", HASH).put("from", OWNER).put("to", OTHER).put("value", "0x3e8").put("input", "0x12345678");
        JSONObject fourLog = new JSONObject().put("address", OTHER)
            .put("topics", new JSONArray().put(fourTopic))
            .put("data", "0x" + addrWord(TOKEN) + addrWord(OWNER) + uintWord(1) + uintWord(900) + uintWord(800) + uintWord(10) + uintWord(100) + uintWord(800));
        JSONObject fourReceipt = new JSONObject().put("transactionHash", HASH).put("status", "0x1")
            .put("logs", new JSONArray().put(transfer(OTHER, OWNER, 900)).put(fourLog));
        EvmTransactionDigest four = EvmTransactionDigest.parse(buyTx, fourReceipt, OWNER, 56L);
        assertEquals(BigInteger.valueOf(800), four.nativeOutflow);
        assertFalse(four.nativeOutflowEstimated);
    }

    @Test public void extractsFlapOpenFourEventsAndTokenSenders() throws Exception {
        String launchpad = "0x" + "77".repeat(20);
        String flapTopic = "0xa800a2038683844fac66747f771bfdfae862eb28b16bcfa387afa9fbacce8ff7";
        String openFourTopic = "0x8728ba77a8dc0cbf185f23fe65b61fc658a37975e027062c3114394222a10f3f";
        String wbnb = "0xbb4cdb9cbd36b01bd1cbaebf2de08d9173bc095c";
        JSONObject tx = new JSONObject().put("hash", HASH).put("from", OWNER).put("to", OTHER).put("value", "0x64").put("input", "0xdeadbeef");
        JSONObject flapLog = new JSONObject().put("address", launchpad)
            .put("topics", new JSONArray().put(flapTopic))
            .put("data", "0x" + uintWord(123) + addrWord(TOKEN) + addrWord(OWNER) + uintWord(500) + uintWord(90) + uintWord(1) + uintWord(2));
        JSONObject openFourLog = new JSONObject().put("address", launchpad)
            .put("topics", new JSONArray().put(openFourTopic).put(topic(TOKEN)).put(topic(OTHER)).put(uintWord(0)))
            .put("data", "0x" + uintWord(1) + addrWord(wbnb) + addrWord(launchpad) + uintWord(500) + uintWord(500) + uintWord(90) + uintWord(90));
        JSONObject receipt = new JSONObject().put("transactionHash", HASH).put("status", "0x1")
            .put("logs", new JSONArray().put(transfer(launchpad, OWNER, 500)).put(flapLog).put(openFourLog));
        EvmTransactionDigest result = EvmTransactionDigest.parse(tx, receipt, OWNER, 56L);
        assertEquals(1, result.flapBuyEvents.size());
        assertEquals(TOKEN, result.flapBuyEvents.get(0).token);
        assertEquals(1, result.openFourEvents.size());
        assertTrue(result.openFourEvents.get(0).isBuy);
        assertEquals(wbnb, result.openFourEvents.get(0).quoteAsset);
        assertEquals(java.util.Collections.singletonList(launchpad), result.tokenSenders.get(TOKEN));
    }
}
