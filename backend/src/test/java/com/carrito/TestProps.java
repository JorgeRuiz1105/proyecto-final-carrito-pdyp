package com.carrito;

import com.carrito.config.CarritoProperties;

public final class TestProps {

    private TestProps() {
    }

    public static CarritoProperties create() {
        return create("http://localhost:1", "http://localhost:2", "", "");
    }

    public static CarritoProperties create(String bridgeUrl, String omnivlaUrl, String llmBaseUrl, String vlmBaseUrl) {
        return new CarritoProperties(
                new CarritoProperties.Services(bridgeUrl, omnivlaUrl, ""),
                new CarritoProperties.Llm(llmBaseUrl, "test-key", "openai/gpt-oss-20b", "low", true, 10),
                new CarritoProperties.Vlm(vlmBaseUrl, "test-key", "openrouter/free", 768, 10),
                new CarritoProperties.Mongodb("", "carrito"),
                new CarritoProperties.Motion(200, 360, 8),
                new CarritoProperties.Vla("step", 10, 60, 4, 1.0, 8, 45, 5, 30, 0, 2, true,
                        0.55, 1.2, 0.8, 100, 900));
    }
}
