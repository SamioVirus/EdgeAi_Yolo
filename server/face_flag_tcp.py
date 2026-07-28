from __future__ import annotations

import json
import socket
import struct
import time
from typing import Any, NamedTuple


MAX_PAYLOAD_BYTES = 64 * 1024 * 1024


class RecvTiming(NamedTuple):
    """Server-side receive timings for one request, in milliseconds.

    These are measured entirely on the server clock, so they can be compared
    against client numbers without synchronising the two clocks.
    """

    # Span from the first byte of the length prefix to the final payload byte,
    # as seen by the server.
    #
    # This is NOT the uplink duration. It starts when the first recv() returns,
    # so it excludes radio scheduling and propagation before the first byte, and
    # if the kernel already buffered the whole payload it can collapse to little
    # more than a memory copy. Use it to see whether a payload arrived in one
    # burst or was spread out; use uplink_one_way_ms to estimate transit time.
    payload_recv_ms: float
    # Time spent blocked waiting for the first byte to show up at all. This is
    # idle time between requests, not transport time.
    idle_wait_ms: float
    total_bytes: int
    # Server clock stamp of completion of the userspace read of the final
    # payload byte, on the same perf_counter_ns timeline as the clocksync
    # exchange. Paired with the client's send stamp and the measured offset it
    # yields an application-level one-way estimate -- not radio latency, and
    # carrying scheduling noise on both ends.
    last_byte_ns: int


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


def _recv_exact_first_byte(sock: socket.socket, size: int) -> tuple[bytes, float]:
    """recv_exact, but also returns the perf_counter stamp of the first byte."""
    chunks: list[bytes] = []
    remaining = size
    first_byte_at = 0.0
    while remaining > 0:
        chunk = sock.recv(remaining)
        if not chunk:
            raise ConnectionError("Socket closed while receiving data")
        if not chunks:
            first_byte_at = time.perf_counter()
        chunks.append(chunk)
        remaining -= len(chunk)
    return b"".join(chunks), first_byte_at


def send_message(sock: socket.socket, payload: dict[str, Any], image_bytes: bytes = b"") -> None:
    header = json.dumps(payload, separators=(",", ":")).encode("utf-8")
    if len(header) > MAX_PAYLOAD_BYTES or len(image_bytes) > MAX_PAYLOAD_BYTES:
        raise ValueError("Payload is too large")
    sock.sendall(struct.pack("!II", len(header), len(image_bytes)))
    sock.sendall(header)
    if image_bytes:
        sock.sendall(image_bytes)


def recv_message(sock: socket.socket) -> tuple[dict[str, Any], bytes]:
    header, image_bytes, _ = recv_message_timed(sock)
    return header, image_bytes


def recv_message_timed(
    sock: socket.socket,
) -> tuple[dict[str, Any], bytes, RecvTiming]:
    """Receive one message and report how long its bytes took to arrive.

    ``payload_recv_ms`` is the key number for transport analysis: it starts at
    the first byte of the length prefix (the moment this request began landing)
    and ends at the last payload byte. Time spent idle waiting for a client that
    has not sent anything yet is reported separately as ``idle_wait_ms`` so it
    never contaminates the transport figure.
    """
    blocked_at = time.perf_counter()
    prefix, first_byte_at = _recv_exact_first_byte(sock, 8)
    header_len, image_len = struct.unpack("!II", prefix)
    if header_len > MAX_PAYLOAD_BYTES or image_len > MAX_PAYLOAD_BYTES:
        raise ValueError("Payload is too large")
    header = json.loads(recv_exact(sock, header_len).decode("utf-8"))
    if not isinstance(header, dict):
        raise ValueError("JSON header must be an object")
    image_bytes = recv_exact(sock, image_len) if image_len else b""
    last_byte_at = time.perf_counter()
    timing = RecvTiming(
        payload_recv_ms=(last_byte_at - first_byte_at) * 1000.0,
        idle_wait_ms=(first_byte_at - blocked_at) * 1000.0,
        total_bytes=8 + header_len + image_len,
        last_byte_ns=time.perf_counter_ns(),
    )
    return header, image_bytes, timing
