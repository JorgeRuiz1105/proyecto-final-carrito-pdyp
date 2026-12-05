package com.carrito.vla;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record OmniVlaResult(List<Waypoint> waypoints,
                            double distance,
                            @JsonProperty("inference_ms") double inferenceMs,
                            String device,
                            @JsonProperty("context_frames") int contextFrames) {
}
