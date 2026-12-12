package dev.chanooh.alert.trade;

import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.*;

public class TradeHttpClientTest {
    private static final String TOKEN = "01234567890123456789012345678901";

    private static class FakeConnection extends HttpURLConnection {
        final ByteArrayOutputStream sent = new ByteArrayOutputStream();
        FakeConnection(URL url) { super(url); }
        @Override public void disconnect() {}
        @Override public boolean usingProxy() { return true; }
        @Override public void connect() {}
        @Override public OutputStream getOutputStream() { return sent; }
        @Override public int getResponseCode() { return 200; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream("ok".getBytes(StandardCharsets.UTF_8)); }
    }

    @Test public void triesBothProxyTypesBeforeAuthenticatedRelay() throws Exception {
        List<Proxy.Type> attempts = new ArrayList<>();
        List<String> urls = new ArrayList<>();
        FakeConnection[] relay = new FakeConnection[1];
        TradeHttpClient client = new TradeHttpClient((url, proxy) -> {
            attempts.add(proxy.type()); urls.add(url.toString());
            if (proxy.type() != Proxy.Type.DIRECT) throw new IOException("offline");
            return relay[0] = new FakeConnection(url);
        });
        byte[] body = "signed-bytes".getBytes(StandardCharsets.UTF_8);
        TradeHttpClient.Response response = client.execute(new URL("https://rpc.example/rpc?chain=1"), "POST", body, Collections.emptyMap(), true, new URL("https://relay.example"), "rpc", TOKEN);
        assertEquals(List.of(Proxy.Type.HTTP, Proxy.Type.SOCKS, Proxy.Type.HTTP, Proxy.Type.SOCKS, Proxy.Type.DIRECT), attempts);
        assertEquals("https://relay.example/v1/relay/rpc?chain=1", urls.get(4));
        assertEquals("Bearer " + TOKEN, relay[0].getRequestProperty("Authorization"));
        assertArrayEquals(body, relay[0].sent.toByteArray());
        assertEquals("relay", response.route);
    }

    @Test public void doesNotRetryNonReplayableRequest() throws Exception {
        int[] count = {0};
        TradeHttpClient client = new TradeHttpClient((url, proxy) -> { count[0]++; throw new IOException("secret URL"); });
        try {
            client.execute(new URL("https://rpc.example"), "POST", new byte[0], null, false, new URL("https://relay.example"), "rpc", TOKEN);
            fail();
        } catch (IOException expected) {
            assertFalse(expected.toString().contains("secret URL"));
            assertEquals(1, count[0]);
        }
    }

    @Test public void forbidsCleartextAndInvalidRelayTargets() throws Exception {
        TradeHttpClient client = new TradeHttpClient();
        try { client.execute(new URL("http://example.com"), "GET", null, null, true, null, null, null); fail(); }
        catch (IllegalArgumentException expected) { }
        try { client.execute(new URL("https://example.com"), "GET", null, null, true, new URL("https://relay.example"), "../rpc", TOKEN); fail(); }
        catch (IllegalArgumentException expected) { }
    }

    @Test public void retriesRateLimitOnlyForReplaySafeRequests() throws Exception {
        int[] count = {0};
        TradeHttpClient client = new TradeHttpClient((url, proxy) -> new FakeConnection(url) {
            @Override public int getResponseCode() { return ++count[0] == 1 ? 429 : 200; }
            @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
        });
        TradeHttpClient.Response response = client.execute(new URL("https://rpc.example"), "POST", new byte[0], null, true, null, null, null);
        assertEquals(200, response.status);
        assertEquals(2, count[0]);
        count[0] = 0;
        response = client.execute(new URL("https://rpc.example"), "POST", new byte[0], null, false, null, null, null);
        assertEquals(429, response.status);
        assertEquals(1, count[0]);
    }

    @Test public void signedBroadcastFailoverKeepsIdenticalPayload() throws Exception {
        List<FakeConnection> attempts = new ArrayList<>();
        TradeHttpClient client = new TradeHttpClient((url, proxy) -> {
            FakeConnection connection = new FakeConnection(url) {
                @Override public int getResponseCode() { return attempts.size() == 1 ? 503 : 200; }
                @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
            };
            attempts.add(connection);
            return connection;
        });
        byte[] body = "signed-transaction".getBytes(StandardCharsets.UTF_8);
        assertEquals(200, client.execute(new URL("https://rpc.example"), "POST", body, null, true, null, null, null).status);
        assertEquals(2, attempts.size());
        assertArrayEquals(body, attempts.get(0).sent.toByteArray());
        assertArrayEquals(body, attempts.get(1).sent.toByteArray());
    }
}
