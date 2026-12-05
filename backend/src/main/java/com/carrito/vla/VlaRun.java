package com.carrito.vla;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// Lo escribe el hilo del lazo y lo lee /status.
public class VlaRun {

    private static final int MAX_LOG = 120;

    private final String id = UUID.randomUUID().toString();
    private final String instruction;
    private final String mode;
    private final int maxIterations;
    private final int waypointIndex;
    private final long startedNanos = System.nanoTime();
    private final Instant startedAt = Instant.now();
    private volatile boolean cancelled = false;

    private String state;
    private String message;
    private String goalEn = "";
    private String targetEs = "";
    private boolean translated = false;
    private int iteration = 0;
    private final List<Map<String, Object>> log = new ArrayList<>();
    private String lastImage;
    private List<Waypoint> lastWaypoints = List.of();
    private double totalInferenceMs = 0;
    private double totalCaptureMs = 0;
    private Long finishedNanos;

    public VlaRun(String instruction, String mode, int maxIterations, int waypointIndex) {
        this.instruction = instruction;
        this.mode = mode;
        this.maxIterations = maxIterations;
        this.waypointIndex = waypointIndex;
        this.state = "running";
        this.message = "Iniciando...";
    }

    public static VlaRun idle() {
        VlaRun run = new VlaRun("", "step", 0, 0);
        run.state = "idle";
        run.message = "Sin ejecuciones todavía.";
        run.finishedNanos = run.startedNanos;
        return run;
    }

    public String id() {
        return id;
    }

    public String instruction() {
        return instruction;
    }

    public int maxIterations() {
        return maxIterations;
    }

    public void cancel() {
        cancelled = true;
    }

    public boolean cancelled() {
        return cancelled;
    }

    public synchronized boolean running() {
        return "running".equals(state);
    }

    public synchronized String state() {
        return state;
    }

    public synchronized String message() {
        return message;
    }

    public synchronized int iteration() {
        return iteration;
    }

    public synchronized int nextIteration() {
        return ++iteration;
    }

    public synchronized void message(String text) {
        this.message = text;
    }

    public synchronized void goal(GoalTranslator.Goal goal) {
        this.goalEn = goal.goalEn();
        this.targetEs = goal.targetEs();
        this.translated = goal.translated();
    }

    public synchronized void addEntry(Map<String, Object> entry, String image, List<Waypoint> waypoints,
                                      double inferenceMs, double captureMs) {
        log.add(entry);
        if (log.size() > MAX_LOG) {
            log.remove(0);
        }
        if (image != null) {
            lastImage = image;
        }
        if (waypoints != null) {
            lastWaypoints = waypoints;
        }
        totalInferenceMs += inferenceMs;
        totalCaptureMs += captureMs;
    }

    public synchronized void annotateLast(String key, Object value) {
        if (!log.isEmpty()) {
            log.get(log.size() - 1).put(key, value);
        }
    }

    public synchronized void finish(String finalState, String finalMessage) {
        if (!"running".equals(state)) {
            return;
        }
        this.state = finalState;
        this.message = finalMessage;
        this.finishedNanos = System.nanoTime();
    }

    public synchronized Map<String, Object> snapshot() {
        long end = finishedNanos == null ? System.nanoTime() : finishedNanos;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("state", state);
        out.put("running", "running".equals(state));
        out.put("mode", mode);
        out.put("instruction", instruction);
        out.put("goalEn", goalEn);
        out.put("targetEs", targetEs);
        out.put("translated", translated);
        out.put("iteration", iteration);
        out.put("maxIterations", maxIterations);
        out.put("message", message);
        out.put("startedAt", startedAt.toString());
        out.put("elapsedSeconds", Math.round((end - startedNanos) / 1e8) / 10.0);
        out.put("waypointIndex", waypointIndex);
        out.put("avgInferenceMs", iteration == 0 ? 0 : Math.round(totalInferenceMs / iteration));
        out.put("avgCaptureMs", iteration == 0 ? 0 : Math.round(totalCaptureMs / iteration));
        out.put("log", new ArrayList<>(log.stream().map(LinkedHashMap::new).toList()));
        out.put("lastImage", lastImage);
        out.put("lastWaypoints", lastWaypoints);
        return out;
    }

    public synchronized Map<String, Object> summary() {
        Map<String, Object> out = snapshot();
        out.remove("lastImage");
        out.remove("lastWaypoints");
        return out;
    }
}
