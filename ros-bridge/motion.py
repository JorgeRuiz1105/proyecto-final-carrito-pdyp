from __future__ import annotations

import os
import threading
import time
from dataclasses import asdict, dataclass
from typing import Callable, List, Optional, Sequence, Tuple

ACTIONS = ("forward", "backward", "left", "right", "stop")


def _env(name: str, default: str) -> float:
    return float(os.getenv(name, default))


@dataclass(frozen=True)
class Calibration:
    linear_speed: float = 0.8
    angular_speed: float = 0.8
    # Medido con cinta
    cm_per_sec: float = 20.0
    deg_per_sec: float = 90.0
    max_cm: float = 200.0
    max_deg: float = 360.0
    pause_between_steps_s: float = 0.4
    max_drive: float = 1.0
    # 0 desactiva el freno por obstáculo
    obstacle_stop_cm: float = 15.0
    distance_max_age_s: float = 0.6

    @staticmethod
    def from_env() -> "Calibration":
        return Calibration(
            linear_speed=_env("LINEAR_SPEED", "0.8"),
            angular_speed=_env("ANGULAR_SPEED", "0.8"),
            cm_per_sec=_env("CM_PER_SEC", "20.0"),
            deg_per_sec=_env("DEG_PER_SEC", "90.0"),
            max_cm=_env("MAX_CM", "200"),
            max_deg=_env("MAX_DEG", "360"),
            pause_between_steps_s=_env("PAUSE_BETWEEN_STEPS_S", "0.4"),
            max_drive=_env("MAX_DRIVE", "1.0"),
            obstacle_stop_cm=_env("OBSTACLE_STOP_CM", "15"),
            distance_max_age_s=_env("DISTANCE_MAX_AGE_S", "0.6"),
        )

    def as_dict(self) -> dict:
        return asdict(self)


@dataclass(frozen=True)
class Step:
    action: str
    value: float = 0.0


def validate_step(step: Step, cal: Calibration) -> None:
    if step.action not in ACTIONS:
        raise ValueError(f"Acción no permitida: {step.action}")
    if step.action in ("forward", "backward") and not 0 < step.value <= cal.max_cm:
        raise ValueError(f"{step.action}: el valor debe estar entre 0 y {cal.max_cm:g} cm")
    if step.action in ("left", "right") and not 0 < step.value <= cal.max_deg:
        raise ValueError(f"{step.action}: el valor debe estar entre 0 y {cal.max_deg:g} grados")


def step_to_motion(step: Step, cal: Calibration) -> Tuple[float, float, float]:
    # angular positivo = girar a la izquierda
    if step.action == "forward":
        return cal.linear_speed, 0.0, step.value / cal.cm_per_sec
    if step.action == "backward":
        return -cal.linear_speed, 0.0, step.value / cal.cm_per_sec
    if step.action == "left":
        return 0.0, cal.angular_speed, step.value / cal.deg_per_sec
    if step.action == "right":
        return 0.0, -cal.angular_speed, step.value / cal.deg_per_sec
    return 0.0, 0.0, 0.0


def estimate_seconds(steps: Sequence[Step], cal: Calibration) -> float:
    return sum(step_to_motion(s, cal)[2] + cal.pause_between_steps_s for s in steps)


def _clamp(value: float, limit: float) -> float:
    return max(-limit, min(limit, value))


class MotionController:

    def __init__(self, cal: Calibration, clock: Callable[[], float] = time.monotonic) -> None:
        self.cal = cal
        self._clock = clock
        self._lock = threading.RLock()
        self._cancel = threading.Event()
        self._thread: Optional[threading.Thread] = None
        self._linear = 0.0
        self._angular = 0.0
        self._deadline: Optional[float] = None
        self._mode = "idle"
        self._index = 0
        self._total = 0
        self._current: Optional[str] = None
        self._last_stop_reason: Optional[str] = None
        self._distance_cm: Optional[float] = None
        self._distance_at: Optional[float] = None
        self._published = (0.0, 0.0)
        self._plan_id = 0

    def update_distance(self, cm: float) -> None:
        with self._lock:
            self._distance_cm = float(cm)
            self._distance_at = self._clock()

    def distance_age(self) -> Optional[float]:
        with self._lock:
            return None if self._distance_at is None else self._clock() - self._distance_at

    def _fresh_distance(self) -> Optional[float]:
        if self._distance_at is None:
            return None
        if self._clock() - self._distance_at > self.cal.distance_max_age_s:
            return None
        return self._distance_cm

    def _obstacle(self) -> bool:
        distance = self._fresh_distance()
        return (self.cal.obstacle_stop_cm > 0 and distance is not None
                and 0 < distance < self.cal.obstacle_stop_cm)

    def output(self) -> Tuple[float, float]:
        with self._lock:
            if self._deadline is not None and self._clock() > self._deadline:
                self._linear, self._angular, self._deadline = 0.0, 0.0, None
                if self._mode == "drive":
                    self._mode = "idle"
            linear, angular = self._linear, self._angular
            if linear > 0 and self._obstacle():
                self._linear = 0.0
                linear = 0.0
                self._last_stop_reason = "obstacle"
                if self._mode == "plan":
                    self._cancel.set()
                elif self._mode == "drive":
                    self._angular, self._deadline, self._mode = 0.0, None, "idle"
                    angular = 0.0
            self._published = (linear, angular)
            return linear, angular

    def execute(self, steps: List[Step]) -> float:
        for step in steps:
            validate_step(step, self.cal)
        self.stop(reason=None)
        with self._lock:
            self._cancel = threading.Event()
            self._plan_id += 1
            plan_id = self._plan_id
            self._mode, self._index, self._total, self._current = "plan", 0, len(steps), None
            self._last_stop_reason = None
            self._thread = threading.Thread(target=self._run, args=(steps, self._cancel, plan_id),
                                            daemon=True)
            self._thread.start()
        return round(estimate_seconds(steps, self.cal), 2)

    def drive(self, linear: float, angular: float, ttl_s: float) -> dict:
        with self._lock:
            if self._mode == "plan":
                self._stop_plan_locked()
            limit = self.cal.max_drive
            self._linear, self._angular = _clamp(linear, limit), _clamp(angular, limit)
            self._deadline = self._clock() + max(0.05, ttl_s)
            self._mode = "drive" if (self._linear or self._angular) else "idle"
            blocked = self._linear > 0 and self._obstacle()
            if not blocked:
                self._last_stop_reason = None
            return {"accepted": True, "blocked_by_obstacle": blocked}

    def stop(self, reason: Optional[str] = "user") -> None:
        with self._lock:
            thread = self._stop_plan_locked()
            self._linear, self._angular, self._deadline = 0.0, 0.0, None
            self._mode, self._current = "idle", None
            if reason:
                self._last_stop_reason = reason
        if thread and thread.is_alive() and thread is not threading.current_thread():
            thread.join(timeout=2.0)

    def _stop_plan_locked(self) -> Optional[threading.Thread]:
        self._cancel.set()
        thread = self._thread
        self._thread = None
        if self._mode == "plan":
            self._mode = "idle"
        return thread

    def _set_velocity(self, plan_id: int, linear: float, angular: float) -> bool:
        with self._lock:
            if plan_id != self._plan_id or self._mode != "plan":
                return False
            self._linear, self._angular, self._deadline = linear, angular, None
            return True

    def _run(self, steps: List[Step], cancel: threading.Event, plan_id: int) -> None:
        try:
            for index, step in enumerate(steps, start=1):
                if cancel.is_set():
                    break
                linear, angular, duration = step_to_motion(step, self.cal)
                with self._lock:
                    if plan_id != self._plan_id:
                        return
                    self._index, self._current = index, f"{step.action} {step.value:g}"
                if not self._set_velocity(plan_id, linear, angular):
                    return
                cancelled = cancel.wait(duration)
                self._set_velocity(plan_id, 0.0, 0.0)
                if cancelled or cancel.wait(self.cal.pause_between_steps_s):
                    break
        finally:
            with self._lock:
                if plan_id == self._plan_id:
                    if self._mode == "plan":
                        self._linear, self._angular = 0.0, 0.0
                        self._mode = "idle"
                    self._current = None

    def wait_idle(self, timeout: float) -> bool:
        end = time.monotonic() + timeout
        while time.monotonic() < end:
            with self._lock:
                if self._mode != "plan":
                    return True
            time.sleep(0.01)
        return False

    def status(self) -> dict:
        with self._lock:
            distance = self._fresh_distance()
            age = None if self._distance_at is None else round(self._clock() - self._distance_at, 2)
            return {
                "running": self._mode == "plan",
                "mode": self._mode,
                "index": self._index,
                "total": self._total,
                "current": self._current,
                "linear": round(self._published[0], 3),
                "angular": round(self._published[1], 3),
                "last_stop_reason": self._last_stop_reason,
                "distance_cm": None if distance is None else round(distance, 1),
                "distance_age_s": age,
                "obstacle": self._obstacle(),
            }
