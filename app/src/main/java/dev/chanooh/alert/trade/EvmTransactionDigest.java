package dev.chanooh.alert.trade;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Receipt-based asset flows and protocol event digest; aligned with Mac TradeRuntime v1.3.0. */
public final class EvmTransactionDigest {
    private static final String ZERO = "0x0000000000000000000000000000000000000000";
    private static final String NATIVE_SENTINEL = "0xeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee";
    private static final String TRANSFER = "0xddf252ad1be2c89b69c2b068fc378daa952ba7f163c4a11628f55a4df523b3ef";
    private static final String WITHDRAWAL = "0x7fcf532c15f0a6db0bd6d0e038bea71d30d808c7d98cb3bf7268a95bf5081b65";
    private static final String SWAP_V2 = "0xd78ad95fa46c994b6551d0da85fc275fe613ce37657fb8d5e3d130840159d822";
    private static final String SWAP_V3 = "0xc42079f94a6350d7e6235f29174924f928cc2ac818eb64fed8004e115fbcca67";
    private static final String SWAP_PANCAKE_V3 = "0x19b47279256b2a23a1665c810c8d55a1758940ee09377d4f8d26497a3577dc83";
    private static final String SWAP_V4 = "0x40e9cecb9f5f1f1c5b9c97dec2917b7ee92e57ba5563708daca94dd84ad7112f";
    private static final String ORDER_RECORD = "0x1bb43f2da90e35f7b0cf38521ca95a49e68eb42fac49924930a5bd73cdf7576c";
    private static final String FOUR_PURCHASE = "0x7db52723a3b2cdd6164364b3b766e65e540d7be48ffa89582956d8eaebe62942";
    private static final String FLAP_BOUGHT = "0xa800a2038683844fac66747f771bfdfae862eb28b16bcfa387afa9fbacce8ff7";
    private static final String OPEN_FOUR_TRADE = "0x8728ba77a8dc0cbf185f23fe65b61fc658a37975e027062c3114394222a10f3f";
    private static final Set<String> SWAP_TOPICS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            SWAP_V2, SWAP_V3, SWAP_PANCAKE_V3, SWAP_V4
    )));
    private static final BigInteger TWO_256 = BigInteger.ONE.shiftLeft(256);

    public static final class FlapBuyEvent {
        public final String portal;
        public final String token;
        public final String buyer;
        public final BigInteger cost;
        FlapBuyEvent(String portal, String token, String buyer, BigInteger cost) {
            this.portal = portal; this.token = token; this.buyer = buyer; this.cost = cost;
        }
    }

    public static final class OpenFourTradeEvent {
        public final String core;
        public final String token;
        public final String trader;
        public final boolean isBuy;
        public final String quoteAsset;
        public final BigInteger traderQuoteAmount;
        OpenFourTradeEvent(String core, String token, String trader, boolean isBuy, String quoteAsset, BigInteger traderQuoteAmount) {
            this.core = core; this.token = token; this.trader = trader; this.isBuy = isBuy;
            this.quoteAsset = quoteAsset; this.traderQuoteAmount = traderQuoteAmount;
        }
    }

    public final long chainId;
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
    public final boolean hasSwapEvent;
    public final BigInteger unwrappedNative;
    public final BigInteger v4NativeIn;
    public final BigInteger okxNativeReturn;
    public final BigInteger curveNativeCost;
    public final BigInteger nativeOutflow;
    public final boolean nativeOutflowEstimated;
    public final BigInteger nativeInflow;
    public final boolean nativeInflowEstimated;
    public final String nativeInflowSource;
    public final Map<String, List<String>> tokenSenders;
    public final List<FlapBuyEvent> flapBuyEvents;
    public final List<OpenFourTradeEvent> openFourEvents;

    private EvmTransactionDigest(
            long chainId, String wallet, String transactionHash, String sender, String target,
            String selector, String calldata, boolean success, BigInteger nativeValue,
            Map<String, BigInteger> tokenFlows, Map<String, BigInteger> directPayments,
            String blockNumber, List<String> nftContracts, boolean hasSwapEvent,
            BigInteger unwrappedNative, BigInteger v4NativeIn, BigInteger okxNativeReturn,
            BigInteger curveNativeCost, BigInteger nativeOutflow, boolean nativeOutflowEstimated,
            BigInteger nativeInflow, boolean nativeInflowEstimated, String nativeInflowSource,
            Map<String, List<String>> tokenSenders, List<FlapBuyEvent> flapBuyEvents,
            List<OpenFourTradeEvent> openFourEvents) {
        this.chainId = chainId;
        this.wallet = wallet;
        this.transactionHash = transactionHash;
        this.sender = sender;
        this.target = target;
        this.selector = selector;
        this.calldata = calldata;
        this.success = success;
        this.nativeValue = nativeValue;
        this.tokenFlows = Collections.unmodifiableMap(new LinkedHashMap<>(tokenFlows));
        this.directPayments = Collections.unmodifiableMap(new LinkedHashMap<>(directPayments));
        this.blockNumber = blockNumber;
        this.nftContracts = Collections.unmodifiableList(new ArrayList<>(nftContracts));
        this.hasSwapEvent = hasSwapEvent;
        this.unwrappedNative = unwrappedNative;
        this.v4NativeIn = v4NativeIn;
        this.okxNativeReturn = okxNativeReturn;
        this.curveNativeCost = curveNativeCost;
        this.nativeOutflow = nativeOutflow;
        this.nativeOutflowEstimated = nativeOutflowEstimated;
        this.nativeInflow = nativeInflow;
        this.nativeInflowEstimated = nativeInflowEstimated;
        this.nativeInflowSource = nativeInflowSource;
        Map<String, List<String>> frozenSenders = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> e : tokenSenders.entrySet()) {
            frozenSenders.put(e.getKey(), Collections.unmodifiableList(new ArrayList<>(e.getValue())));
        }
        this.tokenSenders = Collections.unmodifiableMap(frozenSenders);
        this.flapBuyEvents = Collections.unmodifiableList(new ArrayList<>(flapBuyEvents));
        this.openFourEvents = Collections.unmodifiableList(new ArrayList<>(openFourEvents));
    }

    public static EvmTransactionDigest parse(JSONObject tx, JSONObject receipt, String wallet) throws IOException {
        return parse(tx, receipt, wallet, 0L);
    }

    public static EvmTransactionDigest parse(JSONObject tx, JSONObject receipt, String wallet, long chainId) throws IOException {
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
            Map<String, Set<String>> senderSets = new LinkedHashMap<>();
            List<String> nfts = new ArrayList<>();
            List<BigInteger[]> v4Swaps = new ArrayList<>();
            List<FlapBuyEvent> flapEvents = new ArrayList<>();
            List<OpenFourTradeEvent> openFourEvents = new ArrayList<>();

            String wrapped = chainId > 0 ? EvmChainAssets.wrappedNative(chainId) : null;
            boolean hasSwapEvent = false;
            boolean sawWrappedTransfer = false;
            BigInteger unwrappedNative = BigInteger.ZERO;
            BigInteger okxNativeReturn = BigInteger.ZERO;
            String okxFromToken = "";
            BigInteger okxFromAmount = BigInteger.ZERO;
            BigInteger curveNativeCost = BigInteger.ZERO;

            JSONArray logs = receipt.getJSONArray("logs");
            if (success) for (int i = 0; i < logs.length(); i++) {
                JSONObject log = logs.getJSONObject(i);
                String logAddr = address(log.optString("address", ""));
                JSONArray topics = log.optJSONArray("topics");
                if (logAddr == null || topics == null || topics.length() == 0) continue;
                String topic0 = topics.optString(0, "").toLowerCase(Locale.ROOT);
                String data = log.optString("data", "");

                if (SWAP_TOPICS.contains(topic0)) hasSwapEvent = true;

                if (TRANSFER.equals(topic0) && topics.length() >= 3) {
                    String logSender = topicAddress(topics.optString(1));
                    String recipient = topicAddress(topics.optString(2));
                    if (logSender == null || recipient == null) continue;
                    if (topics.length() == 4) {
                        if ((owner.equals(logSender) || owner.equals(recipient)) && !nfts.contains(logAddr)) nfts.add(logAddr);
                        continue;
                    }
                    if (topics.length() != 3 || !data.matches("(?i)0x[0-9a-f]{64}")) continue;
                    if (wrapped != null && wrapped.equals(logAddr)) sawWrappedTransfer = true;
                    if (!ZERO.equals(logSender) && !owner.equals(logSender) && (to == null || !to.equals(logSender))) {
                        senderSets.computeIfAbsent(logAddr, k -> new LinkedHashSet<>()).add(logSender);
                    }
                    BigInteger amount = new BigInteger(data.substring(2), 16);
                    if (owner.equals(logSender) && to != null && to.equals(recipient)) {
                        directPayments.put(logAddr, directPayments.getOrDefault(logAddr, BigInteger.ZERO).add(amount));
                    }
                    BigInteger delta = (owner.equals(recipient) ? amount : BigInteger.ZERO).subtract(owner.equals(logSender) ? amount : BigInteger.ZERO);
                    if (delta.signum() != 0) flows.put(logAddr, flows.getOrDefault(logAddr, BigInteger.ZERO).add(delta));
                } else if (WITHDRAWAL.equals(topic0) && wrapped != null && wrapped.equals(logAddr) && data.matches("(?i)0x[0-9a-f]{64}")) {
                    unwrappedNative = unwrappedNative.add(new BigInteger(data.substring(2), 16));
                } else if (ORDER_RECORD.equals(topic0) && topics.length() == 1 && hasWords(data, 5)) {
                    String fromToken = wordAddress(data, 0);
                    String toToken = wordAddress(data, 1);
                    String recSender = wordAddress(data, 2);
                    BigInteger fromAmt = wordUint(data, 3);
                    BigInteger retAmt = wordUint(data, 4);
                    if (owner.equals(recSender) && NATIVE_SENTINEL.equals(toToken) && retAmt.signum() > 0) {
                        okxFromToken = fromToken;
                        okxFromAmount = fromAmt;
                        okxNativeReturn = retAmt;
                        hasSwapEvent = true;
                    }
                } else if (SWAP_V4.equals(topic0) && topics.length() == 3 && hasWords(data, 2)) {
                    BigInteger a0 = wordInt(data, 0);
                    BigInteger a1 = wordInt(data, 1);
                    v4Swaps.add(new BigInteger[]{a0, a1});
                } else if (FOUR_PURCHASE.equals(topic0) && topics.length() == 1 && hasWords(data, 8)) {
                    String buyer = wordAddress(data, 1);
                    BigInteger cost = wordUint(data, 4);
                    if (owner.equals(buyer) && cost.signum() > 0) {
                        curveNativeCost = curveNativeCost.add(cost);
                    }
                } else if (FLAP_BOUGHT.equals(topic0) && topics.length() == 1 && hasWords(data, 7)) {
                    String boughtToken = wordAddress(data, 1);
                    String buyer = wordAddress(data, 2);
                    BigInteger cost = wordUint(data, 4);
                    if (boughtToken != null && buyer != null) {
                        flapEvents.add(new FlapBuyEvent(logAddr, boughtToken, buyer, cost));
                        if (owner.equals(buyer) && cost.signum() > 0) {
                            curveNativeCost = curveNativeCost.add(cost);
                        }
                    }
                } else if (OPEN_FOUR_TRADE.equals(topic0) && topics.length() == 4 && hasWords(data, 7)) {
                    String tradeToken = topicAddress(topics.optString(1));
                    String trader = topicAddress(topics.optString(2));
                    boolean isBuy = wordUint(data, 0).signum() != 0;
                    String quoteAsset = wordAddress(data, 1);
                    BigInteger traderQuoteAmount = wordUint(data, 6);
                    if (tradeToken != null && trader != null && quoteAsset != null) {
                        openFourEvents.add(new OpenFourTradeEvent(logAddr, tradeToken, trader, isBuy, quoteAsset, traderQuoteAmount));
                    }
                }
            }
            flows.entrySet().removeIf(e -> e.getValue().signum() == 0);

            BigInteger nativeOutflow = BigInteger.ZERO;
            boolean nativeOutflowEstimated = false;
            if (success && nativeFlow.signum() < 0) {
                BigInteger txOut = nativeFlow.abs();
                if (curveNativeCost.signum() > 0 && curveNativeCost.compareTo(txOut) <= 0) {
                    nativeOutflow = curveNativeCost;
                    nativeOutflowEstimated = false;
                } else {
                    nativeOutflow = txOut;
                    nativeOutflowEstimated = true;
                }
            }

            BigInteger v4NativeIn = BigInteger.ZERO;
            BigInteger nativeInflow = BigInteger.ZERO;
            boolean nativeInflowEstimated = false;
            String nativeInflowSource = "";
            if (success) {
                if (nativeFlow.signum() > 0) {
                    nativeInflow = nativeFlow;
                    nativeInflowSource = "direct";
                } else if (nativeFlow.signum() == 0 && value.signum() == 0) {
                    List<Map.Entry<String, BigInteger>> positives = new ArrayList<>();
                    List<Map.Entry<String, BigInteger>> negatives = new ArrayList<>();
                    for (Map.Entry<String, BigInteger> e : flows.entrySet()) {
                        if (e.getValue().signum() > 0) positives.add(e);
                        else if (e.getValue().signum() < 0) negatives.add(e);
                    }
                    if (positives.isEmpty() && negatives.size() == 1) {
                        String spentAddr = negatives.get(0).getKey();
                        BigInteger spentAmt = negatives.get(0).getValue().abs();
                        if (okxNativeReturn.signum() > 0 && okxFromToken.equals(spentAddr) && okxFromAmount.equals(spentAmt)) {
                            nativeInflow = okxNativeReturn;
                            nativeInflowEstimated = false;
                            nativeInflowSource = "okx";
                        } else if (unwrappedNative.signum() > 0) {
                            nativeInflow = unwrappedNative;
                            nativeInflowEstimated = true;
                            nativeInflowSource = "unwrap";
                        } else if (v4Swaps.size() == 1) {
                            BigInteger a0 = v4Swaps.get(0)[0], a1 = v4Swaps.get(0)[1];
                            if (a0.equals(spentAmt.negate()) && a1.signum() > 0) v4NativeIn = a1;
                            else if (a1.equals(spentAmt.negate()) && a0.signum() > 0) v4NativeIn = a0;
                            if (v4NativeIn.signum() > 0) {
                                nativeInflow = v4NativeIn;
                                nativeInflowEstimated = false;
                                nativeInflowSource = "v4";
                            }
                        } else if (v4Swaps.size() > 1 && sawWrappedTransfer) {
                            BigInteger[] first = v4Swaps.get(0);
                            BigInteger[] last = v4Swaps.get(v4Swaps.size() - 1);
                            if (first[0].equals(spentAmt.negate()) || first[1].equals(spentAmt.negate())) {
                                if (last[0].signum() > 0 && last[1].signum() < 0) v4NativeIn = last[0];
                                else if (last[1].signum() > 0 && last[0].signum() < 0) v4NativeIn = last[1];
                                if (v4NativeIn.signum() > 0) {
                                    nativeInflow = v4NativeIn;
                                    nativeInflowEstimated = false;
                                    nativeInflowSource = "v4";
                                }
                            }
                        }
                    }
                }
            }

            Map<String, List<String>> tokenSenders = new LinkedHashMap<>();
            for (Map.Entry<String, Set<String>> e : senderSets.entrySet()) {
                tokenSenders.put(e.getKey(), new ArrayList<>(e.getValue()));
            }

            String blockNumber = tx.optString("blockNumber", "");
            try { EvmRpcClient.quantity(blockNumber); } catch (IOException invalid) { blockNumber = ""; }
            return new EvmTransactionDigest(
                    chainId, owner, hash.toLowerCase(Locale.ROOT), from, to, selector, input, success,
                    nativeFlow, flows, directPayments, blockNumber, nfts, hasSwapEvent,
                    unwrappedNative, v4NativeIn, okxNativeReturn, curveNativeCost,
                    nativeOutflow, nativeOutflowEstimated, nativeInflow, nativeInflowEstimated, nativeInflowSource,
                    tokenSenders, flapEvents, openFourEvents
            );
        } catch (JSONException e) { throw new IOException("Invalid transaction receipt"); }
    }

    private static boolean hasWords(String data, int count) {
        return data != null && data.startsWith("0x") && data.length() >= 2 + count * 64
                && ((data.length() - 2) % 64 == 0) && data.substring(2).matches("[0-9a-fA-F]+");
    }

    private static String wordHex(String data, int index) {
        int start = 2 + index * 64;
        return data.substring(start, start + 64);
    }

    private static BigInteger wordUint(String data, int index) {
        return new BigInteger(wordHex(data, index), 16);
    }

    private static BigInteger wordInt(String data, int index) {
        BigInteger u = wordUint(data, index);
        return u.testBit(255) ? u.subtract(TWO_256) : u;
    }

    private static String wordAddress(String data, int index) {
        String w = wordHex(data, index);
        if (!w.substring(0, 24).equals("000000000000000000000000")) return null;
        return "0x" + w.substring(24).toLowerCase(Locale.ROOT);
    }

    private static String address(String value) {
        return value != null && value.matches("(?i)0x[0-9a-f]{40}") ? value.toLowerCase(Locale.ROOT) : null;
    }

    private static String topicAddress(String value) {
        if (value == null || !value.matches("(?i)0x0{24}[0-9a-f]{40}")) return null;
        return address("0x" + value.substring(26));
    }
}
