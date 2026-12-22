package com.faultline;

import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Stands in for the AI service, so tests are free, quick and always give the same result. */
public class FakeAi {
    private static final ObjectMapper JSON = new ObjectMapper();
    public final Deque<String> reports = new ConcurrentLinkedDeque<>();
    public final List<String> requests = new CopyOnWriteArrayList<>();
    public volatile int failWith = 0;
    public volatile boolean neverStopsUsingTools = false;
    public volatile CountDownLatch hold = new CountDownLatch(0);
    private final HttpServer server;

    public FakeAi() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(body);
            try { hold.await(20, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            int status = failWith == 0 ? 200 : failWith;
            byte[] reply = (status != 200 ? "{\"error\":{\"message\":\"fake failure\"}}"
                    : exchange.getRequestURI().getPath().endsWith("/embeddings") ? embeddings(JSON.readTree(body)) : chat(JSON.readTree(body))).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, reply.length);
            exchange.getResponseBody().write(reply);
            exchange.close();
        });
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    public void reset() {
        reports.clear();
        requests.clear();
        failWith = 0;
        neverStopsUsingTools = false;
        hold = new CountDownLatch(0);
    }

    private String chat(JsonNode request) {
        JsonNode messages = request.get("messages");
        boolean toolsWereUsed = messages.get(messages.size() - 1).get("role").asString().equals("tool");
        Map<String, Object> message = new LinkedHashMap<>(Map.of("role", "assistant"));
        boolean callTools = request.has("tools") && (!toolsWereUsed || neverStopsUsingTools);
        if (callTools) {
            message.put("tool_calls", List.of(call("searchLogs", Map.of("text", "ERROR")), call("getMetrics", Map.of()), call("getRecentChanges", Map.of())));
        } else {
            message.put("content", request.has("tools") ? "I have seen all three." : reports.poll());
        }
        return JSON.writeValueAsString(Map.of("id", "x", "object", "chat.completion", "created", 1, "model", "fake",
                "choices", List.of(Map.of("index", 0, "message", message, "finish_reason", callTools ? "tool_calls" : "stop"))));
    }

    private static Map<String, Object> call(String name, Map<String, String> arguments) {
        return Map.of("id", "call_" + UUID.randomUUID(), "type", "function", "function", Map.of("name", name, "arguments", JSON.writeValueAsString(arguments)));
    }

    /** Counts words, so texts that share words end up close to each other. */
    private String embeddings(JsonNode request) {
        List<String> inputs = new ArrayList<>();
        if (request.get("input").isArray()) request.get("input").forEach(n -> inputs.add(n.asString()));
        else inputs.add(request.get("input").asString());
        List<Object> data = new ArrayList<>();
        for (int i = 0; i < inputs.size(); i++) {
            float[] vector = new float[768];
            for (String word : inputs.get(i).toLowerCase().split("\\W+")) if (word.length() > 3) vector[Math.floorMod(word.hashCode(), 768)]++;
            data.add(i == 0 ? Map.of("embedding", vector) : Map.of("index", i, "embedding", vector)); // no index 0, like Gemini
        }
        return JSON.writeValueAsString(Map.of("object", "list", "model", "fake", "data", data)); // no "usage", like Gemini
    }
}
