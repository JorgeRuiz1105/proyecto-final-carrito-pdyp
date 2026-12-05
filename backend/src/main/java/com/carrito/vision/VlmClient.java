package com.carrito.vision;

import com.carrito.common.ApiException;
import com.carrito.common.JsonHttp;
import com.carrito.config.CarritoProperties;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class VlmClient {

    public record VlmAnswer(String text, String model) {
    }

    private final JsonHttp http;
    private final CarritoProperties.Vlm config;

    public VlmClient(JsonHttp http, CarritoProperties properties) {
        this.http = http;
        this.config = properties.vlm();
    }

    public boolean configured() {
        return config.configured();
    }

    public String model() {
        return config.model();
    }

    public int imageMaxSide() {
        return config.imageMaxSide() > 0 ? config.imageMaxSide() : 768;
    }

    public VlmAnswer ask(String imageDataUrl, String prompt, int maxTokens) {
        if (!configured()) {
            throw ApiException.unavailable("Falta OPENROUTER_API_KEY en el .env del backend.");
        }
        Map<String, Object> body = Map.of(
                "model", config.model(),
                "max_tokens", maxTokens,
                "temperature", 0.2,
                "messages", List.of(Map.of(
                        "role", "user",
                        "content", List.of(
                                Map.of("type", "text", "text", prompt),
                                Map.of("type", "image_url", "image_url", Map.of("url", imageDataUrl))))));
        Map<String, String> headers = Map.of(
                "Authorization", "Bearer " + config.apiKey(),
                "X-Title", "Carrito ESP32");

        JsonHttp.Response response;
        try {
            String base = config.baseUrl().endsWith("/")
                    ? config.baseUrl().substring(0, config.baseUrl().length() - 1) : config.baseUrl();
            response = http.postJson(base + "/chat/completions", body, headers,
                    Duration.ofSeconds(Math.max(10, config.timeoutSeconds())));
        } catch (JsonHttp.Failure e) {
            throw ApiException.badGateway("No se pudo contactar con OpenRouter.");
        }
        if (!response.ok()) {
            throw ApiException.badGateway(errorMessage(response));
        }
        JsonNode json = http.json(response);
        // OpenRouter a veces responde 200 con un campo "error"
        if (json.hasNonNull("error")) {
            JsonNode error = json.get("error");
            String message = error.isObject() ? error.path("message").asText("error desconocido") : error.asText();
            throw ApiException.badGateway("OpenRouter: " + message);
        }
        String text = json.path("choices").path(0).path("message").path("content").asText("").trim();
        if (text.isEmpty()) {
            throw ApiException.badGateway("El modelo de visión no devolvió texto. Inténtalo de nuevo.");
        }
        return new VlmAnswer(text, json.path("model").asText(config.model()));
    }

    private String errorMessage(JsonHttp.Response response) {
        return switch (response.status()) {
            case 401 -> "OpenRouter rechazó la API key (401). Revisa OPENROUTER_API_KEY.";
            case 402 -> "No hay créditos suficientes en OpenRouter (402).";
            case 404 -> "El modelo no existe o no acepta imágenes (404). Revisa OPENROUTER_MODEL.";
            case 429 -> "Límite de uso del modelo gratuito de OpenRouter (429). Espera un momento.";
            default -> "OpenRouter respondió " + response.status() + ": " + http.detail(response);
        };
    }
}
