package com.carrito.vision;

import com.carrito.camera.CameraService;
import com.carrito.history.HistoryService;
import com.carrito.vision.VlmClient.VlmAnswer;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
public class VisionService {

    public static final String DEFAULT_PROMPT = """
            Eres los ojos de un carrito robot pequeño, con la cámara a pocos centímetros del suelo. \
            Describe en español, en 2 o 3 frases, lo que ves: objetos, personas, obstáculos y si hay \
            espacio libre para avanzar. Sé breve y no inventes lo que no se vea con claridad.""";

    public record DescribeResponse(String description, String model, String image,
                                   long captureMs, long vlmMs) {
    }

    private final CameraService camera;
    private final VlmClient vlm;
    private final HistoryService history;

    public VisionService(CameraService camera, VlmClient vlm, HistoryService history) {
        this.camera = camera;
        this.vlm = vlm;
        this.history = history;
    }

    public DescribeResponse describe(String customPrompt) {
        String prompt = customPrompt == null || customPrompt.isBlank() ? DEFAULT_PROMPT : customPrompt.trim();
        long t0 = System.nanoTime();
        byte[] frame = camera.grabJpeg();
        long captureMs = (System.nanoTime() - t0) / 1_000_000;
        String image = CameraService.toDataUrl(frame, vlm.imageMaxSide(), 0.8f);

        long t1 = System.nanoTime();
        VlmAnswer answer;
        try {
            answer = vlm.ask(image, prompt, 300);
        } catch (RuntimeException e) {
            history.record("VISION", prompt, "Error: " + e.getMessage(), false, null);
            throw e;
        }
        long vlmMs = (System.nanoTime() - t1) / 1_000_000;
        history.record("VISION", customPrompt == null || customPrompt.isBlank() ? "(descripción general)" : prompt,
                answer.text(), true, Map.of("model", answer.model(), "vlm_ms", vlmMs, "capture_ms", captureMs));
        return new DescribeResponse(answer.text(), answer.model(), image, captureMs, vlmMs);
    }
}
