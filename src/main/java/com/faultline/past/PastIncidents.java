package com.faultline.past;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Finds past incidents that look like the new one (the "retrieval" in RAG).
 * An embedding is a list of numbers that stands for the meaning of a text; similar texts get similar numbers.
 */
@Component
public class PastIncidents {
    private static final Logger log = LoggerFactory.getLogger(PastIncidents.class);
    private final VectorStore store;
    private final JdbcClient db;
    private final String embeddingModel;
    private final Map<String, PastIncident> all = new LinkedHashMap<>();
    private boolean ready;

    PastIncidents(VectorStore store, JdbcClient db, ObjectMapper json, @Value("classpath:past-incidents.json") Resource file,
                  @Value("${faultline.embedding-model}") String embeddingModel) throws IOException {
        this.store = store;
        this.db = db;
        this.embeddingModel = embeddingModel;
        try (InputStream in = file.getInputStream()) {
            json.readValue(in, new TypeReference<List<PastIncident>>() {}).forEach(p -> all.put(p.id(), p));
        }
    }

    public Collection<PastIncident> all() {
        return all.values();
    }

    public List<PastIncident> similarTo(String description, int howMany) {
        makeReady();
        return store.similaritySearch(SearchRequest.builder().query(description).topK(howMany).build()).stream()
                .map(d -> all.get(String.valueOf(d.getMetadata().get("pastId")))).filter(Objects::nonNull).toList();
    }

    /**
     * Creates the embeddings on first use, so the app also starts when the AI service is down.
     * Different models give different numbers, so a new model or an edited text means doing it again.
     */
    private synchronized void makeReady() {
        if (ready) return;
        Map<UUID, Document> wanted = new LinkedHashMap<>();
        for (PastIncident p : all.values()) {
            UUID id = UUID.nameUUIDFromBytes((embeddingModel + "|" + p.id() + "|" + p.searchText()).getBytes(StandardCharsets.UTF_8));
            wanted.put(id, new Document(id.toString(), p.searchText(), Map.of("pastId", p.id())));
        }
        Set<UUID> stored = new HashSet<>(db.sql("SELECT id FROM vector_store").query(UUID.class).list());
        List<String> old = stored.stream().filter(id -> !wanted.containsKey(id)).map(UUID::toString).toList();
        List<Document> missing = wanted.entrySet().stream().filter(e -> !stored.contains(e.getKey())).map(Map.Entry::getValue).toList();
        if (!missing.isEmpty()) store.add(missing);
        if (!old.isEmpty()) store.delete(old);
        log.info("{} past incidents ready, {} newly embedded with {}", wanted.size(), missing.size(), embeddingModel);
        ready = true;
    }
}
