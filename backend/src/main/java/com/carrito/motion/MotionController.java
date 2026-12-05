package com.carrito.motion;

import com.carrito.motion.MotionService.PlanResponse;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/motion")
public class MotionController {

    public record CommandRequest(@NotBlank @Size(max = 300) String text, Boolean execute) {
    }

    public record ExecuteRequest(@NotNull @Size(min = 1, max = 20) List<Step> steps) {
    }

    public record ManualRequest(@NotBlank String action, double value) {
    }

    public record DriveRequest(@DecimalMin("-1.0") @DecimalMax("1.0") double linear,
                               @DecimalMin("-1.0") @DecimalMax("1.0") double angular,
                               @Min(50) @Max(2000) Integer ttlMs) {
    }

    private final MotionService motion;

    public MotionController(MotionService motion) {
        this.motion = motion;
    }

    @PostMapping("/command")
    public PlanResponse command(@Valid @RequestBody CommandRequest request) {
        return motion.command(request.text(), request.execute() == null || request.execute());
    }

    @PostMapping("/execute")
    public PlanResponse execute(@Valid @RequestBody ExecuteRequest request) {
        return motion.executeSteps(request.steps());
    }

    @PostMapping("/manual")
    public PlanResponse manual(@Valid @RequestBody ManualRequest request) {
        return motion.manual(new Step(request.action(), request.value()));
    }

    @PostMapping("/drive")
    public JsonNode drive(@Valid @RequestBody DriveRequest request) {
        return motion.drive(request.linear(), request.angular(), request.ttlMs() == null ? 500 : request.ttlMs());
    }

    @GetMapping("/status")
    public JsonNode status() {
        return motion.status();
    }

    @GetMapping("/config")
    public JsonNode config() {
        return motion.bridgeConfig();
    }
}
