import math
from collections import deque
from typing import Dict, List, Optional

import numpy as np
import torch
import torchvision.transforms.functional as TF
from PIL import Image
from torchvision import transforms

from model_omnivla_edge import OmniVLA_edge

IMG_SIZE = (96, 96)
IMG_SIZE_CLIP = (224, 224)
CONTEXT_SIZE = 5   # imágenes anteriores; total = CONTEXT_SIZE + 1
METRIC_WAYPOINT_SPACING = 0.1   # metros por unidad de la salida del modelo
LANGUAGE_ONLY = 7   # modality_id del repositorio original

MODEL_PARAMS = dict(
    context_size=CONTEXT_SIZE,
    len_traj_pred=8,
    learn_angle=True,
    obs_encoder="efficientnet-b0",
    obs_encoding_size=1024,
    late_fusion=False,
    mha_num_attention_heads=4,
    mha_num_attention_layers=4,
    mha_ff_dim_factor=4,
)

_normalize = transforms.Normalize(mean=[0.485, 0.456, 0.406], std=[0.229, 0.224, 0.225])


def _to_tensor(images: List[Image.Image]) -> torch.Tensor:
    tensors = []
    for img in images:
        array = np.asarray(img, dtype=np.float32)
        tensor = _normalize(TF.to_tensor(array) / 255.0)
        tensors.append(tensor.unsqueeze(0))
    return torch.cat(tensors, dim=1)


def _map_tensor(img: Image.Image) -> torch.Tensor:
    tensor = _normalize(TF.to_tensor(img.resize(IMG_SIZE)))
    return tensor.unsqueeze(0)


class OmniVlaEdgePolicy:
    def __init__(self, model: torch.nn.Module, text_encoder: torch.nn.Module,
                 tokenize, device: torch.device) -> None:
        self.model = model.to(device).eval()
        self.text_encoder = text_encoder.to(device).float().eval()
        self.tokenize = tokenize
        self.device = device
        self.history: deque = deque(maxlen=CONTEXT_SIZE + 1)
        black = Image.new("RGB", (352, 352))
        self._dummy_map = _map_tensor(black).to(device)
        self._dummy_goal_img = _to_tensor([Image.new("RGB", IMG_SIZE)]).to(device)
        self._dummy_pose = torch.tensor([[0.0, 0.0, 1.0, 0.0]], device=device)
        self._modality = torch.tensor([LANGUAGE_ONLY], device=device)
        self._text_cache: Dict[str, torch.Tensor] = {}

    def reset(self) -> None:
        self.history.clear()

    def _encode_text(self, prompt: str) -> torch.Tensor:
        if prompt not in self._text_cache:
            if len(self._text_cache) > 64:
                self._text_cache.clear()
            tokens = self.tokenize(prompt, truncate=True).to(self.device)
            with torch.inference_mode():
                self._text_cache[prompt] = self.text_encoder.encode_text(tokens).float()
        return self._text_cache[prompt]

    @torch.inference_mode()
    def predict(self, frame: Image.Image, prompt: str) -> dict:
        frame = frame.convert("RGB")
        small = frame.resize(IMG_SIZE)
        if not self.history:
            self.history.extend([small] * CONTEXT_SIZE)
        self.history.append(small)
        context = list(self.history)

        dev = self.device
        obs_images = _to_tensor(context).to(dev)
        obs_current = obs_images[:, -3:]
        cur_large = _to_tensor([frame.resize(IMG_SIZE_CLIP)]).to(dev)
        map_images = torch.cat((self._dummy_map, self._dummy_map, obs_current), dim=1)
        feat_text = self._encode_text(prompt)

        actions, distance, _ = self.model(
            obs_images, self._dummy_pose, map_images, self._dummy_goal_img,
            self._modality, feat_text, cur_large,
        )

        waypoints = []
        for x, y, cos_h, sin_h in actions[0].float().cpu().numpy():
            waypoints.append({
                "x_m": round(float(x) * METRIC_WAYPOINT_SPACING, 4),
                "y_m": round(float(y) * METRIC_WAYPOINT_SPACING, 4),
                "heading_deg": round(math.degrees(math.atan2(float(sin_h), float(cos_h))), 1),
            })
        return {"waypoints": waypoints, "distance": round(float(distance[0, 0]), 3)}

    def warmup(self) -> None:
        self.predict(Image.new("RGB", (640, 480), (90, 90, 90)), "warmup")
        self.reset()
        self._text_cache.clear()


def load_policy(weights_path: str, clip_root: str, device: Optional[str] = None) -> OmniVlaEdgePolicy:
    import clip

    dev = torch.device(device or ("cuda" if torch.cuda.is_available() else "cpu"))
    if dev.type == "cuda":
        torch.backends.cudnn.benchmark = True
    model = OmniVLA_edge(**MODEL_PARAMS)
    state = torch.load(weights_path, map_location="cpu")
    model.load_state_dict(state, strict=True)
    text_encoder, _ = clip.load("ViT-B/32", device=dev, jit=False, download_root=clip_root)
    policy = OmniVlaEdgePolicy(model, text_encoder, clip.tokenize, dev)
    policy.warmup()
    return policy
