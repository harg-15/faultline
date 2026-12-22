package com.faultline.past;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.retry.RetryException;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.*;

/**
 * Turns texts into embeddings. Spring AI has a client for this, but it refuses Gemini's reply
 * because the reply has no "usage" field, so this one reads only the parts it needs.
 */
@Component
class EmbeddingClient implements EmbeddingModel {
    private static final int DIMENSIONS = 768; // the size of the column in vector_store
    private final RestClient http;
    private final String model;
    private final RetryTemplate retry;

    record Reply(List<Item> data) {}

    record Item(Integer index, float[] embedding) {
        /** Gemini leaves the index out when it is 0. */
        Item {
            index = index == null ? 0 : index;
        }
    }

    EmbeddingClient(@Value("${spring.ai.openai.base-url}") String url, @Value("${spring.ai.openai.api-key}") String key,
                    @Value("${faultline.embedding-model}") String model, @Value("${spring.ai.openai.timeout}") Duration timeout,
                    @Value("${spring.ai.openai.max-retries}") int retries) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
        factory.setReadTimeout(timeout);
        this.http = RestClient.builder().baseUrl(url).defaultHeaders(h -> h.setBearerAuth(key)).requestFactory(factory).build();
        this.model = model;
        this.retry = new RetryTemplate(RetryPolicy.builder().maxRetries(retries).delay(Duration.ofSeconds(1)).multiplier(2).build());
    }

    @Override
    public EmbeddingResponse call(EmbeddingRequest request) {
        Reply reply;
        try {
            reply = retry.execute(() -> http.post().uri("/embeddings")
                    .body(Map.of("model", model, "input", request.getInstructions(), "dimensions", DIMENSIONS, "encoding_format", "float"))
                    .retrieve().body(Reply.class));
        } catch (RetryException e) {
            throw new IllegalStateException("Could not create embeddings", e.getCause());
        }
        if (reply == null || reply.data() == null || reply.data().size() != request.getInstructions().size()) {
            throw new IllegalStateException("The AI service returned the wrong number of embeddings");
        }
        return new EmbeddingResponse(reply.data().stream().sorted(Comparator.comparingInt(Item::index)).map(i -> new Embedding(i.embedding(), i.index())).toList());
    }

    @Override
    public float[] embed(Document document) {
        return embed(document.getText());
    }

    @Override
    public int dimensions() {
        return DIMENSIONS;
    }
}
