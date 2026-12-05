package com.carrito.vla;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

// Marco del robot: x hacia delante, y hacia la izquierda (m).
@JsonIgnoreProperties(ignoreUnknown = true)
public record Waypoint(@JsonProperty("x_m") double xM,
                       @JsonProperty("y_m") double yM,
                       @JsonProperty("heading_deg") double headingDeg) {
}
