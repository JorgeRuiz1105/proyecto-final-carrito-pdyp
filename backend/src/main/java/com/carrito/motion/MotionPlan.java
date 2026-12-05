package com.carrito.motion;

import java.util.List;

public record MotionPlan(String message, List<Step> steps) {
}
