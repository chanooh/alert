package dev.chanooh.alert.trade;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Receipt-based asset flows; this is not a trading-plan inference. */
public final class EvmTransactionDigest {
    private static final String TRANSFER = "0xddf252ad1be2c89b69c2b068fc378daa952ba7f163c4a11628f55a4df523b3ef";
    public final String wallet;
    public final String transactionHash;
    public final String sender;
    public final String target;
    public final String selector;
    public final String calldata;
    public final boolean success;
    public final BigInteger nativeValue;
    public final Map<String, BigInteger> tokenFlows;
    public final Map<String, BigInteger> directPayments;
    public final String blockNumber;
    public final List<String> nftContracts;

    private EvmTransactionDigest(String wallet, String transactionHash, String sender, String target, String selector, String calldata, boolean success,
                                 BigInteger nativeValue, Map<String, BigInteger> tokenFlows, Map<String, BigInteger> directPayments,
                                 String blockNumber, List<String> nftContracts) {
        this.wallet = wallet; this.transactionHash = transactionHash; this.sender = sender; this.target = target; this.selector = selector; this.calldata = calldata; this.success = success;
        this.nativeValue = nativeValue;
        this.tokenFlows = Collections.unmodifiableMap(new LinkedHashMap<>(tokenFlows));
        this.directPayments = Collections.unmodifiableMap(new LinkedHashMap<>(directPayments));
        this.blockNumber = blockNumber;
        this.nftContracts = Collections.unmodifiableList(new ArrayList<>(nftContracts));
    }

    public static EvmTransactionDigest parse(JSONObject tx, JSONObject receipt, String wallet) throws IOException {
        String owner = address(wallet);
        if (tx == null || receipt == null || owner == null) throw new IOException("Missing transaction context");
        try {
            String hash = tx.optString("hash", ""), receiptHash = receipt.optString("transactionHash", "");
            if (!hash.matches("(?i)0x[0-9a-f]{64}") || !hash.equalsIgnoreCase(receiptHash)) throw new IOException("Transaction and receipt mismatch");
            String txBlock = tx.optString("blockHash", ""), receiptBlock = receipt.optString("blockHash", "");
            if (!txBlock.isEmpty() && !receiptBlock.isEmpty() && !txBlock.equalsIgnoreCase(receiptBlock)) throw new IOException("Transaction and receipt block mismatch");
            String txHeight = tx.optString("blockNumber", ""), receiptHeight = receipt.optString("blockNumber", "");
            if (!txHeight.isEmpty() && !receiptHeight.isEmpty() && !txHeight.equalsIgnoreCase(receiptHeight)) throw new IOException("Transaction and receipt height mismatch");
            String from = address(tx.optString("from", ""));
            String to = address(tx.optString("to", ""));
            String input = tx.optString("input", "0x");
            if (!EvmRpcClient.hexBytes(input, 0, 131072)) throw new IOException("Invalid calldata");
            String selector = input.length() >= 10 ? input.substring(0, 10).toLowerCase(Locale.ROOT) : "";
            BigInteger value = EvmRpcClient.quantity(tx.optString("value", "0x0"));
            Object statusValue = receipt.opt("status");
            if (!(statusValue instanceof String)) throw new IOException("Missing transaction status");
            BigInteger status = EvmRpcClient.quantity((String) statusValue);
            if (!BigInteger.ZERO.equals(status) && !BigInteger.ONE.equals(status)) throw new IOException("Invalid transaction status");
            boolean success = BigInteger.ONE.equals(status);
            BigInteger nativeFlow = success ? (owner.equals(to) ? value : BigInteger.ZERO).subtract(owner.equals(from) ? value : BigInteger.ZERO) : BigInteger.ZERO;
            Map<String, BigInteger> flows = new LinkedHashMap<>();
            Map<String, BigInteger> directPayments = new LinkedHashMap<>();
            List<String> nfts = new ArrayList<>();
            JSONArray logs = receipt.getJSONArray("logs");
            if (success) for (int i = 0; i < logs.length(); i++) {
                JSONObject log = logs.getJSONObject(i);
                String token = address(log.optString("address", ""));
                JSONArray topics = log.optJSONArray("topics");
                if (token == null || topics == null || topics.length() < 3 || !TRANSFER.equalsIgnoreCase(topics.optString(0))) continue;
                String sender = topicAddress(topics.optString(1));
                String recipient = topicAddress(topics.optString(2));
                if (sender == null || recipient == null) continue;
                if (topics.length() == 4) {
                    if ((owner.equals(sender) || owner.equals(recipient)) && !nfts.contains(token)) nfts.add(token);
                    continue;
                }
                if (topics.length() != 3) continue;
                String data = log.optString("data", "");
                if (!data.matches("(?i)0x[0-9a-f]{64}")) continue;
                BigInteger amount = new BigInteger(data.substring(2), 16);
                if (owner.equals(sender) && to != null && to.equals(recipient))
                    directPayments.put(token, directPayments.getOrDefault(token, BigInteger.ZERO).add(amount));
                BigInteger delta = (owner.equals(recipient) ? amount : BigInteger.ZERO).subtract(owner.equals(sender) ? amount : BigInteger.ZERO);
                if (delta.signum() != 0) flows.put(token, flows.getOrDefault(token, BigInteger.ZERO).add(delta));
            }
            flows.entrySet().removeIf(e -> e.getValue().signum() == 0);
            String blockNumber = tx.optString("blockNumber", "");
            try { EvmRpcClient.quantity(blockNumber); } catch (IOException invalid) { blockNumber = ""; }
            return new EvmTransactionDigest(owner, hash.toLowerCase(Locale.ROOT), from, to, selector, input, success, nativeFlow, flows, directPayments, blockNumber, nfts);
        } catch (JSONException e) { throw new IOException("Invalid transaction receipt"); }
    }

    private static String address(String value) {
        return value != null && value.matches("(?i)0x[0-9a-f]{40}") ? value.toLowerCase(Locale.ROOT) : null;
    }

    private static String topicAddress(String value) {
        if (value == null || !value.matches("(?i)0x0{24}[0-9a-f]{40}")) return null;
        return address("0x" + value.substring(26));
    }
}
