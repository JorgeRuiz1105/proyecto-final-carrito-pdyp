package com.carrito.motion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class SensorGuardTest {

    @Test
    void withoutReadingThePlanIsUntouched() {
        List<Step> plan = List.of(new Step("forward", 100));
        SensorGuard.Result r = SensorGuard.apply(plan, null, 15);
        assertEquals(plan, r.steps());
        assertTrue(r.notes().isEmpty());
    }

    @Test
    void forwardIsShortenedToKeepTheMargin() {
        SensorGuard.Result r = SensorGuard.apply(List.of(new Step("forward", 100)), 50.0, 15);
        assertEquals(List.of(new Step("forward", 35)), r.steps());
        assertEquals(1, r.notes().size());
    }

    @Test
    void forwardIsDroppedWhenAlreadyTooClose() {
        SensorGuard.Result r = SensorGuard.apply(List.of(new Step("forward", 20), new Step("left", 90)), 12.0, 15);
        assertEquals(List.of(new Step("left", 90)), r.steps());
    }

    @Test
    void clearanceAccumulatesAcrossStepsAndBackwardGivesRoomBack() {
        SensorGuard.Result r = SensorGuard.apply(List.of(
                new Step("forward", 20), new Step("forward", 20), new Step("backward", 10), new Step("forward", 30)),
                60.0, 15);
        // 45 cm libres: 20 + 20 (quedan 5), retrocede 10 (quedan 15), el último se acorta a 15
        assertEquals(List.of(new Step("forward", 20), new Step("forward", 20), new Step("backward", 10),
                new Step("forward", 15)), r.steps());
    }

    @Test
    void afterTheFirstTurnNothingIsChanged() {
        List<Step> plan = List.of(new Step("right", 90), new Step("forward", 150));
        assertEquals(plan, SensorGuard.apply(plan, 30.0, 15).steps());
    }

    @Test
    void forwardUntilResetsTheKnownClearance() {
        SensorGuard.Result r = SensorGuard.apply(List.of(new Step("forward_until", 30), new Step("forward", 40)),
                200.0, 15);
        assertEquals(List.of(new Step("forward_until", 30), new Step("forward", 15)), r.steps());
    }
}
