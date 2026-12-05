package com.carrito.history;

import java.util.List;
import java.util.Map;

public interface HistoryDao {

    void save(HistoryEntry entry);

    // Más recientes primero; type null = todos.
    List<HistoryEntry> findRecent(String type, int limit);

    long count();

    void deleteAll();

    String backend();

    Map<String, Object> health();
}
