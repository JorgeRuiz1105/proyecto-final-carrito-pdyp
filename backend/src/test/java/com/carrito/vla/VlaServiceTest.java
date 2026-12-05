package com.carrito.vla;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.carrito.TestProps;
import com.carrito.bridge.BridgeClient;
import com.carrito.camera.CameraService;
import com.carrito.common.JsonHttp;
import com.carrito.config.CarritoProperties;
import com.carrito.history.HistoryService;
import com.carrito.history.InMemoryHistoryDao;
import com.carrito.llm.LlmClient;
import com.carrito.motion.ControlArbiter;
import com.carrito.motion.Step;
import com.carrito.vision.VlmClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class VlaServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final JsonHttp http = new JsonHttp(mapper, Duration.ofSeconds(1));
    private final CarritoProperties props = TestProps.create();

    class FakeCamera extends CameraService {
        FakeCamera() {
            super(http, "http://camara:8080");
        }

        @Override
        public byte[] grabJpeg() {
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                ImageIO.write(new BufferedImage(64, 48, BufferedImage.TYPE_INT_RGB), "jpeg", out);
                return out.toByteArray();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }

    class FakeOmniVla extends OmniVlaClient {
        final List<Waypoint> script;
        final List<Boolean> resets = Collections.synchronizedList(new ArrayList<>());
        int index = 0;

        FakeOmniVla(Waypoint... script) {
            super(http, "http://omnivla");
            this.script = List.of(script);
        }

        @Override
        public synchronized OmniVlaResult act(byte[] jpeg, String prompt, boolean reset) {
            resets.add(reset);
            Waypoint w = script.get(Math.min(index++, script.size() - 1));
            return new OmniVlaResult(Collections.nCopies(8, w), 1.0, 12.0, "cpu", 6);
        }

        @Override
        public void reset() {
        }
    }

    class FakeBridge extends BridgeClient {
        final List<List<Step>> executed = Collections.synchronizedList(new ArrayList<>());
        final List<double[]> drives = Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger stops = new AtomicInteger();
        volatile boolean obstacle = false;
        volatile long stepDelayMs = 0;

        FakeBridge() {
            super(http, "http://bridge");
        }

        @Override
        public double execute(List<Step> steps) {
            executed.add(steps);
            return 0.1;
        }

        @Override
        public JsonNode drive(double linear, double angular, int ttlMs) {
            drives.add(new double[] {linear, angular});
            return mapper.createObjectNode();
        }

        @Override
        public void stop() {
            stops.incrementAndGet();
        }

        @Override
        public JsonNode status() {
            ObjectNode node = mapper.createObjectNode();
            node.put("running", false);
            node.put("obstacle", obstacle);
            node.put("distance_cm", obstacle ? 9.5 : 80);
            return node;
        }

        @Override
        public boolean waitUntilIdle(double estimatedSeconds, BooleanSupplier cancelled) throws InterruptedException {
            long end = System.currentTimeMillis() + stepDelayMs;
            while (System.currentTimeMillis() < end) {
                if (cancelled.getAsBoolean()) {
                    return false;
                }
                Thread.sleep(5);
            }
            return true;
        }
    }

    class FakeVlm extends VlmClient {
        final String answer;
        final AtomicInteger calls = new AtomicInteger();

        FakeVlm(String answer) {
            super(http, props);
            this.answer = answer;
        }

        @Override
        public VlmAnswer ask(String imageDataUrl, String prompt, int maxTokens) {
            calls.incrementAndGet();
            return new VlmAnswer(answer, "fake-vlm");
        }
    }

    class FakeTranslator extends GoalTranslator {
        FakeTranslator() {
            super(new LlmClient(http, props), mapper);
        }

        @Override
        public Goal translate(String instruction) {
            return new Goal("red chair", "la silla roja", true);
        }
    }

    private VlaService service(FakeOmniVla omnivla, FakeBridge bridge, FakeVlm vlm, ControlArbiter arbiter) {
        HistoryService history = new HistoryService(new InMemoryHistoryDao(), mapper);
        return new VlaService(new FakeCamera(), omnivla, bridge, new FakeTranslator(), vlm, arbiter, history,
                mapper, props);
    }

    private static Map<String, Object> waitFinished(VlaService vla) throws InterruptedException {
        long end = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < end) {
            Map<String, Object> status = vla.status();
            if (!Boolean.TRUE.equals(status.get("running"))) {
                return status;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("El VLA no terminó a tiempo");
    }

    @Test
    void stepModeMovesThenStopsAndVlmConfirmsArrival() throws Exception {
        FakeOmniVla omnivla = new FakeOmniVla(new Waypoint(0.3, 0.1, 0), new Waypoint(0.02, 0, 0));
        FakeBridge bridge = new FakeBridge();
        FakeVlm vlm = new FakeVlm("{\"visible\": true, \"close\": true}");
        ControlArbiter arbiter = new ControlArbiter();
        VlaService vla = service(omnivla, bridge, vlm, arbiter);

        vla.start(new VlaService.RunRequest("acércate a la silla roja", null, null, null));
        assertTrue(arbiter.vlaActive());
        Map<String, Object> status = waitFinished(vla);

        assertEquals("arrived", status.get("state"));
        assertEquals("red chair", status.get("goalEn"));
        assertEquals(1, bridge.executed.size());
        assertEquals("left", bridge.executed.get(0).get(0).action());
        assertEquals(1, vlm.calls.get());
        assertEquals(List.of(true, false, false), omnivla.resets);
        assertFalse(arbiter.vlaActive());
        assertEquals(3, status.get("iteration"));
    }

    @Test
    void vlmDenialEndsAsNotReached() throws Exception {
        FakeOmniVla omnivla = new FakeOmniVla(new Waypoint(0.01, 0, 0));
        FakeVlm vlm = new FakeVlm("```json\n{\"visible\": false, \"close\": false}\n```");
        VlaService vla = service(omnivla, new FakeBridge(), vlm, new ControlArbiter());
        vla.start(new VlaService.RunRequest("ve a la puerta", "door", null, null));
        Map<String, Object> status = waitFinished(vla);
        assertEquals("not_reached", status.get("state"));
        assertEquals("door", status.get("goalEn"));
    }

    @Test
    void obstacleTriggersConfirmationImmediately() throws Exception {
        FakeOmniVla omnivla = new FakeOmniVla(new Waypoint(0.5, 0, 0));
        FakeBridge bridge = new FakeBridge();
        bridge.obstacle = true;
        FakeVlm vlm = new FakeVlm("{\"visible\": true, \"close\": true}");
        VlaService vla = service(omnivla, bridge, vlm, new ControlArbiter());
        vla.start(new VlaService.RunRequest("ve a la silla", null, null, null));
        Map<String, Object> status = waitFinished(vla);
        assertEquals("arrived", status.get("state"));
        assertEquals(1, status.get("iteration"));
        assertTrue(bridge.executed.isEmpty());
    }

    @Test
    void maxIterationsWithoutArriving() throws Exception {
        FakeOmniVla omnivla = new FakeOmniVla(new Waypoint(0.5, 0, 0));
        FakeBridge bridge = new FakeBridge();
        VlaService vla = service(omnivla, bridge, new FakeVlm("{}"), new ControlArbiter());
        vla.start(new VlaService.RunRequest("ve lejos", null, null, 3));
        Map<String, Object> status = waitFinished(vla);
        assertEquals("max_iterations", status.get("state"));
        assertEquals(3, bridge.executed.size());
    }

    @Test
    void continuousModeSendsVelocities() throws Exception {
        FakeOmniVla omnivla = new FakeOmniVla(new Waypoint(0.4, 0.1, 0), new Waypoint(0.4, 0.0, 0),
                new Waypoint(0.01, 0, 0));
        FakeBridge bridge = new FakeBridge();
        VlaService vla = service(omnivla, bridge, new FakeVlm("{\"close\": true}"), new ControlArbiter());
        vla.start(new VlaService.RunRequest("ve a la silla", null, "continuous", null));
        Map<String, Object> status = waitFinished(vla);
        assertEquals("arrived", status.get("state"));
        assertEquals(2, bridge.drives.size());
        assertTrue(bridge.drives.get(0)[1] > 0);
        assertEquals(0.0, bridge.drives.get(1)[1], 1e-9);
        assertTrue(bridge.executed.isEmpty());
    }

    @Test
    void stopCancelsTheLoopAndReleasesControl() throws Exception {
        FakeOmniVla omnivla = new FakeOmniVla(new Waypoint(0.5, 0, 0));
        FakeBridge bridge = new FakeBridge();
        bridge.stepDelayMs = 5_000;
        ControlArbiter arbiter = new ControlArbiter();
        VlaService vla = service(omnivla, bridge, new FakeVlm("{}"), arbiter);
        vla.start(new VlaService.RunRequest("ve lejos", null, null, null));
        Thread.sleep(200);
        Map<String, Object> stopped = vla.stop();
        assertEquals("stopped", stopped.get("state"));
        long end = System.currentTimeMillis() + 3000;
        while (arbiter.vlaActive() && System.currentTimeMillis() < end) {
            Thread.sleep(10);
        }
        assertFalse(arbiter.vlaActive());
        assertTrue(bridge.stops.get() >= 2);
    }

    @Test
    void secondStartWhileRunningIsRejected() throws Exception {
        FakeBridge bridge = new FakeBridge();
        bridge.stepDelayMs = 2_000;
        VlaService vla = service(new FakeOmniVla(new Waypoint(0.5, 0, 0)), bridge, new FakeVlm("{}"),
                new ControlArbiter());
        vla.start(new VlaService.RunRequest("uno", null, null, null));
        AtomicBoolean rejected = new AtomicBoolean(false);
        try {
            vla.start(new VlaService.RunRequest("dos", null, null, null));
        } catch (com.carrito.common.ApiException e) {
            rejected.set(true);
        }
        vla.stop();
        assertTrue(rejected.get());
    }

    @Test
    void parseConfirmationVariants() {
        assertEquals(Boolean.TRUE, VlaService.parseConfirmation("{\"visible\":true,\"close\":true}", mapper));
        assertEquals(Boolean.FALSE, VlaService.parseConfirmation("x {\"close\": false} y", mapper));
        assertEquals(Boolean.TRUE, VlaService.parseConfirmation("{\"close\": \"sí\"}", mapper));
        assertEquals(null, VlaService.parseConfirmation("no sé", mapper));
        assertEquals(null, VlaService.parseConfirmation("{\"visible\": true}", mapper));
    }
}
