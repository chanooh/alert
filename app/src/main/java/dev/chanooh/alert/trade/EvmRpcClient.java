package dev.chanooh.alert.trade;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.math.BigInteger;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/** Read-only RPC operations and explicit retransmission of an already-signed transaction. */
public final class EvmRpcClient {
    public interface Transport {
        TradeHttpClient.Response execute(URL endpoint, byte[] body, boolean replaySafe) throws IOException;
    }

    public static final class RpcException extends IOException {
        public final int code;
        RpcException(int code, String message) { super(message); this.code = code; }
    }

    public enum BroadcastState { ACCEPTED, ALREADY_KNOWN, UNKNOWN }
    private final URL endpoint;
    private final Transport transport;
    private final AtomicLong nextId = new AtomicLong();

    public EvmRpcClient(URL endpoint, Transport transport) {
        if (endpoint == null || transport == null || !"https".equalsIgnoreCase(endpoint.getProtocol()) || endpoint.getUserInfo() != null) throw new IllegalArgumentException("Invalid RPC endpoint");
        this.endpoint = endpoint;
        this.transport = transport;
    }

    public static Transport routed(TradeHttpClient http, URL relayBase, String relayTarget, String relayToken) {
        return (endpoint, body, safe) -> http.execute(endpoint, "POST", body,
            Collections.singletonMap("Content-Type", "application/json"), safe, relayBase, relayTarget, relayToken);
    }

    public Object call(String method, JSONArray params) throws IOException {
        if (!method.matches("eth_(chainId|blockNumber|getBalance|getCode|getTransactionCount|getTransactionByHash|getTransactionReceipt|call|estimateGas|gasPrice|maxPriorityFeePerGas|feeHistory|getBlockByNumber)")) throw new IllegalArgumentException("Unsupported read method");
        return request(method, params, true);
    }

    public void verifyChain(long expectedChainId) throws IOException {
        if (expectedChainId <= 0) throw new IllegalArgumentException("Invalid chain ID");
        Object value = call("eth_chainId", new JSONArray());
        if (!(value instanceof String) || !quantity((String) value).equals(BigInteger.valueOf(expectedChainId))) throw new IOException("RPC chain ID mismatch");
    }

    public BroadcastState broadcastSigned(String rawTransaction, String expectedHash) throws IOException {
        if (rawTransaction == null || !rawTransaction.matches("0x(?:[0-9a-fA-F]{2})+") || expectedHash == null || !expectedHash.matches("0x[0-9a-fA-F]{64}")) throw new IllegalArgumentException("Invalid signed transaction");
        try {
            Object result = request("eth_sendRawTransaction", new JSONArray().put(rawTransaction), true);
            if (!(result instanceof String) || !expectedHash.equalsIgnoreCase((String) result)) throw new IOException("RPC returned an unexpected transaction hash");
            return BroadcastState.ACCEPTED;
        } catch (RpcException error) {
            String message = error.getMessage().toLowerCase(Locale.ROOT);
            if (message.contains("already known") || message.contains("known transaction")) return BroadcastState.ALREADY_KNOWN;
            throw error;
        } catch (IOException error) {
            return BroadcastState.UNKNOWN;
        }
    }

    private Object request(String method, JSONArray params, boolean replaySafe) throws IOException {
        long id = nextId.incrementAndGet();
        try {
            JSONObject request = new JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method).put("params", params == null ? new JSONArray() : params);
            TradeHttpClient.Response response = transport.execute(endpoint, request.toString().getBytes(StandardCharsets.UTF_8), replaySafe);
            if (response.status < 200 || response.status >= 300) throw new IOException("RPC HTTP status " + response.status);
            JSONObject json = new JSONObject(new String(response.body, StandardCharsets.UTF_8));
            if (!"2.0".equals(json.optString("jsonrpc")) || !(json.opt("id") instanceof Number) || ((Number) json.get("id")).longValue() != id) throw new IOException("Invalid RPC response");
            if (json.has("error")) {
                JSONObject error = json.getJSONObject("error");
                String message = error.optString("message", "RPC error");
                throw new RpcException(error.optInt("code", 0), message.substring(0, Math.min(message.length(), 200)));
            }
            if (!json.has("result")) throw new IOException("RPC result missing");
            Object result = json.get("result");
            return result == JSONObject.NULL ? null : result;
        } catch (JSONException e) { throw new IOException("Invalid RPC response"); }
    }

    public static BigInteger quantity(String value) throws IOException {
        if (value == null || !value.matches("0x(?:0|[1-9a-fA-F][0-9a-fA-F]*)")) throw new IOException("Invalid RPC quantity");
        return new BigInteger(value.substring(2), 16);
    }
}
