package com.carrito;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
        "carrito.services.bridge-url=http://localhost:1",
        "carrito.services.omnivla-url=http://localhost:1",
        "carrito.llm.api-key=",
        "carrito.vlm.api-key=",
        "carrito.mongodb.uri="
})
@AutoConfigureMockMvc
class CarritoApplicationTests {

    @Autowired
    private MockMvc mvc;

    @Test
    void configNeverExposesKeys() throws Exception {
        mvc.perform(get("/api/config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.llmConfigured").value(false))
                .andExpect(jsonPath("$.historyBackend").value("memory"))
                .andExpect(jsonPath("$.llmApiKey").doesNotExist());
    }

    @Test
    void invalidManualStepIs400() throws Exception {
        mvc.perform(post("/api/motion/manual").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"forward\",\"value\":999}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());
    }

    @Test
    void bridgeDownIs502WithMessage() throws Exception {
        mvc.perform(post("/api/motion/manual").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"forward\",\"value\":20}"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").exists());
    }

    @Test
    void llmWithoutKeyIs503() throws Exception {
        mvc.perform(post("/api/motion/command").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"avanza 20 cm\"}"))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void emptyCommandIs400() throws Exception {
        mvc.perform(post("/api/motion/command").contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void vlaSettingsAndDiagnosticsRespond() throws Exception {
        mvc.perform(get("/api/vla/settings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settings.mode").value("step"));
        mvc.perform(get("/api/vla/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("idle"));
        mvc.perform(get("/api/diagnostics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bridge.ok").value(false))
                .andExpect(jsonPath("$.history.backend").value("memory"));
    }

    @Test
    void cameraUrlRoundTrip() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/camera")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"url\":\"http://192.168.1.5:8080/video\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.snapshotUrl").value("http://192.168.1.5:8080/shot.jpg"));
    }

    @Test
    void unknownRouteIs404() throws Exception {
        mvc.perform(get("/api/no-existe")).andExpect(status().isNotFound());
    }
}
