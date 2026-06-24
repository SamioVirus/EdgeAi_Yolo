from __future__ import annotations

import argparse
from pathlib import Path
import socket
import threading
import time
import urllib.request

import cv2
import numpy as np
import torch
from ultralytics import YOLO

from face_flag_tcp import recv_message, send_message


MODEL_URL = "https://github.com/akanametov/yolo-face/releases/download/1.0.0/yolov10n-face.pt"
PROTOCOL_VERSION = 1


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="TCP YOLO face inference server.")
    parser.add_argument("--host", default="0.0.0.0", help="Listen address. Default: 0.0.0.0")
    parser.add_argument("--port", type=int, default=8900, help="TCP port. Use 8900 local, 9000 cloud.")
    parser.add_argument("--model", default="yolov10n-face.pt", help="YOLO model path.")
    parser.add_argument("--device", default="auto", choices=("auto", "gpu", "cpu"))
    parser.add_argument("--max-det", type=int, default=10)
    return parser.parse_args()


def ensure_model(path: Path) -> None:
    if path.exists():
        return
    print(f"Downloading face model to {path} ...", flush=True)
    urllib.request.urlretrieve(MODEL_URL, path)


def resolve_device(preference: str) -> tuple[str, bool]:
    cuda_available = torch.cuda.is_available()
    if preference == "cpu":
        return "cpu", False
    if preference == "gpu":
        if not cuda_available:
            raise RuntimeError("GPU requested but CUDA is not available")
        return "cuda:0", True
    if cuda_available:
        return "cuda:0", True
    return "cpu", False


class InferenceServer:
    def __init__(self, args: argparse.Namespace):
        base_dir = Path(__file__).resolve().parent
        self.model_path = (base_dir / args.model).resolve()
        ensure_model(self.model_path)
        self.device, self.use_half = resolve_device(args.device)
        self.model = YOLO(str(self.model_path))
        self.model.to(self.device)
        self.max_det = args.max_det
        self.model_lock = threading.Lock()
        print(
            f"Loaded {self.model_path.name} on {self.device}; listening on {args.host}:{args.port}",
            flush=True,
        )

    def handle_client(self, conn: socket.socket, addr: tuple[str, int]) -> None:
        with conn:
            print(f"Client connected: {addr[0]}:{addr[1]}", flush=True)
            while True:
                try:
                    request, image_bytes = recv_message(conn)
                    request_type = request.get("type")
                    if request_type == "ping":
                        send_message(
                            conn,
                            {
                                "ok": True,
                                "type": "pong",
                                "protocol_version": PROTOCOL_VERSION,
                                "device": self.device,
                                "model": self.model_path.name,
                            },
                        )
                        continue
                    if request_type != "infer":
                        send_message(conn, {"ok": False, "error": "Unsupported request type"})
                        continue
                    if not image_bytes:
                        send_message(conn, {"ok": False, "error": "Inference request has no JPEG image"})
                        continue

                    frame_array = np.frombuffer(image_bytes, dtype=np.uint8)
                    frame = cv2.imdecode(frame_array, cv2.IMREAD_COLOR)
                    if frame is None:
                        send_message(conn, {"ok": False, "error": "Could not decode JPEG frame"})
                        continue

                    conf = float(request.get("conf", 0.35))
                    imgsz = int(request.get("imgsz", 320))
                    if not 0.01 <= conf <= 0.99:
                        send_message(conn, {"ok": False, "error": "conf must be between 0.01 and 0.99"})
                        continue
                    if not 160 <= imgsz <= 1280:
                        send_message(conn, {"ok": False, "error": "imgsz must be between 160 and 1280"})
                        continue
                    started = time.perf_counter()
                    with self.model_lock:
                        result = self.model.predict(
                            frame,
                            conf=conf,
                            imgsz=imgsz,
                            verbose=False,
                            device=self.device,
                            half=self.use_half,
                            max_det=self.max_det,
                        )[0]
                    finished = time.perf_counter()

                    boxes = result.boxes
                    face_count = 0 if boxes is None or boxes.cls is None else len(boxes.cls)
                    xyxy = []
                    if boxes is not None and boxes.xyxy is not None and len(boxes.xyxy) > 0:
                        xyxy = boxes.xyxy.cpu().tolist()
                    speed = result.speed or {}

                    send_message(
                        conn,
                        {
                            "ok": True,
                            "face_count": face_count,
                            "boxes_xyxy": xyxy,
                            "preprocess_ms": float(speed.get("preprocess", 0.0)),
                            "inference_ms": float(speed.get("inference", 0.0)),
                            "postprocess_ms": float(speed.get("postprocess", 0.0)),
                            "server_wall_ms": (finished - started) * 1000.0,
                            "device": self.device,
                            "model": self.model_path.name,
                        },
                    )
                except ConnectionError:
                    break
                except Exception as exc:
                    try:
                        send_message(conn, {"ok": False, "error": str(exc)})
                    except Exception:
                        break
            print(f"Client disconnected: {addr[0]}:{addr[1]}", flush=True)


def main() -> int:
    args = parse_args()
    server = InferenceServer(args)
    with socket.create_server((args.host, args.port), reuse_port=False) as sock:
        sock.listen()
        while True:
            conn, addr = sock.accept()
            thread = threading.Thread(target=server.handle_client, args=(conn, addr), daemon=True)
            thread.start()


if __name__ == "__main__":
    raise SystemExit(main())
