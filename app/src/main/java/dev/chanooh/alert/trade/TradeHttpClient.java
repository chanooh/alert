package dev.chanooh.alert.trade;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Network transport for explicit trade requests, separate from notification traffic. */
public final class TradeHttpClient {
    private static final int MAX_RESPONSE = 4 * 1024 * 1024;
    private static final int[] PORTS = {10808, 2080};
    private final Connector connector;
    private final Map<String, Preferred> preferred = new ConcurrentHashMap<>();
    private static final class Preferred {
        final String route;
        final long expires;
        Preferred(String route) { this.route = route; this.expires = System.nanoTime() + 30_000_000_000L; }
    }

    public interface Connector {
        HttpURLConnection open(URL url, Proxy proxy) throws IOException;
    }

    public TradeHttpClient() {
        this((url, proxy) -> (HttpURLConnection) url.openConnection(proxy));
    }

    TradeHttpClient(Connector connector) { this.connector = connector; }

    public static final class Response {
        public final int status;
        public final byte[] body;
        public final String route;
        Response(int status, byte[] body, String route) {
            this.status = status;
            this.body = body;
            this.route = route;
        }
    }

    /** replaySafe must only be true for reads or retransmission of identical signed bytes. */
    public Response execute(URL upstream, String method, byte[] body, Map<String, String> headers,
                            boolean replaySafe, URL relayBase, String relayTarget, String relayToken)
            throws IOException {
        if (!"https".equalsIgnoreCase(upstream.getProtocol()) || upstream.getUserInfo() != null) throw new IllegalArgumentException("HTTPS upstream required");
        if (!"GET".equals(method) && !"POST".equals(method)) throw new IllegalArgumentException("Unsupported method");
        if ("GET".equals(method) && body != null && body.length != 0) throw new IllegalArgumentException("GET body not allowed");
        if (relayBase != null && (!"https".equalsIgnoreCase(relayBase.getProtocol()) || relayBase.getUserInfo() != null || relayBase.getQuery() != null || relayBase.getRef() != null || (relayBase.getPath() != null && !relayBase.getPath().isEmpty() && !"/".equals(relayBase.getPath())) || relayTarget == null || !relayTarget.matches("[a-z0-9][a-z0-9_-]{0,63}") || relayToken == null || relayToken.isEmpty())) {
            throw new IllegalArgumentException("Invalid relay configuration");
        }
        List<Route> routes = new ArrayList<>();
        for (int port : PORTS) {
            routes.add(new Route(upstream, new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", port)), "http:" + port, false));
            routes.add(new Route(upstream, new Proxy(Proxy.Type.SOCKS, new InetSocketAddress("127.0.0.1", port)), "socks:" + port, false));
        }
        if (relayBase != null) {
            String base = relayBase.toExternalForm().replaceAll("/+$", "");
            String query = upstream.getQuery() == null ? "" : "?" + upstream.getQuery();
            routes.add(new Route(new URL(base + "/v1/relay/" + relayTarget + query), Proxy.NO_PROXY, "relay", true));
        }
        String destination = upstream.getHost() + ":" + upstream.getPort() + ":" + relayTarget;
        Preferred prior = preferred.get(destination);
        if (prior != null && prior.expires - System.nanoTime() > 0) {
            for (int i = 0; i < routes.size(); i++) {
                if (routes.get(i).label.equals(prior.route)) {
                    routes.add(0, routes.remove(i));
                    break;
                }
            }
        }
        IOException last = null;
        for (Route route : routes) {
            try {
                Response response = request(route, method, body, headers == null ? Collections.emptyMap() : headers, relayToken);
                if (replaySafe && (response.status == 429 || response.status >= 500)) {
                    last = new IOException("Trade route unavailable: HTTP " + response.status);
                    continue;
                }
                if (response.status >= 200 && response.status < 300 && preferred.size() < 128) {
                    preferred.put(destination, new Preferred(route.label));
                }
                return response;
            } catch (IOException ex) {
                if (prior != null && route.label.equals(prior.route)) preferred.remove(destination, prior);
                last = new IOException("Trade route connection failed");
                if (!replaySafe) throw new IOException("Request outcome uncertain; no automatic retry");
            }
        }
        throw new IOException("No configured trade network route succeeded", last);
    }

    private Response request(Route route, String method, byte[] body, Map<String, String> headers, String token) throws IOException {
        HttpURLConnection conn = connector.open(route.url, route.proxy);
        try {
            conn.setConnectTimeout(2500);
            conn.setReadTimeout(8000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod(method);
            if (route.relay) conn.setRequestProperty("Authorization", "Bearer " + token);
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                if (!route.relay || relayHeader(entry.getKey())) conn.setRequestProperty(entry.getKey(), entry.getValue());
            }
            if ("POST".equals(method)) {
                conn.setDoOutput(true);
                byte[] bytes = body == null ? new byte[0] : body;
                conn.setFixedLengthStreamingMode(bytes.length);
                try (java.io.OutputStream output = conn.getOutputStream()) { output.write(bytes); }
            }
            int status = conn.getResponseCode();
            InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            return new Response(status, stream == null ? new byte[0] : readLimited(stream), route.label);
        } finally { conn.disconnect(); }
    }

    private static boolean relayHeader(String name) {
        return name.matches("(?i)^(content-type|x-client-id|x-api-key|ok-access-(key|sign|timestamp|passphrase))$");
    }

    private static byte[] readLimited(InputStream stream) throws IOException {
        try (InputStream input = stream; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (output.size() + count > MAX_RESPONSE) throw new IOException("Response too large");
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        }
    }

    private static final class Route {
        final URL url;
        final Proxy proxy;
        final String label;
        final boolean relay;
        Route(URL url, Proxy proxy, String label, boolean relay) {
            this.url = url; this.proxy = proxy; this.label = label; this.relay = relay;
        }
    }
}
