#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"

python3 -m venv --system-site-packages .venv
source .venv/bin/activate
python -m pip install --upgrade pip
python -m pip install -r requirements.txt

python - <<'PY'
import torch
from ultralytics import YOLO

print(f"PyTorch: {torch.__version__}")
print(f"CUDA available: {torch.cuda.is_available()}")
print("Ultralytics import: OK")
PY

echo "DGX environment is ready."
