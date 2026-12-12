package dev.chanooh.alert.trade;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.math.BigInteger;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

final class EvmWalletRpc {
    final EvmRpcClient rpc;
    private final Map<String, Token> tokens = new ConcurrentHashMap<>();
    private boolean verified;

    EvmWalletRpc(EvmRpcClient rpc) { this.rpc = rpc; }

    synchronized void verify(long chain) throws IOException {
        if (!verified) { rpc.verifyChain(chain); verified = true; }
    }

    static final class Token {
        final String symbol;
        final int decimals;
        final String name;
        Token(String symbol, int decimals) { this(symbol, decimals, ""); }
        Token(String symbol, int decimals, String name) { this.symbol = symbol; this.decimals = decimals; this.name = name; }
    }

    String view(String from, String to, String data, BigInteger value) throws IOException {
        return string("eth_call", new JSONArray().put(tx(from, to, data, value)).put("latest"));
    }

    static JSONObject tx(String from, String to, String data, BigInteger value) {
        try {
            JSONObject row = new JSONObject().put("to", EvmAbi.address(to)).put("data", data).put("value", EvmAbi.quantity(value));
            if (from != null) row.put("from", EvmAbi.address(from));
            return row;
        } catch (JSONException e) { throw new IllegalArgumentException("交易参数无效"); }
    }

    BigInteger number(String method, JSONArray args) throws IOException { return EvmRpcClient.quantity(string(method, args)); }
    String string(String method, JSONArray args) throws IOException {
        Object result = rpc.call(method, args);
        if (!(result instanceof String)) throw new IOException("RPC 返回无效数据");
        return (String) result;
    }

    Token token(String address) throws IOException {
        String key = EvmAbi.address(address);
        Token cached = tokens.get(key);
        if (cached != null) return cached;
        int decimals = EvmAbi.number(view(null, key, EvmAbi.call("decimals()"), BigInteger.ZERO), 0).intValueExact();
        if (decimals < 0 || decimals > 255) throw new IOException("代币精度无效");
        String symbol = "";
        try { symbol = EvmAbi.text(view(null, key, EvmAbi.call("symbol()"), BigInteger.ZERO)); }
        catch (IOException ignored) { }
        String name = "";
        try { name = EvmAbi.text(view(null, key, EvmAbi.call("name()"), BigInteger.ZERO)); }
        catch (IOException ignored) { }
        Token token = new Token(symbol, decimals, name);
        if (tokens.size() < 1024) tokens.put(key, token);
        return token;
    }

    BigInteger balance(String wallet, String asset) throws IOException {
        if (EvmAbi.ZERO.equals(asset)) return number("eth_getBalance", new JSONArray().put(wallet).put("latest"));
        return EvmAbi.number(view(null, asset, EvmAbi.call("balanceOf(address)", EvmAbi.addr(wallet)), BigInteger.ZERO), 0);
    }
}
