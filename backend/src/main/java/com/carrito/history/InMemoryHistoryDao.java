package com.carrito.history;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;

public class InMemoryHistoryDao implements HistoryDao {

    private static final int CAPACITY = 500;

    private final ConcurrentLinkedDeque<HistoryEntry> entries = new ConcurrentLinkedDeque<>();

    @Override
    public void save(HistoryEntry entry) {
        entries.addFirst(entry);
        while (entries.size() > CAPACITY) {
            entries.pollLast();
        }
    }

    @Override
    public List<HistoryEntry> findRecent(String type, int limit) {
        List<HistoryEntry> result = new ArrayList<>();
        Iterator<HistoryEntry> iterator = entries.iterator();
        while (iterator.hasNext() && result.size() < limit) {
            HistoryEntry entry = iterator.next();
            if (type == null || type.equalsIgnoreCase(entry.type())) {
                result.add(entry);
            }
        }
        return result;
    }

    @Override
    public long count() {
        return entries.size();
    }

    @Override
    public void deleteAll() {
        entries.clear();
    }

    @Override
    public String backend() {
        return "memory";
    }

    @Override
    public Map<String, Object> health() {
        return Map.of("ok", true, "backend", "memory",
                "message", "Sin MONGODB_URI: el historial se guarda en memoria y se pierde al reiniciar.");
    }
}
