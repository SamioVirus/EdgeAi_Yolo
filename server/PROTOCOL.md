# Face Flag TCP Protocol

The Android client and Python server use the same protocol as the PC remote-inference app.

## Framing

Each message is:

```text
uint32_be json_header_length
uint32_be image_payload_length
json_header_bytes
optional_image_bytes
```

The JSON header is UTF-8. The image payload is a JPEG frame for inference requests.

## Ping

Request:

```json
{"type":"ping"}
```

Response:

```json
{
  "ok": true,
  "type": "pong",
  "protocol_version": 2,
  "capabilities": ["upload_ack", "clocksync", "echo"],
  "device": "cuda:0",
  "model": "yolov10n-face.pt"
}
```

Check `capabilities`, not just `protocol_version`. The version says what a build
claims; the capability list says what the endpoint you actually dialled will
answer. Those differ when a relay, proxy or a second port sits in front, which
is exactly the case for the cloud path.

## Clock sync

An NTP-style four-stamp exchange on the already-open socket. Without it there is
no way to say when a frame *arrived* at the server, only how long a round trip
took.

Request:

```json
{"type":"clocksync","t1":123456789}
```

Response, where `t2` is when the request fully landed and `t3` when the reply
leaves, both on the server's `perf_counter_ns` timeline:

```json
{"ok":true,"type":"clocksync_reply","t1":123456789,"t2":987650000,"t3":987660000}
```

The client stamps `t4` on receipt and computes:

```
offset = ((t2 - t1) + (t3 - t4)) / 2      # server clock - client clock
rtt    = (t4 - t1) - (t3 - t2)
```

It takes nine samples and keeps the lowest-RTT one, since the least-queued
sample is the least distorted by asymmetry. Residual error is bounded by roughly
`rtt / 2`.

## Inference

Request header:

```json
{"type":"infer","client_frame":42,"imgsz":320,"conf":0.35,"want_ack":true}
```

The request includes a JPEG payload.

### Two-phase response

When `want_ack` is true the server replies **twice**. The first reply is sent the
instant the final payload byte arrives, before any decoding, so the client can
separate uplink transport from server processing without the two machines
sharing a clock:

```json
{
  "ok": true,
  "type": "upload_ack",
  "client_frame": 42,
  "request_bytes": 7213,
  "payload_recv_ms": 0.06,
  "idle_wait_ms": 91.4,
  "recv_last_byte_ns": 987661234
}
```

`recv_last_byte_ns` is the server-clock stamp of completion of the userspace
read of the final payload byte, on the same timeline as the clocksync exchange.
Combined with the client's send stamp and the measured offset it gives an
application-level one-way estimate:

```
uplink_one_way_ms = (recv_last_byte_ns - offset - client_send_ns) / 1e6
```

This is the protocol's **phone-to-DGX application uplink latency** boundary:
client send-call start through server userspace-read completion. Report its
p50/p95 as the measured result.

Report `clock_sync_rtt_ms` separately as synchronization quality. Half of that
RTT is the maximum directional ambiguity in the offset estimate at
synchronization time; it is not a statistical error bar on the latency
distribution. Isolating modem-only air-interface latency requires modem or
RAN-side telemetry and is outside this application protocol.

`payload_recv_ms` runs from the first byte of the length prefix to the last
payload byte. It is **not** the uplink duration — it starts only once the first
`recv()` returns, so it excludes everything before the first byte, and if the
kernel already buffered the payload it measures little more than a memory copy.
Idle time waiting for a client that has not sent anything yet is reported
separately as `idle_wait_ms` so it never contaminates either figure.

The second reply is the result:

```json
{
  "ok": true,
  "type": "result",
  "client_frame": 42,
  "face_count": 1,
  "boxes_xyxy": [[10.0, 20.0, 80.0, 120.0]],
  "jpeg_receive_span_ms": 0.06,
  "jpeg_decode_ms": 0.26,
  "model_queue_ms": 0.002,
  "predict_ms": 16.2,
  "response_build_ms": 0.03,
  "server_process_ms": 16.5,
  "prev_response_write_ms": 0.15,
  "preprocess_ms": 1.2,
  "inference_ms": 8.5,
  "postprocess_ms": 0.7,
  "server_wall_ms": 11.0,
  "decoded_width": 320,
  "decoded_height": 240,
  "jpeg_bytes_received": 7213,
  "device": "cuda:0",
  "model": "yolov10n-face.pt"
}
```

`server_wall_ms` is retained for protocol v1 compatibility and covers the model
predict call only. `server_process_ms` covers decode through result-dict build:
it starts after the ack has been written and ends before `json.dumps` and the
socket write, both of which are reported as `prev_response_write_ms` on the
following response. `response_build_ms` is dict construction, not serialisation.

### Backward compatibility

Omitting `want_ack` (or setting it false) suppresses the ack phase, and the
server replies once with the result. A v1 client therefore works unchanged
against a v2 server.

## Echo

A no-op request used by the client's transport probe. The server replies as soon
as the payload has fully arrived, with zero processing in between, so the client
measures pure path behaviour for a payload of a chosen size.

Request header, with an arbitrary payload of the size under test:

```json
{"type":"echo","seq":17,"response_bytes":0}
```

Response, padded to `response_bytes`:

```json
{
  "ok": true,
  "type": "echo_reply",
  "seq": 17,
  "request_bytes": 131124,
  "payload_recv_ms": 18.6,
  "idle_wait_ms": 249.8
}
```
