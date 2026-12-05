package com.carrito.vla;

import com.carrito.common.ApiException;
import com.carrito.common.JsonHttp;
import com.carrito.config.CarritoProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class OmniVlaClient {

    private final JsonHttp http;
    private final String baseUrl;

    @Autowired
    public OmniVlaClient(JsonHttp http, CarritoProperties properties) {
        this(http, properties.services().omnivlaUrl());
    }

    public OmniVlaClient(JsonHttp http, String baseUrl) {
        this.http = http;
        String clean = baseUrl == null ? "" : baseUrl.trim();
        this.baseUrl = clean.endsWith("/") ? clean.substring(0, clean.length() - 1) : clean;
    }

    public String baseUrl() {
        return baseUrl;
    }

    public OmniVlaResult act(byte[] jpeg, String prompt, boolean reset) {
        String url = baseUrl + "/act?prompt=" + URLEncoder.encode(prompt, StandardCharsets.UTF_8) + "&reset=" + reset;
        JsonHttp.Response response;
        try {
            response = http.postBytes(url, jpeg, "image/jpeg", Duration.ofSeconds(30));
        } catch (JsonHttp.Failure e) {
            throw unreachable();
        }
        if (response.status() == 503) {
            throw ApiException.unavailable("OmniVLA: " + http.detail(response));
        }
        if (!response.ok()) {
            throw ApiException.badGateway("OmniVLA: " + http.detail(response));
        }
        try {
            OmniVlaResult result = http.mapper().readValue(response.body(), OmniVlaResult.class);
            if (result.waypoints() == null || result.waypoints().isEmpty()) {
                throw ApiException.badGateway("OmniVLA devolvió una trayectoria vacía.");
            }
            return result;
        } catch (JsonProcessingException e) {
            throw ApiException.badGateway("OmniVLA devolvió una respuesta inesperada.");
        }
    }

    public void reset() {
        try {
            JsonHttp.Response response = http.postJson(baseUrl + "/reset", null, Map.of(), Duration.ofSeconds(10));
            if (!response.ok()) {
                throw ApiException.badGateway("OmniVLA: " + http.detail(response));
            }
        } catch (JsonHttp.Failure e) {
            throw unreachable();
        }
    }

    public JsonNode health() {
        try {
            JsonHttp.Response response = http.get(baseUrl + "/health", Duration.ofSeconds(3));
            return http.json(response);
        } catch (JsonHttp.Failure e) {
            ObjectNode node = http.mapper().createObjectNode();
            node.put("ok", false);
            node.put("status", "unreachable");
            node.put("error", "No se pudo contactar con OmniVLA en " + baseUrl);
            return node;
        }
    }

    private ApiException unreachable() {
        return ApiException.badGateway("No se pudo contactar con el servicio OmniVLA en " + baseUrl
                + ". ¿Está el contenedor omnivla en marcha?");
    }
}
