import asyncio
import io
import os
import threading
import time

from fastapi import FastAPI, HTTPException, Query, Request
from PIL import Image, UnidentifiedImageError

MODELS_DIR = os.getenv("MODELS_DIR", "/models")
WEIGHTS_PATH = os.getenv("OMNIVLA_WEIGHTS", os.path.join(MODELS_DIR, "omnivla-edge", "omnivla-edge.pth"))
HF_REPO = os.getenv("OMNIVLA_HF_REPO", "NHirose/omnivla-edge")
DEVICE = os.getenv("DEVICE", "") or None
MAX_IMAGE_BYTES = 8_000_000

app = FastAPI(title="Carrito OmniVLA-edge")

state = {"status": "loading", "error": None, "device": None, "load_seconds": None}
policy = None
predict_lock = threading.Lock()   # una inferencia a la vez


def _ensure_weights() -> None:
    if os.path.exists(WEIGHTS_PATH):
        return
    from huggingface_hub import hf_hub_download

    print(f"Descargando pesos de {HF_REPO}...", flush=True)
    hf_hub_download(repo_id=HF_REPO, filename=os.path.basename(WEIGHTS_PATH),
                    local_dir=os.path.dirname(WEIGHTS_PATH))


def _load() -> None:
    global policy
    started = time.perf_counter()
    try:
        _ensure_weights()
        from policy import load_policy

        loaded = load_policy(WEIGHTS_PATH, os.path.join(MODELS_DIR, "clip"), DEVICE)
        policy = loaded
        state.update(status="ready", device=str(loaded.device),
                     load_seconds=round(time.perf_counter() - started, 1))
        print(f"OmniVLA-edge listo en {loaded.device} ({state['load_seconds']} s)", flush=True)
    except Exception as error:
        state.update(status="error", error=f"{type(error).__name__}: {error}")
        print(f"Error cargando OmniVLA-edge: {state['error']}", flush=True)


@app.on_event("startup")
def startup() -> None:
    if os.getenv("OMNIVLA_SKIP_LOAD") != "1":
        threading.Thread(target=_load, daemon=True).start()


def _gpu_info() -> dict:
    try:
        import torch

        if not torch.cuda.is_available():
            return {"available": False}
        props = torch.cuda.get_device_properties(0)
        return {
            "available": True,
            "name": props.name,
            "memory_total_mb": round(props.total_memory / 2**20),
            "memory_allocated_mb": round(torch.cuda.memory_allocated(0) / 2**20),
        }
    except Exception as error:
        return {"available": False, "error": str(error)}


@app.get("/health")
def health() -> dict:
    return {"ok": state["status"] == "ready", **state, "gpu": _gpu_info(),
            "context_frames": len(policy.history) if policy is not None else 0}


@app.post("/reset")
def reset() -> dict:
    if policy is not None:
        with predict_lock:
            policy.reset()
    return {"reset": True}


@app.post("/act")
async def act(request: Request,
              prompt: str = Query(..., min_length=1, max_length=200),
              reset: bool = Query(False)) -> dict:
    if policy is None:
        detail = ("El modelo OmniVLA-edge aún se está cargando." if state["status"] == "loading"
                  else f"El modelo OmniVLA-edge no se pudo cargar: {state['error']}")
        raise HTTPException(status_code=503, detail=detail)

    raw = await request.body()
    if not raw:
        raise HTTPException(status_code=400, detail="Falta la imagen (cuerpo JPEG).")
    if len(raw) > MAX_IMAGE_BYTES:
        raise HTTPException(status_code=413, detail="La imagen es demasiado grande.")
    try:
        frame = Image.open(io.BytesIO(raw)).convert("RGB")
    except (UnidentifiedImageError, OSError):
        raise HTTPException(status_code=400, detail="El cuerpo no es una imagen válida.")

    text = prompt.strip()

    def run() -> dict:
        with predict_lock:
            if reset:
                policy.reset()
            started = time.perf_counter()
            result = policy.predict(frame, text)
            result["inference_ms"] = round((time.perf_counter() - started) * 1000, 1)
            result["context_frames"] = len(policy.history)
            return result

    result = await asyncio.to_thread(run)
    result.update(device=state["device"], prompt=text)
    return result
