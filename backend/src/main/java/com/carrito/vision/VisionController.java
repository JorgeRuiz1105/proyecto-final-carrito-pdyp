package com.carrito.vision;

import com.carrito.vision.VisionService.DescribeResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/vision")
public class VisionController {

    public record DescribeRequest(@Size(max = 500) String prompt) {
    }

    private final VisionService vision;

    public VisionController(VisionService vision) {
        this.vision = vision;
    }

    @PostMapping("/describe")
    public DescribeResponse describe(@Valid @RequestBody(required = false) DescribeRequest request) {
        return vision.describe(request == null ? null : request.prompt());
    }
}
