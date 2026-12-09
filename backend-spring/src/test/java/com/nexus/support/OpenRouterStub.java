package com.nexus.support;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.function.Function;

/**
 * A local HTTP server standing in for OpenRouter's {@code POST /chat/completions}: the
 * real HTTP client, timeouts and parsing run against it. Only this external provider is
 * replaced in tests.
 */
public final class OpenRouterStub implements AutoCloseable {

    /** What the stub answers. */
    public record Reply(int status, String body, long delayMillis) {

        public static Reply ok(String body) {
            return new Reply(200, body, 0);
        }
    }

    /** One received request. */
    public record Request(String authorization, String body) {
    }

    private final HttpServer server;
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private volatile Function<String, Reply> responder = body -> Reply.ok(completion(
            "{\"document_type\":\"Unknown\",\"summary\":\"stub\",\"issues\":[]}"));
    private volatile CountDownLatch received = new CountDownLatch(1);

    public OpenRouterStub() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
        server.createContext("/api/v1/chat/completions", exchange -> {
            String body;
            try (InputStream in = exchange.getRequestBody()) {
                body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            requests.add(new Request(exchange.getRequestHeaders().getFirst("Authorization"), body));
            received.countDown();
            Reply reply = responder.apply(body);
            if (reply.delayMillis() > 0) {
                try {
                    Thread.sleep(reply.delayMillis());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            try {
                exchange.sendResponseHeaders(reply.status(), bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            } catch (IOException ignored) {
                // The client gave up (timeout test).
            }
        });
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1";
    }

    public void respond(Function<String, Reply> responder) {
        this.responder = responder;
    }

    public void reset() {
        requests.clear();
        received = new CountDownLatch(1);
        respond(body -> Reply.ok(completion(
                "{\"document_type\":\"Unknown\",\"summary\":\"stub\",\"issues\":[]}")));
    }

    public List<Request> requests() {
        return List.copyOf(requests);
    }

    /** Counts down when the next request arrives (after {@link #reset()}). */
    public CountDownLatch received() {
        return received;
    }

    /** An OpenAI-style chat completion whose message content is {@code content}. */
    public static String completion(String content) {
        String escaped = content.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
        return "{\"id\":\"gen-1\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\""
                + escaped + "\"}}]}";
    }

    /** A completion carrying a well-formed analysis. */
    public static String analysis(String documentType, String summary, String... issues) {
        StringBuilder json = new StringBuilder("{\"document_type\":\"").append(documentType)
                .append("\",\"summary\":\"").append(summary).append("\",\"issues\":[");
        for (int i = 0; i < issues.length; i++) {
            json.append(i == 0 ? "" : ",").append('"').append(issues[i]).append('"');
        }
        return completion(json.append("]}").toString());
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
