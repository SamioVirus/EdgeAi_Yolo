#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"
source .venv/bin/activate

HOST="${YOLO_HOST:-0.0.0.0}"
PORT="${YOLO_PORT:-8900}"
MODEL="${YOLO_MODEL:-yolov10n-face.pt}"
DEVICE="${YOLO_DEVICE:-gpu}"

exec python face_flag_server.py \
  --host "$HOST" \
  --port "$PORT" \
  --model "$MODEL" \
  --device "$DEVICE"
