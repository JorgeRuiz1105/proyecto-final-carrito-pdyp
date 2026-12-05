package com.carrito.history;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

// Asíncrono: escribir en Atlas tarda 100-300 ms y no debe frenar el control del carro.
@Service
public class HistoryService {

    private static final Logger log = LoggerFactory.getLogger(HistoryService.class);
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final HistoryDao dao;
    private final ObjectMapper mapper;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "history-writer");
        thread.setDaemon(true);
        return thread;
    });

    public HistoryService(HistoryDao dao, ObjectMapper mapper) {
        this.dao = dao;
        this.mapper = mapper;
    }

    public void record(String type, String input, String summary, boolean success, Object details) {
        Map<String, Object> plain;
        try {
            plain = details == null ? Map.of() : mapper.convertValue(details, MAP);
        } catch (IllegalArgumentException e) {
            plain = Map.of("note", "detalles no serializables");
        }
        HistoryEntry entry = new HistoryEntry(UUID.randomUUID().toString(), type, Instant.now(),
                truncate(input, 500), truncate(summary, 1000), success, plain);
        writer.submit(() -> {
            try {
                dao.save(entry);
            } catch (RuntimeException e) {
                log.warn("No se pudo guardar en el historial ({}): {}", dao.backend(), e.getMessage());
            }
        });
    }

    public List<HistoryEntry> recent(String type, int limit) {
        return dao.findRecent(type == null || type.isBlank() ? null : type, Math.max(1, Math.min(limit, 200)));
    }

    public Map<String, Object> info() {
        Map<String, Object> health = dao.health();
        long count = -1;
        if (Boolean.TRUE.equals(health.get("ok"))) {
            try {
                count = dao.count();
            } catch (RuntimeException e) {
                log.warn("No se pudo contar el historial: {}", e.getMessage());
            }
        }
        return Map.of("backend", dao.backend(), "count", count, "health", health);
    }

    public void clear() {
        dao.deleteAll();
    }

    public Map<String, Object> health() {
        return dao.health();
    }

    @PreDestroy
    public void shutdown() throws Exception {
        writer.shutdown();
        writer.awaitTermination(3, TimeUnit.SECONDS);
        if (dao instanceof AutoCloseable closeable) {
            closeable.close();
        }
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "...";
    }
}
