package com.carrito.common;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

// No lanza por 4xx/5xx; Failure solo si no hubo respuesta.
public class JsonHttp {

    public static class Failure extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public Failure(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public record Response(int status, String body) {

        public boolean ok() {
            return status >= 200 && status < 300;
        }
    }

    private final HttpClient client;
    private final ObjectMapper mapper;

    public JsonHttp(ObjectMapper mapper, Duration connectTimeout) {
        this.mapper = mapper;
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public ObjectMapper mapper() {
        return mapper;
    }

    public Response get(String url, Duration timeout) {
        return send(HttpRequest.newBuilder(URI.create(url)).timeout(timeout).GET().build());
    }

    public Response postJson(String url, Object body, Map<String, String> headers, Duration timeout) {
        String json;
        try {
            json = body == null ? "{}" : mapper.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("No se pudo serializar la petición", e);
        }
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
        headers.forEach(builder::header);
        return send(builder.build());
    }

    public Response postBytes(String url, byte[] body, String contentType, Duration timeout) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(timeout)
                .header("Content-Type", contentType)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        return send(request);
    }

    // Quien llama debe cerrar el InputStream.
    public HttpResponse<InputStream> stream(String url, Duration timeout) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(timeout).GET().build();
        try {
            return client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (IOException e) {
            throw new Failure(e.getClass().getSimpleName() + ": " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Failure("Petición interrumpida", e);
        }
    }

    public JsonNode json(Response response) {
        try {
            return mapper.readTree(response.body() == null || response.body().isBlank() ? "{}" : response.body());
        } catch (JsonProcessingException e) {
            return mapper.createObjectNode();
        }
    }

    public String detail(Response response) {
        JsonNode node = json(response);
        JsonNode detail = node.has("detail") ? node.get("detail") : node.get("error");
        if (detail != null && detail.isTextual() && !detail.asText().isBlank()) {
            return detail.asText();
        }
        if (detail != null && detail.isArray() && detail.size() > 0) {
            JsonNode first = detail.get(0);
            return first.path("msg").asText("petición inválida");
        }
        return "respuesta " + response.status();
    }

    private Response send(HttpRequest request) {
        try {
            HttpResponse<String> response = client.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return new Response(response.statusCode(), response.body());
        } catch (IOException e) {
            throw new Failure(e.getClass().getSimpleName() + ": " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Failure("Petición interrumpida", e);
        }
    }
}
