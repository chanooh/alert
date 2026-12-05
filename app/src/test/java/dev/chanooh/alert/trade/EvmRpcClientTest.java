package dev.chanooh.alert.trade;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

public class EvmRpcClientTest {
    private static final String HASH = "0x" + "12".repeat(32);
    private interface JsonHandler { JSONObject apply(JSONObject request) throws org.json.JSONException; }
    private static EvmRpcClient.Transport jsonTransport(JsonHandler fn) {
        return (url, body, safe) -> {
            try { return response(fn.apply(new JSONObject(new String(body, StandardCharsets.UTF_8)))); }
            catch (org.json.JSONException e) { throw new IOException(e); }
        };
    }
    private static TradeHttpClient.Response response(JSONObject value) {
        return new TradeHttpClient.Response(200, value.toString().getBytes(StandardCharsets.UTF_8), "test");
    }

    @Test public void verifiesChainAndResponseId() throws Exception {
        EvmRpcClient client = new EvmRpcClient(new URL("https://rpc.example"), jsonTransport(request ->
            new JSONObject().put("jsonrpc", "2.0").put("id", request.getLong("id")).put("result", "0x38")));
        client.verifyChain(56);
        try { client.verifyChain(1); fail(); } catch (IOException expected) { }
        EvmRpcClient bad = new EvmRpcClient(new URL("https://rpc.example"), jsonTransport(req ->
            new JSONObject().put("jsonrpc", "2.0").put("id", 999).put("result", "0x38")));
        try { bad.verifyChain(56); fail(); } catch (IOException expected) { }
    }

    @Test public void broadcastsExactSignedBytesAndDistinguishesUnknown() throws Exception {
        EvmRpcClient client = new EvmRpcClient(new URL("https://rpc.example"), (url, body, safe) -> {
            assertFalse(safe);
            return jsonTransport(req -> {
                assertEquals("eth_sendRawTransaction", req.getString("method"));
                assertEquals("0x1234", req.getJSONArray("params").getString(0));
                return new JSONObject().put("jsonrpc", "2.0").put("id", req.getLong("id")).put("result", HASH);
            }).execute(url, body, safe);
        });
        assertEquals(EvmRpcClient.BroadcastState.ACCEPTED, client.broadcastSigned("0x1234", HASH));
        EvmRpcClient unavailable = new EvmRpcClient(new URL("https://rpc.example"), (url, body, safe) -> { throw new IOException("timeout"); });
        assertEquals(EvmRpcClient.BroadcastState.UNKNOWN, unavailable.broadcastSigned("0x1234", HASH));
        try { unavailable.call("eth_sendTransaction", new JSONArray()); fail(); } catch (IllegalArgumentException expected) { }
    }

    @Test public void alreadyKnownIsNotFailure() throws Exception {
        EvmRpcClient client = new EvmRpcClient(new URL("https://rpc.example"), jsonTransport(req ->
            new JSONObject().put("jsonrpc", "2.0").put("id", req.getLong("id")).put("error", new JSONObject().put("code", -32000).put("message", "already known"))));
        assertEquals(EvmRpcClient.BroadcastState.ALREADY_KNOWN, client.broadcastSigned("0x1234", HASH));
    }
}
