package com.carrito.history;

import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/history")
public class HistoryController {

    private final HistoryService history;

    public HistoryController(HistoryService history) {
        this.history = history;
    }

    @GetMapping
    public List<HistoryEntry> list(@RequestParam(required = false) String type,
                                   @RequestParam(defaultValue = "50") int limit) {
        return history.recent(type, limit);
    }

    @GetMapping("/info")
    public Map<String, Object> info() {
        return history.info();
    }

    @DeleteMapping
    public Map<String, Object> clear() {
        history.clear();
        return Map.of("cleared", true);
    }
}
