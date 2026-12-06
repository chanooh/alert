package dev.chanooh.alert.trade;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;

/** Resolves an explicitly selected transaction without loading a wallet signer. */
public final class EvmTransactionReader {
    private final EvmRpcClient rpc;
    private final long chainId;

    public EvmTransactionReader(EvmRpcClient rpc, long chainId) {
        if (rpc == null || chainId <= 0) throw new IllegalArgumentException("Invalid chain configuration");
        this.rpc = rpc;
        this.chainId = chainId;
    }

    public EvmTransactionDigest read(String hash, String wallet) throws IOException {
        return readSnapshot(hash, wallet).digest;
    }

    public static final class Snapshot {
        public final JSONObject transaction;
        public final JSONObject receipt;
        public final EvmTransactionDigest digest;
        Snapshot(JSONObject transaction, JSONObject receipt, EvmTransactionDigest digest) {
            this.transaction = transaction; this.receipt = receipt; this.digest = digest;
        }
    }

    public Snapshot readSnapshot(String hash, String wallet) throws IOException {
        if (hash == null || !hash.matches("(?i)0x[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid transaction hash");
        if (wallet != null && !wallet.matches("(?i)0x[0-9a-f]{40}")) throw new IllegalArgumentException("Invalid wallet address");
        rpc.verifyChain(chainId);
        Object txValue = rpc.call("eth_getTransactionByHash", new JSONArray().put(hash));
        Object receiptValue = rpc.call("eth_getTransactionReceipt", new JSONArray().put(hash));
        if (!(txValue instanceof JSONObject) || !(receiptValue instanceof JSONObject)) throw new IOException("Transaction or receipt not available");
        JSONObject tx = (JSONObject) txValue;
        if (!hash.equalsIgnoreCase(tx.optString("hash", ""))) throw new IOException("RPC returned a different transaction");
        JSONObject receipt = (JSONObject) receiptValue;
        EvmTransactionDigest digest = EvmTransactionDigest.parse(tx, receipt, wallet == null ? tx.optString("from", "") : wallet, chainId);
        return new Snapshot(tx, receipt, digest);
    }
}
