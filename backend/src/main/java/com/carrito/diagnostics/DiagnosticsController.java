package com.carrito.diagnostics;

import com.carrito.bridge.BridgeClient;
import com.carrito.camera.CameraService;
import com.carrito.history.HistoryService;
import com.carrito.llm.LlmClient;
import com.carrito.vision.VlmClient;
import com.carrito.vla.OmniVlaClient;
import com.carrito.vla.VlaService;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/diagnostics")
public class DiagnosticsController {

    private final BridgeClient bridge;
    private final OmniVlaClient omnivla;
    private final CameraService camera;
    private final LlmClient llm;
    private final VlmClient vlm;
    private final HistoryService history;
    private final VlaService vla;

    public DiagnosticsController(BridgeClient bridge, OmniVlaClient omnivla, CameraService camera, LlmClient llm,
                                 VlmClient vlm, HistoryService history, VlaService vla) {
        this.bridge = bridge;
        this.omnivla = omnivla;
        this.camera = camera;
        this.llm = llm;
        this.vlm = vlm;
        this.history = history;
        this.vla = vla;
    }

    @GetMapping
    public Map<String, Object> diagnostics() {
        CompletableFuture<Object> bridgeFuture = async(() -> {
            JsonNode status = bridge.status();
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", true);
            out.put("url", bridge.baseUrl());
            out.put("status", status);
            return out;
        }, Map.of("ok", false, "url", bridge.baseUrl(),
                "error", "No se pudo contactar con el puente ROS (contenedor ros-bridge)."));
        CompletableFuture<Object> omnivlaFuture = async(omnivla::health,
                Map.of("ok", false, "status", "unreachable"));
        CompletableFuture<Object> mongoFuture = async(history::health,
                Map.of("ok", false, "message", "Sin respuesta de la base de datos."));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("backend", Map.of("ok", true));
        out.put("bridge", join(bridgeFuture));
        out.put("omnivla", join(omnivlaFuture));
        out.put("history", join(mongoFuture));
        out.put("camera", camera.urls());
        out.put("llm", Map.of("configured", llm.configured(), "model", llm.model()));
        out.put("vlm", Map.of("configured", vlm.configured(), "model", vlm.model()));
        out.put("vla", Map.of("running", vla.running(), "mode", vla.settings().mode()));
        return out;
    }

    private static CompletableFuture<Object> async(Supplier<Object> supplier, Object fallback) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return supplier.get();
            } catch (RuntimeException e) {
                Map<String, Object> error = new LinkedHashMap<>();
                if (fallback instanceof Map<?, ?> map) {
                    map.forEach((k, v) -> error.put(String.valueOf(k), v));
                }
                error.put("detail", e.getMessage());
                return error;
            }
        });
    }

    private static Object join(CompletableFuture<Object> future) {
        try {
            return future.get(8, TimeUnit.SECONDS);
        } catch (Exception e) {
            return Map.of("ok", false, "error", "Tiempo de espera agotado");
        }
    }
}
