# Latency Metrics

The Android client logs one CSV row per frame sent to the server. The header
block records `schema=2`.

## Why the schema changed

Schema 1 logged a single `round_trip_ms` covering everything between the socket
write and the full response. That one number bundled together uplink transport,
server socket reads, JPEG decoding, model queueing, inference, and the downlink,
so it could not be used to locate a bottleneck. Schema 2 breaks it apart.

Two naming corrections came with it:

- `round_trip_ms` is now **`request_response_ms`**. The measurement point is
  unchanged — still stamped immediately before the socket write — but the old
  name implied a network round trip, which it never was. Moving the stamp to
  after `flush()` would be worse, not better: it would hide part of the uplink,
  and `flush()` only guarantees the bytes reached the OS, never that the modem
  transmitted them.
- `server_wall_ms` in schema 1 started *after* the JPEG had fully arrived and
  been decoded, so it understated server cost. It is still logged unchanged for
  continuity, but **`server_total_ms`** is the honest figure.

## Run context

- `network_mode`: `wifi_lan` or `5g_cellular`.
- `camera`: `front` or `back`.
- `host`, `port`: server endpoint used for the run.
- `send_fps`, `imgsz`, `conf`, `jpeg_quality`: app settings.
- `send_long_edge`: requested upload long edge in px, or `0` for no downscale.
- `source_width` / `source_height`: what the camera actually delivered.
- `sent_width` / `sent_height`: what was actually encoded and uploaded.
- `decoded_width` / `decoded_height`: what the server decoded, as a cross-check.
- `face_count`, `state`, `device`, `model`.

Logging the source and sent dimensions closes a real gap: schema 1 never
recorded them, so there was no way to tell what resolution was on the wire.

## Phone

| Column | Meaning |
| --- | --- |
| `camera_to_analysis_ms` | Sensor timestamp to analyzer callback. Camera pipeline delivery latency. |
| `encode_ms` | YUV to NV21 conversion plus JPEG compression, including any downscale. |
| `network_executor_queue_ms` | Time the frame waited for the network thread. |
| `socket_write_flush_ms` | Writing header and payload and returning from `flush()`. |
| `jpeg_bytes` | Compressed payload size actually uploaded. |

`network_executor_queue_ms` exists to settle an argument. The app gates on an
`inFlight` flag and drops frames rather than buffering them, so this should sit
near zero. Logging it turns "there is no application queue" from an assertion
into a measurement.

`camera_to_analysis_ms` compares `ImageInfo.timestamp` against
`SystemClock.elapsedRealtimeNanos()`. On devices whose camera reports
`TIMESTAMP_SOURCE_UNKNOWN` the two clocks can differ, which would show up as a
large constant offset rather than a plausible per-frame delay. Sanity-check it
once per device before trusting it.

## Transport

### The headline number: `uplink_one_way_ms`

**Phone-to-DGX application uplink latency.** The timer starts when the phone
begins sending the frame and ends when the DGX application completes its
userspace read. These are the transport boundaries the deployed inference
system actually experiences.

It requires knowing the offset between the two clocks, which the client
establishes with an NTP-style exchange on the already-open socket at connect
time: t1 client send, t2 server receive, t3 server send, t4 client receive, over
nine samples, keeping the lowest-RTT one.

```
offset = ((t2 - t1) + (t3 - t4)) / 2
rtt    = (t4 - t1) - (t3 - t2)
uplink_one_way_ms = (server_last_byte_stamp - offset) - client_send_stamp
```

Report the measured distribution as the result:

```text
Phone-to-DGX application uplink: p50 9.3 ms, p95 12.1 ms
```

### Synchronization quality

`clock_sync_rtt_ms` records the round trip of the lowest-RTT synchronization
sample. Half of that RTT is the maximum directional ambiguity in the offset
estimate at synchronization time. It is a supporting synchronization-quality
diagnostic, not a statistical error bar on `uplink_one_way_ms` and not the
observed frame-to-frame variance.

Report it separately:

```text
Clock sync: RTT 4.1 ms; maximum directional offset ambiguity at sync 2.1 ms
```

Two free-running oscillators also drift apart, so a single sync at connect does
not stay valid across a long run. The client re-syncs every 60 seconds between
frames, and `clock_sync_age_ms` records how stale the offset was for each row.
If the synchronization diagnostic is large relative to the edge-versus-cloud
difference, treat that comparison as inconclusive rather than over-precision.

Measurement boundary: this is intentionally an application-path measurement.
It includes the transport behavior experienced by the deployed application; it
does not claim to isolate modem-only air-interface latency. That narrower
attribution requires modem or RAN-side telemetry.

### Supporting columns

| Column | Meaning |
| --- | --- |
| `upload_ack_ms` | Send start until the ack is fully read. **Upper bound on uplink**, not uplink — it also contains server receive, ack construction and ack downlink. |
| `clock_sync_rtt_ms` | RTT of the best clocksync sample. Report separately as synchronization quality; half is the maximum directional offset ambiguity at synchronization, not latency variance. `-1` if never synced. |
| `clock_sync_age_ms` | How old the clock offset was when this frame was sent. `-1` if never synced. |
| `server_recv_span_ms` | Server-side first-byte to last-byte span. |
| `time_to_first_response_byte_ms` | Send start until the first result byte is readable. |
| `post_ack_to_first_byte_ms` | Ack received until the first result byte: server work plus first-byte downlink. |
| `response_read_ms` | First result byte until fully read. **Result body only** — this is not the whole downlink. |
| `request_response_ms` | Send start until the result is fully read. |

`server_recv_span_ms` deserves a warning. It starts when the server's first
`recv()` returns, so it excludes radio scheduling and propagation before the
first byte, and if the kernel has already buffered the payload it collapses to
little more than a memory copy — which is why it reads ~0.07 ms on a fast path.
It tells you whether a payload arrived in one burst or was spread out. It is not
transit time. Use `uplink_one_way_ms` for that.

`-1` in any of these means the server was running protocol v1 and sent no ack.

## Server

| Column | Meaning |
| --- | --- |
| `jpeg_decode_ms` | `cv2.imdecode` time. |
| `model_queue_ms` | Time waiting on the model lock. |
| `predict_ms` | Ultralytics predict call. |
| `response_build_ms` | Building the result dict. **Not** JSON serialisation — `json.dumps` happens later, inside the socket write. |
| `server_process_ms` | Decode through dict build. Excludes the preceding ack write and the following `json.dumps` plus socket write. |
| `prev_response_write_ms` | Actual write time of the *previous* response, including `json.dumps`. Non-zero means the downlink is backing up. |
| `preprocess_ms`, `inference_ms`, `postprocess_ms` | Ultralytics internal split. |
| `server_wall_ms` | Schema 1 compatibility. Model predict only. |

`server_process_ms` is deliberately narrower than "everything the server owns".
The ack write happens before it starts and the response write happens after it
ends, so those two are reported separately rather than being folded in and
mislabelled.

## Totals and counters

- `total_ms`: `encode_ms + request_response_ms`. Schema 1 compatible.
- `capture_to_result_ms`: sensor timestamp to result in hand. The honest
  end-to-end number, and the one to quote.
- `skipped_throttle` / `skipped_busy`: cumulative counters.
- `skipped_throttle_delta` / `skipped_busy_delta`: per-row deltas.

The deltas matter. Cumulative counters can only ever increase, so a rising total
proves nothing on its own. A stable delta means the drop rate is steady; a
climbing delta is what an actual runaway backlog would look like.

Note that skips are largely an *effect* of latency, not a cause. The camera
produces frames at roughly 30 fps and the `inFlight` gate allows one request at
a time, so the achievable rate is about `1 / (encode + request_response)`.
Everything else is dropped by design.

## Video replay mode

Set **Input source** to *Upload face video* to replay a clip instead of the live
camera. The whole clip is decoded and JPEG-encoded up front, so that work stays
outside the measured window; the replay then feeds the cached frames through the
identical socket path on a monotonic schedule, dropping rather than queueing.

| Column | Meaning |
| --- | --- |
| `source_mode` | `live_camera` or `uploaded_video`. |
| `source_video_ms` | Position within the clip, in ms. `-1` for live camera. |
| `video_frame_index` | Index into the prepared frame list. `-1` for live camera. |

`camera_to_analysis_ms` and `encode_ms` are `0` in replay mode by construction —
both happened during preparation. `source_filename` is in the header block.

The point is comparability: the same clip produces byte-identical payloads on
every run, removing the camera, scene, lighting and encoder as variables.
Verified on device — two runs of the same clip gave zero `jpeg_bytes` mismatches
across all overlapping `video_frame_index` values.

It does not follow that two endpoints differ only in the network. A difference
between them covers the whole path *and* the backend: relay, server hardware,
server configuration, model build and load. Treat it as a network comparison
only once both endpoints are verified to terminate on the same configuration.

The selection is held in memory, so re-pick the file after an app restart.

## Reading a run

1. Check `network_executor_queue_ms` is near zero. If it is not, there is a real
   app-side queue and everything downstream is suspect.
2. Report the p50 and p95 of `uplink_one_way_ms` as phone-to-DGX application
   uplink latency. Report `clock_sync_rtt_ms` separately as synchronization
   quality; do not present half of it as a statistical `±` error bar.
3. Split the rest: `post_ack_to_first_byte_ms` (server plus first-byte downlink,
   cross-check against `server_process_ms`) and `response_read_ms` (body read).
4. Compare `uplink_one_way_ms` against `jpeg_bytes`. If time scales with size,
   the path is throughput-limited and a small-packet ping cannot characterise it.
5. Check `encode_ms` and `skipped_busy_delta` between the first and last quarter
   of the run. Flat values rule out thermal or backlog degradation.

For anything below the socket, use the transport probe (see `ROADMAP.md`).
Application-layer numbers cannot prove radio behaviour; that needs modem or RAN
telemetry.
