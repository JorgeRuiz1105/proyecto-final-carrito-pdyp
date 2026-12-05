package com.carrito.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "carrito")
public record CarritoProperties(
        Services services,
        Llm llm,
        Vlm vlm,
        Mongodb mongodb,
        Motion motion,
        Vla vla) {

    public record Services(String bridgeUrl, String omnivlaUrl, String cameraUrl) {
    }

    public record Llm(String baseUrl, String apiKey, String model, String reasoningEffort,
                      boolean structuredOutput, int timeoutSeconds) {

        public boolean configured() {
            return apiKey != null && !apiKey.isBlank();
        }
    }

    public record Vlm(String baseUrl, String apiKey, String model, int imageMaxSide, int timeoutSeconds) {

        public boolean configured() {
            return apiKey != null && !apiKey.isBlank();
        }
    }

    public record Mongodb(String uri, String database) {

        public boolean enabled() {
            return uri != null && !uri.isBlank();
        }
    }

    public record Motion(double maxCm, double maxDeg, int maxSteps) {
    }

    public record Vla(String mode, int maxIterations, int hardMaxIterations, int waypointIndex,
                      double waypointScale, double minTurnDeg, double maxTurnDeg, double minForwardCm,
                      double maxForwardCm, int settleMs, int stopPatience, boolean confirmWithVlm,
                      double continuousLinear, double continuousAngularGain, double continuousMaxAngular,
                      int continuousPeriodMs, int continuousTtlMs) {
    }
}
