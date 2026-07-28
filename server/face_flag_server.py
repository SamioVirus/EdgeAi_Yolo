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

from face_flag_tcp import recv_message_timed, send_message


MODEL_URL = "https://github.com/akanametov/yolo-face/releases/download/1.0.0/yolov10n-face.pt"
# v2 adds the optional upload_ack phase and the echo request type. v1 clients
# that never set "want_ack" keep working unchanged.
PROTOCOL_VERSION = 2
SERVER_CAPABILITIES = ["upload_ack", "clocksync", "echo"]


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
        conn.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        # Per-connection, not on self: handle_client runs on one thread per client.
        prev_response_write_ms = 0.0
        with conn:
            print(f"Client connected: {addr[0]}:{addr[1]}", flush=True)
            while True:
                try:
                    request, image_bytes, recv_timing = recv_message_timed(conn)
                    request_type = request.get("type")

                    if request_type == "ping":
                        send_message(
                            conn,
                            {
                                "ok": True,
                                "type": "pong",
                                "protocol_version": PROTOCOL_VERSION,
                                # Explicit capability list. A version number only
                                # says what the build claims; this says what this
                                # endpoint will actually answer, which is what
                                # matters when a relay or proxy sits in front.
                                "capabilities": SERVER_CAPABILITIES,
                                "device": self.device,
                                "model": self.model_path.name,
                            },
                        )
                        continue

                    if request_type == "clocksync":
                        # NTP-style four-stamp exchange. t2 is when the request
                        # fully landed, t3 when the reply leaves. The client
                        # pairs these with its own t1/t4 to estimate the offset
                        # between the two clocks, which is what makes a true
                        # one-way uplink measurement possible.
                        send_message(
                            conn,
                            {
                                "ok": True,
                                "type": "clocksync_reply",
                                "t1": request.get("t1", 0),
                                "t2": recv_timing.last_byte_ns,
                                "t3": time.perf_counter_ns(),
                            },
                        )
                        continue

                    if request_type == "echo":
                        # Transport probe. Reply as soon as the payload has fully
                        # landed, with zero processing in between, so the client
                        # measures pure path behaviour for a payload of this size.
                        response_bytes = int(request.get("response_bytes", 0))
                        if not 0 <= response_bytes <= 8 * 1024 * 1024:
                            send_message(conn, {"ok": False, "error": "response_bytes out of range"})
                            continue
                        send_message(
                            conn,
                            {
                                "ok": True,
                                "type": "echo_reply",
                                "seq": request.get("seq", 0),
                                "request_bytes": recv_timing.total_bytes,
                                "payload_recv_ms": recv_timing.payload_recv_ms,
                                "idle_wait_ms": recv_timing.idle_wait_ms,
                            },
                            b"\0" * response_bytes,
                        )
                        continue

                    if request_type != "infer":
                        send_message(conn, {"ok": False, "error": "Unsupported request type"})
                        continue
                    if not image_bytes:
                        send_message(conn, {"ok": False, "error": "Inference request has no JPEG image"})
                        continue

                    conf = float(request.get("conf", 0.35))
                    imgsz = int(request.get("imgsz", 320))
                    if not 0.01 <= conf <= 0.99:
                        send_message(conn, {"ok": False, "error": "conf must be between 0.01 and 0.99"})
                        continue
                    if not 160 <= imgsz <= 1280:
                        send_message(conn, {"ok": False, "error": "imgsz must be between 160 and 1280"})
                        continue

                    # Phase 1: tell the client the upload is complete, before any
                    # decoding or inference. This splits "time to get the bytes
                    # there" from "time to process them" without needing the phone
                    # and the server to share a clock.
                    if request.get("want_ack"):
                        send_message(
                            conn,
                            {
                                "ok": True,
                                "type": "upload_ack",
                                "client_frame": request.get("client_frame", 0),
                                "request_bytes": recv_timing.total_bytes,
                                "payload_recv_ms": recv_timing.payload_recv_ms,
                                "idle_wait_ms": recv_timing.idle_wait_ms,
                                # Server-clock stamp of completion of the read of
                                # the last payload byte. The client converts this
                                # to its own clock for a one-way estimate.
                                "recv_last_byte_ns": recv_timing.last_byte_ns,
                            },
                        )

                    decode_started = time.perf_counter()
                    frame_array = np.frombuffer(image_bytes, dtype=np.uint8)
                    frame = cv2.imdecode(frame_array, cv2.IMREAD_COLOR)
                    decode_finished = time.perf_counter()
                    if frame is None:
                        send_message(conn, {"ok": False, "error": "Could not decode JPEG frame"})
                        continue

                    lock_started = time.perf_counter()
                    with self.model_lock:
                        predict_started = time.perf_counter()
                        result = self.model.predict(
                            frame,
                            conf=conf,
                            imgsz=imgsz,
                            verbose=False,
                            device=self.device,
                            half=self.use_half,
                            max_det=self.max_det,
                        )[0]
                        predict_finished = time.perf_counter()

                    build_started = predict_finished
                    boxes = result.boxes
                    face_count = 0 if boxes is None or boxes.cls is None else len(boxes.cls)
                    xyxy = []
                    if boxes is not None and boxes.xyxy is not None and len(boxes.xyxy) > 0:
                        xyxy = boxes.xyxy.cpu().tolist()
                    speed = result.speed or {}
                    frame_h, frame_w = frame.shape[:2]
                    payload = {
                        "ok": True,
                        "type": "result",
                        "client_frame": request.get("client_frame", 0),
                        "face_count": face_count,
                        "boxes_xyxy": xyxy,
                        "preprocess_ms": float(speed.get("preprocess", 0.0)),
                        "inference_ms": float(speed.get("inference", 0.0)),
                        "postprocess_ms": float(speed.get("postprocess", 0.0)),
                        # Kept for continuity with v1 logs: model predict only.
                        "server_wall_ms": (predict_finished - predict_started) * 1000.0,
                        # v2 decomposition. Note server_process_ms starts at
                        # decode (so it excludes the ack write that precedes it)
                        # and ends when this dict is built (so it excludes
                        # json.dumps and the socket write, which are reported on
                        # the next response as prev_response_write_ms).
                        "jpeg_receive_span_ms": recv_timing.payload_recv_ms,
                        "jpeg_decode_ms": (decode_finished - decode_started) * 1000.0,
                        "model_queue_ms": (predict_started - lock_started) * 1000.0,
                        "predict_ms": (predict_finished - predict_started) * 1000.0,
                        "decoded_width": int(frame_w),
                        "decoded_height": int(frame_h),
                        "jpeg_bytes_received": len(image_bytes),
                        # How long the *previous* response took to hand to the
                        # kernel. Non-zero here means the downlink is backing up.
                        "prev_response_write_ms": prev_response_write_ms,
                        "device": self.device,
                        "model": self.model_path.name,
                    }
                    build_finished = time.perf_counter()
                    # Building the result dict, not JSON serialisation -- the
                    # json.dumps happens inside send_message below.
                    payload["response_build_ms"] = (build_finished - build_started) * 1000.0
                    payload["server_process_ms"] = (build_finished - decode_started) * 1000.0

                    write_started = time.perf_counter()
                    send_message(conn, payload)
                    prev_response_write_ms = (time.perf_counter() - write_started) * 1000.0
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
