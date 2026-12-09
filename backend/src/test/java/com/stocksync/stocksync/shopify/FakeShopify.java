package com.stocksync.stocksync.shopify;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpServer;

/**
 * A local HTTP server that answers GraphQL requests with queued, recorded Shopify responses in order.
 * Token requests get a fresh access token unless a different answer is queued for them.
 */
class FakeShopify implements AutoCloseable {

    record Response(int status, Map<String, String> headers, String body) {
    }

    record Request(String path, String accessToken, String body) {
    }

    private final HttpServer server;
    private final ConcurrentLinkedQueue<Response> responses = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<Response> tokenResponses = new ConcurrentLinkedQueue<>();
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final List<Request> tokenRequests = new CopyOnWriteArrayList<>();

    FakeShopify() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            var request = new Request(exchange.getRequestURI().getPath(),
                    exchange.getRequestHeaders().getFirst("X-Shopify-Access-Token"), body);
            Response response;
            if (request.path().equals("/admin/oauth/access_token")) {
                tokenRequests.add(request);
                response = tokenResponses.poll();
                if (response == null) {
                    response = new Response(200, Map.of(), recorded("access-token.json"));
                }
            } else {
                requests.add(request);
                response = responses.poll();
                if (response == null) {
                    response = new Response(500, Map.of(), "no response queued");
                }
            }
            response.headers().forEach((name, value) -> exchange.getResponseHeaders().add(name, value));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            byte[] bytes = response.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(response.status(), bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    URI shopUrl() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    FakeShopify respond(String recording) {
        return respond(200, Map.of(), recording);
    }

    FakeShopify respond(int status, Map<String, String> headers, String recording) {
        responses.add(new Response(status, headers, recorded(recording)));
        return this;
    }

    FakeShopify respondToTokenRequest(int status, String recording) {
        tokenResponses.add(new Response(status, Map.of(), recorded(recording)));
        return this;
    }

    List<Request> requests() {
        return requests;
    }

    List<Request> tokenRequests() {
        return tokenRequests;
    }

    static String recorded(String name) {
        try (InputStream in = FakeShopify.class.getResourceAsStream("/shopify/" + name)) {
            if (in == null) {
                throw new IllegalArgumentException("No recording " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
