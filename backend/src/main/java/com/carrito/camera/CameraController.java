package com.carrito.camera;

import com.carrito.camera.CameraService.CameraUrls;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/camera")
public class CameraController {

    public record CameraRequest(@Size(max = 500) String url) {
    }

    private final CameraService camera;

    public CameraController(CameraService camera) {
        this.camera = camera;
    }

    @GetMapping
    public CameraUrls get() {
        return camera.urls();
    }

    @PutMapping
    public CameraUrls set(@RequestBody CameraRequest request) {
        return camera.configure(request.url());
    }

    @GetMapping("/snapshot")
    public ResponseEntity<byte[]> snapshot() {
        long started = System.nanoTime();
        byte[] jpeg = camera.grabJpeg();
        long ms = (System.nanoTime() - started) / 1_000_000;
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.noStore())
                .header("X-Capture-Ms", Long.toString(ms))
                .body(jpeg);
    }
}
