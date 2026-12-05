package dev.chanooh.alert.trade;

import org.web3j.crypto.Hash;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class EvmAbi {
    static final String ZERO = "0x0000000000000000000000000000000000000000";
    private static final String PAD = "000000000000000000000000";
    private EvmAbi() {}

    static String address(String value) {
        if (value == null || !value.matches("(?i)0x[0-9a-f]{40}")) throw new IllegalArgumentException("无效的 EVM 地址");
        return value.toLowerCase(Locale.ROOT);
    }

    static String uint(BigInteger value) {
        if (value.signum() < 0 || value.bitLength() > 256) throw new IllegalArgumentException("无效的链上金额");
        return String.format(Locale.ROOT, "%064x", value);
    }

    static String uint(long value) { return uint(BigInteger.valueOf(value)); }
    static String addr(String value) { return PAD + address(value).substring(2); }
    static String topic(String signature) { return Hash.sha3String(signature); }
    static String call(String signature, String... args) { return topic(signature).substring(0, 10) + String.join("", args); }
    static String quantity(BigInteger value) { return "0x" + value.toString(16); }

    static String word(String result, int index) {
        int start = 2 + index * 64;
        if (result == null || !result.startsWith("0x") || result.length() < start + 64) throw new IllegalArgumentException("合约返回数据不完整");
        String word = result.substring(start, start + 64);
        if (!word.matches("[0-9a-fA-F]{64}")) throw new IllegalArgumentException("合约返回格式不正确");
        return word;
    }
    static BigInteger number(String data, int index) { return new BigInteger(word(data, index), 16); }
    static String decodedAddress(String data, int index) {
        String word = word(data, index);
        if (!word.startsWith(PAD)) throw new IllegalArgumentException("无效的合约地址返回值");
        return address("0x" + word.substring(24));
    }

    static String text(String data) {
        if (data == null || !data.startsWith("0x") || data.length() < 66) return "";
        try {
            int start, size;
            if (data.length() == 66) { start = 2; size = 32; }
            else {
                int offset = number(data, 0).intValueExact();
                if (offset != 32) return "";
                size = number(data, 1).intValueExact();
                start = 130;
            }
            if (size < 1 || size > 128 || data.length() < start + size * 2) return "";
            byte[] bytes = new byte[size];
            int end = size;
            for (int i = 0; i < size; i++) {
                bytes[i] = (byte) Integer.parseInt(data.substring(start + i * 2, start + i * 2 + 2), 16);
                if (bytes[i] == 0 && end == size) end = i;
            }
            return new String(bytes, 0, end, StandardCharsets.UTF_8).replaceAll("[\\p{C}]", "").trim();
        } catch (RuntimeException e) { return ""; }
    }
}
