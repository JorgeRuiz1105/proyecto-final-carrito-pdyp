package com.carrito.history;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Sorts;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class MongoHistoryDao implements HistoryDao, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(MongoHistoryDao.class);

    private final MongoClient client;
    private final String database;
    private final MongoCollection<Document> collection;
    private volatile boolean indexReady = false;

    public MongoHistoryDao(MongoClient client, String database) {
        this.client = client;
        this.database = database;
        this.collection = client.getDatabase(database).getCollection("history");
    }

    @Override
    public void save(HistoryEntry entry) {
        ensureIndex();
        Document doc = new Document("_id", entry.id())
                .append("type", entry.type())
                .append("createdAt", Date.from(entry.createdAt()))
                .append("input", entry.input())
                .append("summary", entry.summary())
                .append("success", entry.success())
                .append("details", new Document(entry.details() == null ? Map.of() : entry.details()));
        collection.insertOne(doc);
    }

    @Override
    public List<HistoryEntry> findRecent(String type, int limit) {
        Bson filter = type == null ? new Document() : Filters.eq("type", type.toUpperCase());
        List<HistoryEntry> result = new ArrayList<>();
        for (Document doc : collection.find(filter).sort(Sorts.descending("createdAt")).limit(limit)) {
            result.add(toEntry(doc));
        }
        return result;
    }

    @Override
    public long count() {
        return collection.countDocuments();
    }

    @Override
    public void deleteAll() {
        collection.deleteMany(new Document());
    }

    @Override
    public String backend() {
        return "mongodb";
    }

    @Override
    public Map<String, Object> health() {
        long started = System.nanoTime();
        try {
            client.getDatabase(database).runCommand(new Document("ping", 1));
            long ms = (System.nanoTime() - started) / 1_000_000;
            return Map.of("ok", true, "backend", "mongodb", "database", database, "ping_ms", ms);
        } catch (RuntimeException e) {
            return Map.of("ok", false, "backend", "mongodb", "database", database,
                    "message", "No se pudo conectar a MongoDB Atlas: " + e.getClass().getSimpleName()
                            + ". Revisa la URI, el usuario y Network Access (IP permitida) en Atlas.");
        }
    }

    @Override
    public void close() {
        client.close();
    }

    private void ensureIndex() {
        if (indexReady) {
            return;
        }
        try {
            collection.createIndex(Indexes.descending("createdAt"));
            collection.createIndex(Indexes.ascending("type"));
            indexReady = true;
        } catch (RuntimeException e) {
            log.warn("No se pudieron crear los índices del historial: {}", e.getMessage());
        }
    }

    private static HistoryEntry toEntry(Document doc) {
        Date created = doc.getDate("createdAt");
        Document details = doc.get("details", Document.class);
        Map<String, Object> plain = details == null ? Map.of() : new LinkedHashMap<>(details);
        return new HistoryEntry(
                String.valueOf(doc.get("_id")),
                doc.getString("type"),
                created == null ? Instant.EPOCH : created.toInstant(),
                doc.getString("input"),
                doc.getString("summary"),
                Boolean.TRUE.equals(doc.getBoolean("success")),
                plain);
    }
}
