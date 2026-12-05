package com.carrito.llm;

import com.carrito.common.ApiException;
import com.carrito.common.JsonHttp;
import com.carrito.config.CarritoProperties;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

// Si el proveedor no admite response_format o reasoning_effort (400), se reintenta sin ellos.
@Component
public class LlmClient {

    private static final Logger log = LoggerFactory.getLogger(LlmClient.class);

    private final JsonHttp http;
    private final CarritoProperties.Llm config;

    public LlmClient(JsonHttp http, CarritoProperties properties) {
        this.http = http;
        this.config = properties.llm();
    }

    public boolean configured() {
        return config.configured();
    }

    public String model() {
        return config.model();
    }

    public String chat(String system, String user, String schemaName, Map<String, Object> schema) {
        if (!configured()) {
            throw ApiException.unavailable("Falta LLM_API_KEY en el .env del backend.");
        }
        Map<String, Object> body = baseBody(system, user);
        boolean extras = false;
        if (config.reasoningEffort() != null && !config.reasoningEffort().isBlank()) {
            body.put("reasoning_effort", config.reasoningEffort().trim());
            extras = true;
        }
        if (schema != null && config.structuredOutput()) {
            body.put("response_format", Map.of("type", "json_schema",
                    "json_schema", Map.of("name", schemaName, "strict", true, "schema", schema)));
            extras = true;
        }

        JsonHttp.Response response = post(body);
        if (response.status() == 400 && extras) {
            log.warn("El LLM rechazó reasoning_effort/response_format ({}); reintentando sin ellos",
                    http.detail(response));
            response = post(baseBody(system, user));
        }
        if (!response.ok()) {
            throw ApiException.badGateway(errorMessage(response));
        }

        JsonNode json = http.json(response);
        String content = json.path("choices").path(0).path("message").path("content").asText("").trim();
        if (content.isEmpty()) {
            throw ApiException.badGateway("El LLM no devolvió contenido. Inténtalo de nuevo.");
        }
        return content;
    }

    private Map<String, Object> baseBody(String system, String user) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.model());
        body.put("temperature", 0);
        body.put("messages", List.of(
                Map.of("role", "system", "content", system),
                Map.of("role", "user", "content", user)));
        return body;
    }

    private JsonHttp.Response post(Map<String, Object> body) {
        String url = stripSlash(config.baseUrl()) + "/chat/completions";
        try {
            return http.postJson(url, body, Map.of("Authorization", "Bearer " + config.apiKey()),
                    Duration.ofSeconds(Math.max(5, config.timeoutSeconds())));
        } catch (JsonHttp.Failure e) {
            throw ApiException.badGateway("No se pudo contactar con el LLM (" + config.baseUrl() + ").");
        }
    }

    private String errorMessage(JsonHttp.Response response) {
        return switch (response.status()) {
            case 401, 403 -> "El LLM rechazó la API key (" + response.status() + "). Revisa LLM_API_KEY.";
            case 404 -> "El modelo '" + config.model() + "' no existe en el proveedor (404). Revisa LLM_MODEL.";
            case 429 -> "Se alcanzó el límite de uso del LLM (429). Espera un momento.";
            default -> "El LLM respondió " + response.status() + ": " + http.detail(response);
        };
    }

    private static String stripSlash(String url) {
        String clean = url == null ? "" : url.trim();
        return clean.endsWith("/") ? clean.substring(0, clean.length() - 1) : clean;
    }

    // Extrae el primer objeto JSON aunque el modelo lo envuelva en texto o ```json.
    public static String extractJsonObject(String content) {
        int start = content.indexOf('{');
        int end = content.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw ApiException.badGateway("El modelo no devolvió un JSON válido.");
        }
        return content.substring(start, end + 1);
    }
}
