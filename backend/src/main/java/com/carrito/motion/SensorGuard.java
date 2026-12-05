package com.carrito.motion;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

// Solo se razona sobre los pasos previos al primer giro: el sensor mira al frente actual.
public final class SensorGuard {

    public record Result(List<Step> steps, List<String> notes) {
    }

    private SensorGuard() {
    }

    public static Result apply(List<Step> steps, Double distanceCm, double marginCm) {
        List<String> notes = new ArrayList<>();
        if (distanceCm == null || steps.isEmpty()) {
            return new Result(steps, notes);
        }
        List<Step> out = new ArrayList<>();
        double clearance = distanceCm - marginCm;   // avance posible sin pasar del margen
        boolean known = true;
        for (Step step : steps) {
            String action = step.action();
            if (known && action.equals("forward")) {
                double allowed = Math.floor(Math.max(0, clearance));
                if (allowed < 1) {
                    notes.add(String.format(Locale.ROOT,
                            "Se omitió 'avanzar %.0f cm': el obstáculo está a %.0f cm y el margen es %.0f cm.",
                            step.value(), distanceCm, marginCm));
                    continue;
                }
                if (step.value() > allowed) {
                    notes.add(String.format(Locale.ROOT,
                            "'Avanzar %.0f cm' se acortó a %.0f cm: el obstáculo está a %.0f cm (margen %.0f cm).",
                            step.value(), allowed, distanceCm, marginCm));
                    out.add(new Step("forward", allowed));
                    clearance -= allowed;
                } else {
                    out.add(step);
                    clearance -= step.value();
                }
            } else if (known && action.equals("backward")) {
                out.add(step);
                clearance += step.value();
            } else if (known && action.equals("forward_until")) {
                out.add(step);
                clearance = step.value() - marginCm;   // tras parar, queda a 'value' del obstáculo
            } else {
                if (action.equals("left") || action.equals("right")) {
                    known = false;
                }
                out.add(step);
            }
        }
        return new Result(out, notes);
    }
}
