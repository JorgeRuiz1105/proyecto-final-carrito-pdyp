import time

import pytest
from fastapi.testclient import TestClient

from bridge import SimLink, create_app, esp32_state
from motion import Calibration, MotionController, Step, estimate_seconds


class FakeClock:
    def __init__(self) -> None:
        self.t = 100.0

    def __call__(self) -> float:
        return self.t


FAST = Calibration(cm_per_sec=1000.0, deg_per_sec=9000.0, pause_between_steps_s=0.01)


def test_step_validation_and_estimate():
    ctrl = MotionController(FAST)
    with pytest.raises(ValueError):
        ctrl.execute([Step("forward", 500)])
    with pytest.raises(ValueError):
        ctrl.execute([Step("jump", 1)])
    assert estimate_seconds([Step("forward", 20)], Calibration()) == pytest.approx(1.4)


def test_plan_runs_and_finishes():
    ctrl = MotionController(Calibration(cm_per_sec=100.0, pause_between_steps_s=0.01))
    ctrl.execute([Step("forward", 10), Step("left", 9)])
    time.sleep(0.03)
    assert ctrl.output()[0] > 0
    assert ctrl.wait_idle(3.0)
    assert ctrl.output() == (0.0, 0.0)
    assert ctrl.status()["mode"] == "idle"


def test_stop_cancels_plan():
    ctrl = MotionController(Calibration(cm_per_sec=1.0))
    ctrl.execute([Step("forward", 100)])
    time.sleep(0.02)
    ctrl.stop()
    assert ctrl.output() == (0.0, 0.0)
    assert ctrl.status()["last_stop_reason"] == "user"


def test_drive_expires_with_ttl():
    clock = FakeClock()
    ctrl = MotionController(Calibration(), clock=clock)
    ctrl.drive(0.5, 0.2, ttl_s=0.5)
    assert ctrl.output() == (0.5, 0.2)
    clock.t += 0.6
    assert ctrl.output() == (0.0, 0.0)
    assert ctrl.status()["mode"] == "idle"


def test_drive_is_clamped():
    ctrl = MotionController(Calibration(max_drive=0.6))
    ctrl.drive(5.0, -5.0, ttl_s=1)
    assert ctrl.output() == (0.6, -0.6)


def test_obstacle_blocks_forward_but_allows_turn_and_backward():
    clock = FakeClock()
    ctrl = MotionController(Calibration(obstacle_stop_cm=20), clock=clock)
    ctrl.update_distance(10)
    assert ctrl.drive(0.5, 0.0, 1)["blocked_by_obstacle"] is True
    assert ctrl.output() == (0.0, 0.0)
    ctrl.drive(-0.5, 0.0, 1)
    assert ctrl.output() == (-0.5, 0.0)
    ctrl.drive(0.0, 0.5, 1)
    assert ctrl.output() == (0.0, 0.5)
    clock.t += 5
    ctrl.drive(0.5, 0.0, 1)
    assert ctrl.output() == (0.5, 0.0)


def test_obstacle_cancels_plan():
    ctrl = MotionController(Calibration(cm_per_sec=1.0, obstacle_stop_cm=20))
    ctrl.execute([Step("forward", 100)])
    time.sleep(0.02)
    ctrl.update_distance(8)
    assert ctrl.output() == (0.0, 0.0)
    assert ctrl.wait_idle(2.0)
    assert ctrl.status()["last_stop_reason"] == "obstacle"


def test_http_api():
    ctrl = MotionController(FAST)
    client = TestClient(create_app(ctrl, SimLink(ctrl)))
    assert client.get("/health").json() == {"ok": True, "simulation": True}
    ok = client.post("/execute", json={"steps": [{"action": "forward", "value": 20}]})
    assert ok.status_code == 200 and ok.json()["accepted"]
    bad = client.post("/execute", json={"steps": [{"action": "forward", "value": 999}]})
    assert bad.status_code == 422
    unknown = client.post("/execute", json={"steps": [{"action": "fly", "value": 1}]})
    assert unknown.status_code == 422
    assert client.post("/drive", json={"linear": 0.3, "angular": 0, "ttl_ms": 300}).status_code == 200
    status = client.get("/status").json()
    assert status["mode"] == "drive" and status["simulation"] is True
    assert client.post("/stop").json() == {"stopped": True}
    assert client.get("/status").json()["mode"] == "idle"
    assert client.get("/config").json()["cm_per_sec"] == 1000.0


def test_esp32_state_uses_heartbeat():
    assert esp32_state(1, ["esp32_robot"], None)["esp32_connected"] is True
    assert esp32_state(1, ["esp32_robot"], 0.3)["esp32_connected"] is True
    stale = esp32_state(1, ["esp32_robot"], 411.5)
    assert stale["esp32_connected"] is False and stale["esp32_stale"] is True
    assert esp32_state(0, [], None)["esp32_connected"] is False
