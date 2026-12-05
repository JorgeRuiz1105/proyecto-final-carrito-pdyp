package com.carrito.system;

import com.carrito.bridge.BridgeClient;
import com.carrito.config.CarritoProperties;
import com.carrito.vla.VlaService;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class SystemController {

    private final VlaService vla;
    private final BridgeClient bridge;
    private final CarritoProperties properties;

    public SystemController(VlaService vla, BridgeClient bridge, CarritoProperties properties) {
        this.vla = vla;
        this.bridge = bridge;
        this.properties = properties;
    }

    @PostMapping("/stop")
    public Map<String, Object> stopAll() {
        boolean vlaWasRunning = vla.running();
        if (vlaWasRunning) {
            vla.stop();
        }
        bridge.stop();
        return Map.of("stopped", true, "vlaStopped", vlaWasRunning);
    }

    @GetMapping("/config")
    public Map<String, Object> config() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bridgeUrl", properties.services().bridgeUrl());
        out.put("omnivlaUrl", properties.services().omnivlaUrl());
        out.put("llmModel", properties.llm().model());
        out.put("llmBaseUrl", properties.llm().baseUrl());
        out.put("llmConfigured", properties.llm().configured());
        out.put("vlmModel", properties.vlm().model());
        out.put("vlmConfigured", properties.vlm().configured());
        out.put("historyBackend", properties.mongodb().enabled() ? "mongodb" : "memory");
        out.put("motionLimits", properties.motion());
        return out;
    }
}
