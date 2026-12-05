package com.carrito.vla;

import com.carrito.common.ApiException;
import com.carrito.config.CarritoProperties;
import java.util.Locale;

public record VlaSettings(String mode, int maxIterations, int waypointIndex, double waypointScale,
                          double minTurnDeg, double maxTurnDeg, double minForwardCm, double maxForwardCm,
                          int settleMs, int stopPatience, boolean confirmWithVlm,
                          double continuousLinear, double continuousAngularGain, double continuousMaxAngular,
                          int continuousPeriodMs, int continuousTtlMs) {

    public static VlaSettings from(CarritoProperties.Vla v) {
        return new VlaSettings(v.mode(), v.maxIterations(), v.waypointIndex(), v.waypointScale(),
                v.minTurnDeg(), v.maxTurnDeg(), v.minForwardCm(), v.maxForwardCm(), v.settleMs(),
                v.stopPatience(), v.confirmWithVlm(), v.continuousLinear(), v.continuousAngularGain(),
                v.continuousMaxAngular(), v.continuousPeriodMs(), v.continuousTtlMs());
    }

    public boolean continuous() {
        return "continuous".equals(mode);
    }

    public VlaSettings withMode(String newMode) {
        return new VlaSettings(newMode, maxIterations, waypointIndex, waypointScale, minTurnDeg, maxTurnDeg,
                minForwardCm, maxForwardCm, settleMs, stopPatience, confirmWithVlm, continuousLinear,
                continuousAngularGain, continuousMaxAngular, continuousPeriodMs, continuousTtlMs);
    }

    public VlaSettings validated(int hardMaxIterations) {
        String m = mode == null ? "step" : mode.trim().toLowerCase(Locale.ROOT);
        require(m.equals("step") || m.equals("continuous"), "mode debe ser 'step' o 'continuous'");
        require(maxIterations >= 1 && maxIterations <= hardMaxIterations,
                "maxIterations debe estar entre 1 y " + hardMaxIterations);
        require(waypointIndex >= 0 && waypointIndex <= 7, "waypointIndex debe estar entre 0 y 7");
        require(waypointScale > 0 && waypointScale <= 10, "waypointScale debe estar entre 0 y 10");
        require(minTurnDeg >= 0 && minTurnDeg < maxTurnDeg && maxTurnDeg <= 180,
                "minTurnDeg < maxTurnDeg <= 180");
        require(minForwardCm >= 0 && minForwardCm < maxForwardCm && maxForwardCm <= 200,
                "minForwardCm < maxForwardCm <= 200");
        require(settleMs >= 0 && settleMs <= 5000, "settleMs debe estar entre 0 y 5000");
        require(stopPatience >= 1 && stopPatience <= 10, "stopPatience debe estar entre 1 y 10");
        require(continuousLinear >= 0 && continuousLinear <= 1, "continuousLinear debe estar entre 0 y 1");
        require(continuousAngularGain > 0 && continuousAngularGain <= 5, "continuousAngularGain entre 0 y 5");
        require(continuousMaxAngular > 0 && continuousMaxAngular <= 1, "continuousMaxAngular entre 0 y 1");
        require(continuousPeriodMs >= 100 && continuousPeriodMs <= 3000, "continuousPeriodMs entre 100 y 3000");
        require(continuousTtlMs >= 200 && continuousTtlMs <= 2000, "continuousTtlMs entre 200 y 2000");
        return withMode(m);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw ApiException.badRequest("Ajuste inválido: " + message + ".");
        }
    }
}
