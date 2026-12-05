package com.carrito.bridge;

import com.carrito.common.ApiException;
import com.carrito.common.JsonHttp;
import com.carrito.config.CarritoProperties;
import com.carrito.motion.Step;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public class BridgeClient {

    private static final Logger log = LoggerFactory.getLogger(BridgeClient.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final JsonHttp http;
    private final String baseUrl;

    @Autowired
    public BridgeClient(JsonHttp http, CarritoProperties properties) {
        this(http, properties.services().bridgeUrl());
    }

    public BridgeClient(JsonHttp http, String baseUrl) {
        this.http = http;
        this.baseUrl = trim(baseUrl);
    }

    public String baseUrl() {
        return baseUrl;
    }

    public double execute(List<Step> steps) {
        JsonNode body = check(call(() -> http.postJson(baseUrl + "/execute", Map.of("steps", steps), Map.of(), TIMEOUT)));
        return body.path("estimated_seconds").asDouble(0);
    }

    public JsonNode drive(double linear, double angular, int ttlMs) {
        Map<String, Object> body = Map.of("linear", linear, "angular", angular, "ttl_ms", ttlMs);
        return check(call(() -> http.postJson(baseUrl + "/drive", body, Map.of(), TIMEOUT)));
    }

    public void stop() {
        check(call(() -> http.postJson(baseUrl + "/stop", null, Map.of(), TIMEOUT)));
    }

    // Nunca lanza: el failsafe de 1 s del ESP32 detiene el carro igualmente.
    public void stopQuietly() {
        try {
            stop();
        } catch (RuntimeException e) {
            log.warn("No se pudo enviar la parada al puente ROS: {}", e.getMessage());
        }
    }

    public JsonNode status() {
        return check(call(() -> http.get(baseUrl + "/status", TIMEOUT)));
    }

    public JsonNode config() {
        return check(call(() -> http.get(baseUrl + "/config", TIMEOUT)));
    }

    public boolean waitUntilIdle(double estimatedSeconds, BooleanSupplier cancelled) throws InterruptedException {
        long deadline = System.nanoTime() + (long) ((estimatedSeconds + 5.0) * 1e9);
        Thread.sleep(150);
        while (System.nanoTime() < deadline) {
            if (cancelled.getAsBoolean()) {
                return false;
            }
            JsonNode status = status();
            if (!status.path("running").asBoolean(false)) {
                return true;
            }
            Thread.sleep(150);
        }
        throw ApiException.badGateway("El puente ROS no terminó el movimiento a tiempo.");
    }

    private JsonHttp.Response call(java.util.function.Supplier<JsonHttp.Response> request) {
        try {
            return request.get();
        } catch (JsonHttp.Failure e) {
            throw ApiException.badGateway("No se pudo contactar con el puente ROS en " + baseUrl
                    + ". ¿Está el contenedor ros-bridge en marcha?");
        }
    }

    private JsonNode check(JsonHttp.Response response) {
        if (response.ok()) {
            return http.json(response);
        }
        String detail = http.detail(response);
        if (response.status() == 422 || response.status() == 400) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Puente ROS: " + detail);
        }
        throw ApiException.badGateway("Puente ROS: " + detail);
    }

    static String trim(String url) {
        if (url == null) {
            return "";
        }
        String clean = url.trim();
        return clean.endsWith("/") ? clean.substring(0, clean.length() - 1) : clean;
    }
}
