package com.carrito.history;

import java.time.Instant;
import java.util.Map;

public record HistoryEntry(String id, String type, Instant createdAt, String input, String summary,
                           boolean success, Map<String, Object> details) {
}
