package com.carrito.vla;

import com.carrito.motion.Step;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

// Sin encoders: se persigue un solo waypoint y se vuelve a mirar.
public final class WaypointPlanner {

    public record Decision(boolean idle, double angleDeg, double distanceCm, List<Step> steps,
                           double linear, double angular, String reason) {
    }

    private WaypointPlanner() {
    }

    public static Decision forSteps(Waypoint waypoint, VlaSettings s) {
        double x = waypoint.xM() * 100 * s.waypointScale();
        double y = waypoint.yM() * 100 * s.waypointScale();
        double distance = Math.hypot(x, y);
        double angle = Math.toDegrees(Math.atan2(y, x));   // positivo = izquierda

        if (distance < s.minForwardCm()) {
            return idle(angle, distance, "OmniVLA casi no propone movimiento.");
        }
        List<Step> steps = new ArrayList<>();
        if (Math.abs(angle) >= s.minTurnDeg()) {
            double turn = Math.min(Math.abs(angle), s.maxTurnDeg());
            steps.add(new Step(angle > 0 ? "left" : "right", Math.round(turn)));
        }
        // Solo avanza si el punto está delante y el giro alcanza a apuntarle
        if (x > 0 && Math.abs(angle) <= s.maxTurnDeg()) {
            double forward = Math.min(distance, s.maxForwardCm());
            if (forward >= s.minForwardCm()) {
                steps.add(new Step("forward", Math.round(forward)));
            }
        }
        if (steps.isEmpty()) {
            return idle(angle, distance, "El movimiento propuesto es menor que el mínimo útil.");
        }
        String reason = Math.abs(angle) >= s.minTurnDeg()
                ? String.format(Locale.ROOT, "Trayectoria hacia la %s (%.0f°, %.0f cm)",
                        angle > 0 ? "izquierda" : "derecha", Math.abs(angle), distance)
                : String.format(Locale.ROOT, "Trayectoria recta (%.0f cm)", distance);
        return new Decision(false, round1(angle), round1(distance), steps, 0, 0, reason);
    }

    // Angular proporcional al error de rumbo; sin avance a partir de maxTurnDeg.
    public static Decision forVelocity(Waypoint waypoint, VlaSettings s) {
        double x = waypoint.xM() * 100 * s.waypointScale();
        double y = waypoint.yM() * 100 * s.waypointScale();
        double distance = Math.hypot(x, y);
        double angle = Math.toDegrees(Math.atan2(y, x));

        if (distance < s.minForwardCm()) {
            return idle(angle, distance, "OmniVLA casi no propone movimiento.");
        }
        double angular = clamp(s.continuousAngularGain() * Math.toRadians(angle), s.continuousMaxAngular());
        if (Math.abs(angle) < s.minTurnDeg() / 2) {
            angular = 0;   // evita zigzag por ruido
        }
        double factor = x > 0 ? Math.max(0, 1 - Math.abs(angle) / s.maxTurnDeg()) : 0;
        double linear = s.continuousLinear() * factor;
        String reason = String.format(Locale.ROOT, "v=%.2f w=%.2f (%.0f°, %.0f cm)", linear, angular, angle, distance);
        return new Decision(false, round1(angle), round1(distance), List.of(), round3(linear), round3(angular), reason);
    }

    private static Decision idle(double angle, double distance, String reason) {
        return new Decision(true, round1(angle), round1(distance), List.of(), 0, 0, reason);
    }

    private static double clamp(double value, double limit) {
        return Math.max(-limit, Math.min(limit, value));
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private static double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}
