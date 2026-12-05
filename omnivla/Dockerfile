# PyTorch 2.2 + CUDA 12.1 (versión del repositorio de OmniVLA).
FROM pytorch/pytorch:2.2.0-cuda12.1-cudnn8-runtime

WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY model_omnivla_edge.py policy.py main.py LICENSE-OmniVLA ./

ENV MODELS_DIR=/models
VOLUME ["/models"]

EXPOSE 8003
CMD ["uvicorn", "main:app", "--host", "0.0.0.0", "--port", "8003"]
