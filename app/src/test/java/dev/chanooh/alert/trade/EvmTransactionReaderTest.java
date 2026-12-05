package dev.chanooh.alert.trade;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

public class EvmTransactionReaderTest {
    private static final String HASH = "0x" + "11".repeat(32);
    private static final String OWNER = "0x" + "22".repeat(20);
    private EvmRpcClient client(String returnedHash, String chain) throws Exception {
        return new EvmRpcClient(new URL("https://rpc.example"), (url, body, safe) -> {
            try {
            JSONObject req = new JSONObject(new String(body, StandardCharsets.UTF_8));
            String method = req.getString("method");
            Object result = method.equals("eth_chainId") ? chain : method.equals("eth_getTransactionByHash") ?
                new JSONObject().put("hash", returnedHash).put("from", OWNER).put("value", "0x0") :
                new JSONObject().put("transactionHash", HASH).put("status", "0x1").put("logs", new JSONArray());
            JSONObject response = new JSONObject().put("jsonrpc", "2.0").put("id", req.getLong("id")).put("result", result);
            return new TradeHttpClient.Response(200, response.toString().getBytes(StandardCharsets.UTF_8), "test");
            } catch (org.json.JSONException e) { throw new IOException(e); }
        });
    }

    @Test public void readsOnlyOnExpectedChainAndHash() throws Exception {
        assertTrue(new EvmTransactionReader(client(HASH, "0x38"), 56).read(HASH, OWNER).success);
        try { new EvmTransactionReader(client(HASH, "0x1"), 56).read(HASH, OWNER); fail(); } catch (IOException expected) { }
        try { new EvmTransactionReader(client("0x" + "33".repeat(32), "0x38"), 56).read(HASH, OWNER); fail(); } catch (IOException expected) { }
    }
}
