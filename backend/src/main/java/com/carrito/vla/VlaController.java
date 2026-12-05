package com.carrito.vla;

import com.carrito.vla.VlaService.ProbeRequest;
import com.carrito.vla.VlaService.RunRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/vla")
public class VlaController {

    public record StartRequest(@NotBlank @Size(max = 200) String instruction,
                               @Size(max = 150) String goalEn,
                               String mode,
                               Integer maxIterations) {
    }

    public record ProbeBody(@Size(max = 200) String instruction, @Size(max = 150) String goalEn) {
    }

    private final VlaService vla;

    public VlaController(VlaService vla) {
        this.vla = vla;
    }

    @PostMapping("/run")
    public Map<String, Object> run(@Valid @RequestBody StartRequest request) {
        return vla.start(new RunRequest(request.instruction(), request.goalEn(), request.mode(),
                request.maxIterations()));
    }

    @PostMapping("/stop")
    public Map<String, Object> stop() {
        return vla.stop();
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        return vla.status();
    }

    @PostMapping("/probe")
    public Map<String, Object> probe(@Valid @RequestBody ProbeBody request) {
        return vla.probe(new ProbeRequest(request.instruction(), request.goalEn()));
    }

    @GetMapping("/settings")
    public Map<String, Object> settings() {
        return Map.of("settings", vla.settings(), "hardMaxIterations", vla.hardMaxIterations());
    }

    @PutMapping("/settings")
    public Map<String, Object> updateSettings(@RequestBody VlaSettings settings) {
        return Map.of("settings", vla.updateSettings(settings), "hardMaxIterations", vla.hardMaxIterations());
    }
}
