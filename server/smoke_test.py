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

        # Exercise the probe path rather than trusting the advertisement. A
        # relay can forward a ping and still mishandle a real echo.
        echo_ok = False
        echo_detail = ""
        try:
            send_message(sock, {"type": "echo", "seq": 0, "response_bytes": 0})
            echo, _ = recv_message(sock)
            echo_ok = bool(echo.get("ok")) and echo.get("type") == "echo_reply"
            if not echo_ok:
                echo_detail = str(echo)
        except Exception as exc:  # noqa: BLE001 - reported, not swallowed
            echo_detail = f"{type(exc).__name__}: {exc}"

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
    #
    # echo is required too: the transport probe is a mandatory step of the test
    # plan, and it is the only same-socket baseline available.
    required = {"upload_ack", "clocksync", "echo"}
    missing = sorted(required - set(capabilities))
    problems = []
    if missing:
        problems.append(f"missing capabilities: {', '.join(missing)}")
    if not echo_ok:
        problems.append(f"echo request did not work ({echo_detail or 'no reply'})")

    if problems:
        print(f"\nWARNING: {args.host}:{args.port} is not ready:")
        for problem in problems:
            print(f"  - {problem}")
        print(
            "\nThis endpoint cannot support the full test plan. The app will\n"
            "still run and still detect faces, but the one-way phone-to-DGX\n"
            "measurement and/or the transport probe will not work.\n"
            "Update the server files for THIS endpoint, then re-run."
        )
        return 1

    print(f"{args.host}:{args.port} is ready: one-way measurement and probe both work.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
