from __future__ import annotations

import argparse
import socket

from face_flag_tcp import recv_message, send_message


def main() -> int:
    parser = argparse.ArgumentParser(description="Check an EdgeAI YOLO TCP server.")
    parser.add_argument("host")
    parser.add_argument("--port", type=int, default=8900)
    args = parser.parse_args()

    with socket.create_connection((args.host, args.port), timeout=10) as sock:
        send_message(sock, {"type": "ping"})
        response, image = recv_message(sock)

    if image:
        raise RuntimeError("Ping response unexpectedly included an image")
    if not response.get("ok") or response.get("type") != "pong":
        raise RuntimeError(f"Server ping failed: {response}")

    print(
        "Server ready: "
        f"protocol={response.get('protocol_version')} "
        f"model={response.get('model')} "
        f"device={response.get('device')}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
