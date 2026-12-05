package com.carrito.vla;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.carrito.TestProps;
import com.carrito.motion.Step;
import com.carrito.vla.WaypointPlanner.Decision;
import java.util.List;
import org.junit.jupiter.api.Test;

class WaypointPlannerTest {

    private final VlaSettings s = VlaSettings.from(TestProps.create().vla()).validated(60);

    @Test
    void straightAheadOnlyAdvancesCappedAtMaxForward() {
        Decision d = WaypointPlanner.forSteps(new Waypoint(0.5, 0.0, 0), s);
        assertFalse(d.idle());
        assertEquals(List.of(new Step("forward", 30)), d.steps());
    }

    @Test
    void targetOnTheLeftTurnsLeftThenAdvances() {
        Decision d = WaypointPlanner.forSteps(new Waypoint(0.2, 0.1, 0), s);
        assertEquals("left", d.steps().get(0).action());
        assertEquals(27.0, d.steps().get(0).value());
        assertEquals("forward", d.steps().get(1).action());
    }

    @Test
    void targetBehindOnlyTurnsByMaxTurn() {
        Decision d = WaypointPlanner.forSteps(new Waypoint(-0.2, -0.1, 0), s);
        assertEquals(List.of(new Step("right", 45)), d.steps());
    }

    @Test
    void tinyTrajectoryIsIdle() {
        assertTrue(WaypointPlanner.forSteps(new Waypoint(0.02, 0.01, 0), s).idle());
        assertTrue(WaypointPlanner.forVelocity(new Waypoint(0.02, 0.01, 0), s).idle());
    }

    @Test
    void waypointScaleChangesDistances() {
        VlaSettings doubled = new VlaSettings("step", 10, 4, 2.0, 8, 45, 5, 100, 0, 2, true,
                0.55, 1.2, 0.8, 300, 900).validated(60);
        Decision d = WaypointPlanner.forSteps(new Waypoint(0.2, 0, 0), doubled);
        assertEquals(List.of(new Step("forward", 40)), d.steps());
    }

    @Test
    void velocityModeTurnsTowardTargetAndSlowsDown() {
        Decision straight = WaypointPlanner.forVelocity(new Waypoint(0.5, 0, 0), s);
        assertEquals(0.55, straight.linear(), 1e-9);
        assertEquals(0.0, straight.angular(), 1e-9);

        Decision left = WaypointPlanner.forVelocity(new Waypoint(0.3, 0.15, 0), s);
        assertTrue(left.angular() > 0);
        assertTrue(left.linear() > 0 && left.linear() < 0.55);

        Decision sharpRight = WaypointPlanner.forVelocity(new Waypoint(0.05, -0.3, 0), s);
        assertEquals(0.0, sharpRight.linear(), 1e-9);
        assertEquals(-0.8, sharpRight.angular(), 1e-9);
    }
}
