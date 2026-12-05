package com.carrito.motion;

import com.carrito.bridge.BridgeClient;
import com.carrito.history.HistoryService;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
public class MotionService {

    public record PlanResponse(String message, List<Step> steps, boolean executed,
                               double estimatedSeconds, long llmMs) {
    }

    private final MotionInterpreter interpreter;
    private final PlanValidator validator;
    private final BridgeClient bridge;
    private final ControlArbiter arbiter;
    private final HistoryService history;

    public MotionService(MotionInterpreter interpreter, PlanValidator validator, BridgeClient bridge,
                         ControlArbiter arbiter, HistoryService history) {
        this.interpreter = interpreter;
        this.validator = validator;
        this.bridge = bridge;
        this.arbiter = arbiter;
        this.history = history;
    }

    public PlanResponse command(String text, boolean execute) {
        if (execute) {
            arbiter.requireManualControl();
        }
        long started = System.nanoTime();
        MotionPlan plan;
        try {
            plan = interpreter.interpret(text.trim());
        } catch (RuntimeException e) {
            history.record("MOTION", text, "Error del LLM: " + e.getMessage(), false, null);
            throw e;
        }
        long llmMs = (System.nanoTime() - started) / 1_000_000;

        List<Step> steps;
        try {
            steps = validator.validate(plan.steps());
        } catch (RuntimeException e) {
            history.record("MOTION", text, "Plan rechazado: " + e.getMessage(), false,
                    Map.of("raw_steps", plan.steps(), "llm_ms", llmMs));
            throw e;
        }

        double estimated = 0;
        boolean executed = false;
        if (execute && !steps.isEmpty()) {
            estimated = bridge.execute(steps);
            executed = true;
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("steps", steps);
        details.put("executed", executed);
        details.put("llm_ms", llmMs);
        details.put("estimated_seconds", estimated);
        history.record("MOTION", text, plan.message(), true, details);
        return new PlanResponse(plan.message(), steps, executed, estimated, llmMs);
    }

    public PlanResponse executeSteps(List<Step> raw) {
        arbiter.requireManualControl();
        List<Step> steps = validator.validate(raw);
        if (steps.isEmpty()) {
            return new PlanResponse("Plan vacío: nada que ejecutar.", steps, false, 0, 0);
        }
        double estimated = bridge.execute(steps);
        history.record("MANUAL", "Plan revisado", steps.size() + " pasos", true, Map.of("steps", steps));
        return new PlanResponse("Plan enviado al carro.", steps, true, estimated, 0);
    }

    public PlanResponse manual(Step raw) {
        arbiter.requireManualControl();
        Step step = validator.validateStep(raw);
        double estimated = bridge.execute(List.of(step));
        history.record("MANUAL", step.action() + " " + step.value(), "Paso manual", true, Map.of("step", step));
        return new PlanResponse("Paso manual enviado.", List.of(step), true, estimated, 0);
    }

    public JsonNode drive(double linear, double angular, int ttlMs) {
        arbiter.requireManualControl();
        return bridge.drive(linear, angular, ttlMs);
    }

    public JsonNode status() {
        return bridge.status();
    }

    public JsonNode bridgeConfig() {
        return bridge.config();
    }
}
