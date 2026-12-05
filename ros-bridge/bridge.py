from __future__ import annotations

import os
import threading
import time
from typing import List, Literal, Optional

import uvicorn
from fastapi import FastAPI, HTTPException
from pydantic import BaseModel, Field

from motion import Calibration, MotionController, Step

PUBLISH_HZ = 10
DISTANCE_TOPIC = os.getenv("DISTANCE_TOPIC", "/distance_cm")
ESP32_NODE = os.getenv("ESP32_NODE", "esp32_robot")
SIMULATION = os.getenv("SIMULATION", "0") == "1"
# La lectura de /distance_cm sirve de latido del ESP32
HEARTBEAT_MAX_AGE_S = float(os.getenv("HEARTBEAT_MAX_AGE_S", "2.0"))


def esp32_state(subscribers: int, nodes: list, heartbeat_age: Optional[float]) -> dict:
    # El agente micro-ROS mantiene registrado al ESP32 aunque se cuelgue: se exige latido reciente.
    registered = subscribers > 0 or ESP32_NODE in nodes
    stale = heartbeat_age is not None and heartbeat_age > HEARTBEAT_MAX_AGE_S
    return {
        "esp32_connected": registered and not stale,
        "esp32_registered": registered,
        "esp32_heartbeat_age_s": None if heartbeat_age is None else round(heartbeat_age, 1),
        "esp32_stale": registered and stale,
    }


class StepIn(BaseModel):
    action: Literal["forward", "backward", "left", "right", "stop"]
    value: float = Field(0.0, ge=0.0)


class PlanIn(BaseModel):
    steps: List[StepIn] = Field(min_length=1, max_length=20)


class DriveIn(BaseModel):
    linear: float = Field(0.0, ge=-1.0, le=1.0)
    angular: float = Field(0.0, ge=-1.0, le=1.0)
    ttl_ms: int = Field(500, ge=50, le=2000)


class SimLink:

    simulation = True

    def __init__(self, controller: MotionController) -> None:
        self.controller = controller
        self.last = (0.0, 0.0)
        self._stop = threading.Event()
        sim_distance = os.getenv("SIM_DISTANCE_CM", "")
        self._sim_distance = float(sim_distance) if sim_distance else None

    def start(self) -> None:
        threading.Thread(target=self._loop, daemon=True).start()

    def _loop(self) -> None:
        while not self._stop.wait(1.0 / PUBLISH_HZ):
            if self._sim_distance is not None:
                self.controller.update_distance(self._sim_distance)
            self.last = self.controller.output()

    def info(self) -> dict:
        return {"esp32_connected": None, "esp32_registered": None, "esp32_heartbeat_age_s": None,
                "esp32_stale": False, "cmd_vel_subscribers": None, "nodes": []}

    def shutdown(self) -> None:
        self._stop.set()


class RosLink:
    simulation = False

    def __init__(self, controller: MotionController) -> None:
        import rclpy
        from geometry_msgs.msg import Twist
        from rclpy.node import Node
        from rclpy.qos import QoSProfile, ReliabilityPolicy
        from std_msgs.msg import Float32

        self._rclpy = rclpy
        self._twist = Twist
        self.controller = controller
        rclpy.init()
        self.node = Node("carrito_bridge")
        self.pub = self.node.create_publisher(Twist, "/cmd_vel", 10)
        qos = QoSProfile(depth=5, reliability=ReliabilityPolicy.BEST_EFFORT)
        self.node.create_subscription(Float32, DISTANCE_TOPIC,
                                      lambda msg: controller.update_distance(msg.data), qos)
        self.node.create_timer(1.0 / PUBLISH_HZ, self._tick)

    def _tick(self) -> None:
        linear, angular = self.controller.output()
        msg = self._twist()
        msg.linear.x = float(linear)
        msg.angular.z = float(angular)
        self.pub.publish(msg)

    def start(self) -> None:
        threading.Thread(target=self._rclpy.spin, args=(self.node,), daemon=True).start()

    def info(self) -> dict:
        try:
            subscribers = self.node.count_subscribers("/cmd_vel")
            nodes = sorted(self.node.get_node_names())
        except Exception:   # el grafo de ROS aún no está listo
            subscribers, nodes = 0, []
        return {**esp32_state(subscribers, nodes, self.controller.distance_age()),
                "cmd_vel_subscribers": subscribers, "nodes": nodes}

    def shutdown(self) -> None:
        self.controller.stop()
        self.pub.publish(self._twist())
        time.sleep(0.2)
        self.node.destroy_node()
        self._rclpy.shutdown()


def create_app(controller: MotionController, link) -> FastAPI:
    app = FastAPI(title="Carrito ROS bridge")

    @app.get("/health")
    def health() -> dict:
        return {"ok": True, "simulation": link.simulation}

    @app.get("/status")
    def status() -> dict:
        return {**controller.status(), **link.info(), "simulation": link.simulation}

    @app.get("/config")
    def config() -> dict:
        return {**controller.cal.as_dict(), "publish_hz": PUBLISH_HZ,
                "distance_topic": DISTANCE_TOPIC, "simulation": link.simulation}

    @app.post("/execute")
    def execute(plan: PlanIn) -> dict:
        steps = [Step(s.action, s.value) for s in plan.steps]
        try:
            estimated = controller.execute(steps)
        except ValueError as error:
            raise HTTPException(status_code=422, detail=str(error))
        return {"accepted": True, "estimated_seconds": estimated}

    @app.post("/drive")
    def drive(command: DriveIn) -> dict:
        return controller.drive(command.linear, command.angular, command.ttl_ms / 1000.0)

    @app.post("/stop")
    def stop() -> dict:
        controller.stop()
        return {"stopped": True}

    return app


def build_link(controller: MotionController):
    if SIMULATION:
        return SimLink(controller)
    try:
        return RosLink(controller)
    except ImportError:
        print("rclpy no disponible: arrancando en modo simulación", flush=True)
        return SimLink(controller)


def main() -> None:
    controller = MotionController(Calibration.from_env())
    link = build_link(controller)
    link.start()
    mode = "SIMULACIÓN (sin ROS)" if link.simulation else "ROS 2"
    print(f"Puente del carrito en modo {mode}; /cmd_vel a {PUBLISH_HZ} Hz", flush=True)
    try:
        uvicorn.run(create_app(controller, link), host="0.0.0.0", port=8000, log_level="info")
    finally:
        link.shutdown()


if __name__ == "__main__":
    main()
