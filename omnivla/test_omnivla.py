import io
import os

os.environ["OMNIVLA_SKIP_LOAD"] = "1"

import clip
import pytest
import torch
from clip.model import CLIP
from fastapi.testclient import TestClient
from PIL import Image

import main
from model_omnivla_edge import OmniVLA_edge
from policy import CONTEXT_SIZE, MODEL_PARAMS, OmniVlaEdgePolicy


@pytest.fixture(scope="module")
def policy():
    torch.manual_seed(0)
    model = OmniVLA_edge(**MODEL_PARAMS)
    text_encoder = CLIP(512, 224, 12, 768, 32, 77, 49408, 512, 8, 12)
    return OmniVlaEdgePolicy(model, text_encoder, clip.tokenize, torch.device("cpu"))


def frame(color=(120, 80, 60)):
    return Image.new("RGB", (640, 480), color)


def jpeg(color=(120, 80, 60)) -> bytes:
    buf = io.BytesIO()
    frame(color).save(buf, format="JPEG")
    return buf.getvalue()


def test_predict_shapes_and_units(policy):
    policy.reset()
    out = policy.predict(frame(), "blue trash bin")
    assert len(out["waypoints"]) == 8
    assert set(out["waypoints"][0]) == {"x_m", "y_m", "heading_deg"}
    assert isinstance(out["distance"], float)


def test_history_fills_and_resets(policy):
    policy.reset()
    policy.predict(frame(), "chair")
    assert len(policy.history) == CONTEXT_SIZE + 1
    policy.predict(frame((10, 200, 10)), "chair")
    assert len(policy.history) == CONTEXT_SIZE + 1
    policy.reset()
    assert len(policy.history) == 0


def test_warmup_leaves_clean_state(policy):
    policy.warmup()
    assert len(policy.history) == 0 and not policy._text_cache


def test_prompt_reaches_language_branch(policy):
    # Con pesos aleatorios la salida colapsa: se comprueba la rama de lenguaje.
    seen = []
    hook = policy.model.compress_goal_enc_lan.register_forward_hook(
        lambda module, inputs, output: seen.append(output.detach().clone()))
    try:
        policy.reset()
        policy.predict(frame(), "red chair")
        policy.reset()
        policy.predict(frame(), "green door")
    finally:
        hook.remove()
    assert (seen[0] - seen[1]).abs().sum() > 0


def test_http_api(policy, monkeypatch):
    client = TestClient(main.app)

    monkeypatch.setattr(main, "policy", None)
    main.state.update(status="loading")
    not_ready = client.post("/act", params={"prompt": "chair"}, content=jpeg(),
                            headers={"Content-Type": "image/jpeg"})
    assert not_ready.status_code == 503

    monkeypatch.setattr(main, "policy", policy)
    main.state.update(status="ready", device="cpu")
    assert client.get("/health").json()["ok"] is True

    ok = client.post("/act", params={"prompt": "chair", "reset": "true"}, content=jpeg(),
                     headers={"Content-Type": "image/jpeg"})
    assert ok.status_code == 200, ok.text
    body = ok.json()
    assert len(body["waypoints"]) == 8
    assert body["inference_ms"] >= 0 and body["device"] == "cpu"
    assert body["context_frames"] == CONTEXT_SIZE + 1

    assert client.post("/reset").json() == {"reset": True}
    assert client.get("/health").json()["context_frames"] == 0

    empty = client.post("/act", params={"prompt": "chair"}, content=b"")
    assert empty.status_code == 400
    garbage = client.post("/act", params={"prompt": "chair"}, content=b"not an image")
    assert garbage.status_code == 400
