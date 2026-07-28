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

    capabilities = response.get("capabilities") or []
    print(
        "Server ready: "
        f"protocol={response.get('protocol_version')} "
        f"model={response.get('model')} "
        f"device={response.get('device')} "
        f"capabilities={','.join(capabilities) if capabilities else 'none'}"
    )

    # Check the endpoint that was actually dialled, not the build we think is
    # deployed. Behind a relay or a second port, those can differ.
    required = {"upload_ack", "clocksync"}
    missing = sorted(required - set(capabilities))
    if missing:
        print(
            f"\nWARNING: {args.host}:{args.port} is missing {', '.join(missing)}.\n"
            "This endpoint cannot support the one-way phone-to-DGX measurement.\n"
            "The app will still run and still detect faces, but it will log -1\n"
            "for uplink_one_way_ms. Update the server files for THIS endpoint."
        )
        return 1

    print(f"{args.host}:{args.port} supports the one-way uplink measurement.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
