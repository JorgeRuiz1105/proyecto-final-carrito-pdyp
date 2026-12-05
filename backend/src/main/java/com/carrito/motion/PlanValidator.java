package com.carrito.motion;

import com.carrito.common.ApiException;
import com.carrito.config.CarritoProperties;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class PlanValidator {

    private final double maxCm;
    private final double maxDeg;
    private final int maxSteps;

    @Autowired
    public PlanValidator(CarritoProperties properties) {
        this(properties.motion().maxCm(), properties.motion().maxDeg(), properties.motion().maxSteps());
    }

    public PlanValidator(double maxCm, double maxDeg, int maxSteps) {
        this.maxCm = maxCm;
        this.maxDeg = maxDeg;
        this.maxSteps = maxSteps;
    }

    public List<Step> validate(List<Step> steps) {
        if (steps == null || steps.isEmpty()) {
            return List.of();
        }
        if (steps.size() > maxSteps) {
            throw ApiException.badRequest("El plan tiene demasiados pasos (máximo " + maxSteps + ").");
        }
        List<Step> clean = new ArrayList<>();
        for (Step step : steps) {
            clean.add(validateStep(step));
        }
        return clean;
    }

    public Step validateStep(Step step) {
        if (step == null || step.action() == null) {
            throw ApiException.badRequest("Paso inválido en el plan.");
        }
        String action = step.action().trim().toLowerCase(Locale.ROOT);
        double value = step.value();
        switch (action) {
            case "forward", "backward" -> check(action, value, maxCm, "cm");
            case "left", "right" -> check(action, value, maxDeg, "grados");
            case "stop" -> value = 0;
            default -> throw ApiException.badRequest("Acción no permitida: " + action);
        }
        return new Step(action, Math.round(value * 10.0) / 10.0);
    }

    private void check(String action, double value, double max, String unit) {
        if (Double.isNaN(value) || value <= 0 || value > max) {
            throw ApiException.badRequest(String.format(Locale.ROOT,
                    "%s: el valor debe estar entre 0 y %.0f %s.", action, max, unit));
        }
    }
}
