package com.carrito.vla;

import com.carrito.bridge.BridgeClient;
import com.carrito.camera.CameraService;
import com.carrito.common.ApiException;
import com.carrito.config.CarritoProperties;
import com.carrito.history.HistoryService;
import com.carrito.motion.ControlArbiter;
import com.carrito.vision.VlmClient;
import com.carrito.vla.GoalTranslator.Goal;
import com.carrito.vla.WaypointPlanner.Decision;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class VlaService {

    private static final Logger log = LoggerFactory.getLogger(VlaService.class);

    static final String CONFIRM_PROMPT = """
            Cámara frontal de un carrito robot, a pocos centímetros del suelo. Objetivo: "%s". \
            Responde SOLO este JSON: {"visible": true, "close": false}. visible: si se ve el objetivo. \
            close: si el objetivo está justo delante del carrito, a menos de unos 40 cm.""";

    public record RunRequest(String instruction, String goalEn, String mode, Integer maxIterations) {
    }

    public record ProbeRequest(String instruction, String goalEn) {
    }

    private final CameraService camera;
    private final OmniVlaClient omnivla;
    private final BridgeClient bridge;
    private final GoalTranslator translator;
    private final VlmClient vlm;
    private final ControlArbiter arbiter;
    private final HistoryService history;
    private final ObjectMapper mapper;
    private final int hardMaxIterations;
    private final AtomicReference<VlaSettings> settings;

    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "vla-loop");
        thread.setDaemon(true);
        return thread;
    });
    // Evita que el lazo mande una orden justo después de Detener.
    private final Object motionGate = new Object();
    private volatile VlaRun current = VlaRun.idle();
    private volatile Future<?> future;

    public VlaService(CameraService camera, OmniVlaClient omnivla, BridgeClient bridge, GoalTranslator translator,
                      VlmClient vlm, ControlArbiter arbiter, HistoryService history, ObjectMapper mapper,
                      CarritoProperties properties) {
        this.camera = camera;
        this.omnivla = omnivla;
        this.bridge = bridge;
        this.translator = translator;
        this.vlm = vlm;
        this.arbiter = arbiter;
        this.history = history;
        this.mapper = mapper;
        this.hardMaxIterations = Math.max(1, properties.vla().hardMaxIterations());
        this.settings = new AtomicReference<>(VlaSettings.from(properties.vla()).validated(hardMaxIterations));
    }

    public synchronized Map<String, Object> start(RunRequest request) {
        String instruction = request.instruction() == null ? "" : request.instruction().trim();
        if (instruction.isEmpty()) {
            throw ApiException.badRequest("La instrucción está vacía.");
        }
        if (!camera.urls().configured()) {
            throw ApiException.badRequest("Configura primero la URL de la cámara (pestaña Cámara).");
        }
        VlaSettings base = settings.get();
        VlaSettings s = request.mode() == null || request.mode().isBlank()
                ? base : base.withMode(request.mode()).validated(hardMaxIterations);
        int maxIterations = request.maxIterations() == null ? s.maxIterations()
                : Math.max(1, Math.min(request.maxIterations(), hardMaxIterations));

        if (!arbiter.tryAcquireForVla()) {
            throw ApiException.conflict("Ya hay una instrucción del VLA en ejecución. Detenla primero.");
        }
        VlaRun run = new VlaRun(instruction, s.mode(), maxIterations, s.waypointIndex());
        current = run;
        String goalEn = request.goalEn() == null ? "" : request.goalEn().trim();
        try {
            future = executor.submit(() -> loop(run, s, goalEn));
        } catch (RuntimeException e) {
            arbiter.releaseVla();
            throw e;
        }
        return run.snapshot();
    }

    public Map<String, Object> stop() {
        VlaRun run = current;
        run.cancel();
        synchronized (motionGate) {
            bridge.stopQuietly();
        }
        Future<?> running = future;
        if (running != null) {
            running.cancel(true);
        }
        run.finish("stopped", "Detenido por el usuario.");
        return run.snapshot();
    }

    public Map<String, Object> status() {
        Map<String, Object> snapshot = current.snapshot();
        snapshot.put("settings", settings.get());
        return snapshot;
    }

    public boolean running() {
        return current.running();
    }

    public VlaSettings settings() {
        return settings.get();
    }

    public VlaSettings updateSettings(VlaSettings next) {
        VlaSettings valid = next.validated(hardMaxIterations);
        settings.set(valid);
        return valid;
    }

    public int hardMaxIterations() {
        return hardMaxIterations;
    }

    public Map<String, Object> probe(ProbeRequest request) {
        if (arbiter.vlaActive()) {
            throw ApiException.conflict("El VLA está en ejecución. Detenlo para hacer una prueba.");
        }
        String instruction = request.instruction() == null ? "" : request.instruction().trim();
        String goalEnRaw = request.goalEn() == null ? "" : request.goalEn().trim();
        if (instruction.isEmpty() && goalEnRaw.isEmpty()) {
            throw ApiException.badRequest("Escribe una instrucción o un objetivo en inglés.");
        }
        Goal goal = !goalEnRaw.isEmpty() ? new Goal(goalEnRaw, instruction.isEmpty() ? goalEnRaw : instruction, false)
                : translator.translate(instruction);
        VlaSettings s = settings.get();

        long t0 = System.nanoTime();
        byte[] frame = camera.grabJpeg();
        long captureMs = (System.nanoTime() - t0) / 1_000_000;
        OmniVlaResult result = omnivla.act(frame, goal.goalEn(), true);
        Waypoint chosen = pick(result, s);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("goalEn", goal.goalEn());
        out.put("targetEs", goal.targetEs());
        out.put("translated", goal.translated());
        out.put("waypoints", result.waypoints());
        out.put("waypointIndex", s.waypointIndex());
        out.put("stepDecision", WaypointPlanner.forSteps(chosen, s));
        out.put("velocityDecision", WaypointPlanner.forVelocity(chosen, s));
        out.put("inferenceMs", result.inferenceMs());
        out.put("captureMs", captureMs);
        out.put("device", result.device());
        out.put("image", CameraService.toDataUrl(frame, 480, 0.75f));
        return out;
    }

    void loop(VlaRun run, VlaSettings s, String goalEnOverride) {
        try {
            bridge.stop();   // también comprueba que el puente responde
            run.message("Preparando la instrucción...");
            Goal goal = goalEnOverride.isEmpty() ? translator.translate(run.instruction())
                    : new Goal(goalEnOverride, run.instruction(), false);
            run.goal(goal);
            checkCancelled(run);
            omnivla.reset();

            int idleCount = 0;
            while (run.iteration() < run.maxIterations()) {
                checkCancelled(run);
                long loopStart = System.nanoTime();
                int iteration = run.nextIteration();
                run.message("Iteración " + iteration + ": mirando la cámara...");

                long t0 = System.nanoTime();
                byte[] frame = camera.grabJpeg();
                double captureMs = (System.nanoTime() - t0) / 1e6;
                checkCancelled(run);

                OmniVlaResult result = omnivla.act(frame, goal.goalEn(), iteration == 1);
                Waypoint chosen = pick(result, s);
                Decision decision = s.continuous() ? WaypointPlanner.forVelocity(chosen, s)
                        : WaypointPlanner.forSteps(chosen, s);
                Double distanceCm = obstacleDistance();
                boolean obstacle = distanceCm != null;

                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("iteration", iteration);
                entry.put("xM", chosen.xM());
                entry.put("yM", chosen.yM());
                entry.put("angleDeg", decision.angleDeg());
                entry.put("distanceCm", decision.distanceCm());
                entry.put("inferenceMs", Math.round(result.inferenceMs()));
                entry.put("captureMs", Math.round(captureMs));
                entry.put("reason", decision.reason());
                entry.put("steps", decision.steps());
                entry.put("linear", decision.linear());
                entry.put("angular", decision.angular());
                entry.put("idle", decision.idle());
                if (obstacle) {
                    entry.put("obstacleCm", distanceCm);
                }
                run.addEntry(entry, CameraService.toDataUrl(frame, 480, 0.7f), result.waypoints(),
                        result.inferenceMs(), captureMs);

                if (decision.idle() || obstacle) {
                    if (s.continuous()) {
                        stopMotion(run);
                    }
                    idleCount = obstacle ? s.stopPatience() : idleCount + 1;
                    if (idleCount >= s.stopPatience()) {
                        finishWithConfirmation(run, s, frame, obstacle, goal.targetEs());
                        return;
                    }
                    run.message("Iteración " + iteration + ": " + decision.reason() + " Volviendo a mirar...");
                    Thread.sleep(s.settleMs());
                    continue;
                }
                idleCount = 0;
                run.message("Iteración " + iteration + ": " + decision.reason());

                if (s.continuous()) {
                    synchronized (motionGate) {
                        checkCancelled(run);
                        bridge.drive(decision.linear(), decision.angular(), s.continuousTtlMs());
                    }
                    long elapsedMs = (System.nanoTime() - loopStart) / 1_000_000;
                    Thread.sleep(Math.max(0, s.continuousPeriodMs() - elapsedMs));
                } else {
                    double estimated;
                    synchronized (motionGate) {
                        checkCancelled(run);
                        estimated = bridge.execute(decision.steps());
                    }
                    if (!bridge.waitUntilIdle(estimated, run::cancelled)) {
                        throw new CancellationException();
                    }
                    if (lastStopWasObstacle()) {
                        run.annotateLast("note", "El HC-SR04 frenó el avance por un obstáculo.");
                    }
                    Thread.sleep(s.settleMs());
                }
            }
            stopMotion(run);
            run.finish("max_iterations", "Se alcanzó el máximo de " + run.maxIterations()
                    + " iteraciones sin llegar.");
        } catch (CancellationException | InterruptedException e) {
            bridge.stopQuietly();
            run.finish("stopped", "Detenido por el usuario.");
        } catch (ApiException e) {
            bridge.stopQuietly();
            if (run.cancelled()) {
                run.finish("stopped", "Detenido por el usuario.");
            } else {
                run.finish("error", e.getMessage());
            }
        } catch (RuntimeException e) {
            log.error("Error inesperado en el lazo del VLA", e);
            bridge.stopQuietly();
            run.finish("error", "Error inesperado: " + e.getClass().getSimpleName() + ": " + e.getMessage());
        } finally {
            arbiter.releaseVla();
            history.record("VLA", run.instruction(), run.message(), "arrived".equals(run.state()), run.summary());
        }
    }

    private void finishWithConfirmation(VlaRun run, VlaSettings s, byte[] frame, boolean obstacle,
                                        String targetEs) {
        stopMotion(run);
        String why = obstacle ? "El HC-SR04 detectó algo muy cerca" : "OmniVLA dejó de proponer movimiento";
        if (!s.confirmWithVlm() || !vlm.configured()) {
            run.finish("arrived", why + ": se considera que llegó.");
            return;
        }
        run.message(why + ": confirmando con el VLM...");
        Boolean confirmed = confirmArrival(frame, targetEs);
        run.annotateLast("vlmConfirmation", confirmed);
        if (confirmed == null) {
            run.finish("arrived", why + " (el VLM no pudo confirmarlo).");
        } else if (confirmed) {
            run.finish("arrived", "Llegó: el VLM confirma que el objetivo está delante.");
        } else {
            run.finish("not_reached", why + ", pero el VLM no ve el objetivo delante. Prueba otra instrucción"
                    + " o acerca el carro.");
        }
    }

    Boolean confirmArrival(byte[] frame, String target) {
        try {
            String prompt = String.format(CONFIRM_PROMPT, target.replace('"', '\''));
            String answer = vlm.ask(CameraService.toDataUrl(frame, vlm.imageMaxSide(), 0.8f), prompt, 80).text();
            return parseConfirmation(answer, mapper);
        } catch (RuntimeException e) {
            log.warn("El VLM no pudo confirmar la llegada: {}", e.getMessage());
            return null;
        }
    }

    static Boolean parseConfirmation(String text, ObjectMapper mapper) {
        if (text == null) {
            return null;
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            JsonNode json = mapper.readTree(text.substring(start, end + 1));
            JsonNode close = json.get("close");
            if (close == null || close.isNull()) {
                return null;
            }
            if (close.isBoolean()) {
                return close.asBoolean();
            }
            String value = close.asText("").trim().toLowerCase();
            return value.equals("true") || value.equals("si") || value.equals("sí") || value.equals("yes");
        } catch (Exception e) {
            return null;
        }
    }

    private Waypoint pick(OmniVlaResult result, VlaSettings s) {
        List<Waypoint> waypoints = result.waypoints();
        if (waypoints.size() <= s.waypointIndex()) {
            throw ApiException.badGateway("OmniVLA devolvió una trayectoria incompleta.");
        }
        return waypoints.get(s.waypointIndex());
    }

    private Double obstacleDistance() {
        try {
            JsonNode status = bridge.status();
            if (status.path("obstacle").asBoolean(false)) {
                return status.path("distance_cm").asDouble();
            }
        } catch (RuntimeException e) {
            log.debug("Sin estado del puente: {}", e.getMessage());
        }
        return null;
    }

    private boolean lastStopWasObstacle() {
        try {
            return "obstacle".equals(bridge.status().path("last_stop_reason").asText(""));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void stopMotion(VlaRun run) {
        synchronized (motionGate) {
            bridge.stopQuietly();
        }
    }

    private static void checkCancelled(VlaRun run) {
        if (run.cancelled() || Thread.currentThread().isInterrupted()) {
            throw new CancellationException();
        }
    }

    @PreDestroy
    public void shutdown() {
        if (running()) {
            stop();
        }
        executor.shutdownNow();
    }
}
