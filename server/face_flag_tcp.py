from __future__ import annotations

import json
import socket
import struct
from typing import Any


MAX_PAYLOAD_BYTES = 64 * 1024 * 1024


def recv_exact(sock: socket.socket, size: int) -> bytes:
    chunks: list[bytes] = []
    remaining = size
    while remaining > 0:
        chunk = sock.recv(remaining)
        if not chunk:
            raise ConnectionError("Socket closed while receiving data")
        chunks.append(chunk)
        remaining -= len(chunk)
    return b"".join(chunks)


def send_message(sock: socket.socket, payload: dict[str, Any], image_bytes: bytes = b"") -> None:
    header = json.dumps(payload, separators=(",", ":")).encode("utf-8")
    if len(header) > MAX_PAYLOAD_BYTES or len(image_bytes) > MAX_PAYLOAD_BYTES:
        raise ValueError("Payload is too large")
    sock.sendall(struct.pack("!II", len(header), len(image_bytes)))
    sock.sendall(header)
    if image_bytes:
        sock.sendall(image_bytes)


def recv_message(sock: socket.socket) -> tuple[dict[str, Any], bytes]:
    header_len, image_len = struct.unpack("!II", recv_exact(sock, 8))
    if header_len > MAX_PAYLOAD_BYTES or image_len > MAX_PAYLOAD_BYTES:
        raise ValueError("Payload is too large")
    header = json.loads(recv_exact(sock, header_len).decode("utf-8"))
    if not isinstance(header, dict):
        raise ValueError("JSON header must be an object")
    image_bytes = recv_exact(sock, image_len) if image_len else b""
    return header, image_bytes
