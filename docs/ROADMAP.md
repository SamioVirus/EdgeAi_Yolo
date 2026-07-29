# Measurement Roadmap

Strategy: **instrument first, then optimise.** The July 10 sessions showed a
large unexplained residual, but the schema could not say what was in it. Guessing
at causes without that decomposition is how the review meeting stalled.

## What the July 10 data actually supports

Warm frames only, frame 1 excluded (model cold start).

| | Local `:8900` | Cloud `:9000` |
| --- | ---: | ---: |
| Results per second | 5.33 | 1.22 |
| Median encode | 57.4 ms | 71.3 ms |
| Median `round_trip_ms` | 98.5 ms | 728.4 ms |
| Median `server_wall_ms` | 4.7 ms | 14.3 ms |
| Residual (non-server) | 93.7 ms | 715.0 ms |
| Median payload | 143.9 KB | 179.4 KB |

Settled:

- **The DGX is not the bottleneck.** 4.7 ms and 14.3 ms of model time.
- **Phone-side encode was expensive.** 57 ms per frame is real.

Not supported by the data:

- **"Frames accumulate in an app queue."** CameraX runs with
  `STRATEGY_KEEP_ONLY_LATEST`, the app drops frames whenever a request is in
  flight, and the timer starts immediately before the socket write. There is no
  queue to accumulate in. `network_executor_queue_ms` now measures this directly.
- **"Rising skip counters prove the phone is progressively clogging."** They are
  cumulative counters; they can only rise. The per-quarter rate was stable and
  `encode_ms` was flat end to end.
- **"A 4–5 ms ping proves the network is not involved."** The ping is 64 bytes;
  the app uploads 150–180 KB per inference. On the cloud path, payload size and
  the residual correlate at about 0.47. Ping measures latency, not the time to
  push a payload 2000x larger.

Open, and the reason for the probe:

- **`round_trip_ms` minus `server_wall_ms` was never pure transport.** Schema 1's
  `server_wall_ms` started after the JPEG had arrived *and been decoded*, so the
  residual also contained server socket reads, JPEG decode, and response
  delivery. Schema 2 splits all of these.
- **Idle/DRX wake-up cost is plausible but unproven.** A fixed "full handshake
  every 100 ms" should not be assumed; DRX parameters are network-configured,
  not a universal constant, and confirming radio behaviour needs modem or RAN
  telemetry, not app timers. The probe bounds the effect from the app side.

## The measure that matters

**Frame leaves the phone → arrives at the DGX, in milliseconds.** That distance
is the edge story. The total end-to-end number is what a user feels, but the
one-way uplink is what makes or breaks the argument for edge compute.

Nothing in schema 2's first cut actually measured it. `upload_ack_ms` is an
upper bound (it includes the ack coming back), and `server_recv_span_ms` is a
lower bound that excludes everything before the first byte. `uplink_one_way_ms`
now measures phone-to-DGX application uplink via a clock-offset handshake.
Report its p50/p95 as the result and report `clock_sync_rtt_ms` separately as
synchronization quality.

## Phase 1 — Instrument (done)

- Protocol v2 with a two-phase `upload_ack`, splitting uplink from processing.
- Clocksync handshake yielding `uplink_one_way_ms`, reported as phone-to-DGX
  application uplink latency with separate synchronization-quality fields.
- Full client and server metric split. See `LATENCY_METRICS.md`.
- Source and sent frame dimensions logged.
- Per-row skip deltas alongside the cumulative counters.
- In-app transport probe, randomised order with a recorded seed.
- Video replay mode for byte-identical payloads across runs.

## Phase 2 — Reduce payload (done, needs 5G validation)

The server resizes to `imgsz` before inference, so every pixel above that is
paid for on the uplink and then discarded. The app now downscales before
encoding, via **Upload long edge**.

Measured on the bench (Wi-Fi/adb path, SM-F741U, 640x480 source):

| | 640x480, no downscale | 320x240 |
| --- | ---: | ---: |
| Payload | 22.1 KB | 7.1 KB |
| `encode_ms` | 11.5 ms | 5.5 ms |
| `capture_to_result_ms` | 140.9 ms | 131.5 ms |

Encode also measured 11.5 ms at the same 640x480 the field runs used, against
57 ms in July. The NV21 conversion now copies whole rows in bulk instead of one
bounds-checked `ByteBuffer.get(index)` per pixel, which removes a few hundred
thousand calls per frame, so a large improvement is expected. **This is not a
controlled A/B**, though: the bench run differed in scene, lighting and device
state. To attribute the gain properly, run the old and new builds against the
same clip in video replay mode.

The camera really was delivering 640x480 — now logged, previously unknown — so
the field's 143 KB is **not explained by resolution**. What remains is scene
content, lighting and device state; heavy sensor noise in a dim lab is the
leading candidate because noise is expensive to JPEG, but that is a hypothesis,
not a finding. Sweep quality 50/65/85 in the lab, log `jpeg_bytes`, and note the
lighting.

## Phase 3 — Transport probe (built, needs a 5G run)

**Run transport probe** sweeps payload size against idle gap on the same socket
and port as a real session, with no camera and no inference in the path.

- Sizes: 0, 32, 64, 128, 256 KB
- Idle gaps: 0, 25, 50, 100, 250, 500, 1000 ms
- 5 repeats each; writes `edgeai_transport_probe_<timestamp>.csv`
- **Order is randomised** with a fixed seed recorded in the header. Running all
  0 ms cases first and all 1000 ms cases last would confound idle gap with
  elapsed time, letting drift, thermals or Wi-Fi power saving impersonate a
  clean idle penalty.
- `actual_idle_ms` records measured idle since the previous response, not the
  requested `Thread.sleep` duration.

How to read it:

| Signal | Interpretation |
| --- | --- |
| Intercept at 0 KB, 0 ms idle | Fixed path cost: routing, proxy, base RTT |
| Slope against `request_kb` | Achievable uplink throughput |
| Rise with `idle_gap_ms` | Idle / DRX / slow-start wake-up penalty |
| `server_payload_recv_ms` | Uplink duration as measured server-side |

Bench run over the adb tunnel (**not** representative of 5G, and taken before
the ordering was randomised, so treat the idle figure as indicative only):

```
fit: rt = 19.3 ms + 0.1445 ms/KB   -> fixed 19.3 ms, throughput 55.3 Mbit/s
idle 0 ms p50 23.4 ms  vs  idle 1000 ms p50 57.1 ms   -> idle penalty +33.7 ms
```

This shows the probe **can detect an idle-dependent effect**. It does not
confirm Baruch's 5G DRX explanation, and it was measured on Wi-Fi over an adb
tunnel where Wi-Fi power saving, adb multiplexing and TCP state are all live
alternative explanations. Re-run it randomised on the lab path; only a result
there, ideally corroborated by RAN-side telemetry, would support the DRX story.

## Phase 4 — Live session with the 5G lab

Run in this order. Each step is cheap and each one removes a variable.

1. **Baseline ping** to the same destination over the same UE path, recorded.
   ICMP has no ports, so this is not the app's five-tuple; it shares the
   destination and path, nothing more.
2. **Transport probe on the lab path**, both ports. This runs on the actual
   persistent TCP socket, so its 0 KB samples are the same-five-tuple baseline.
   It also separates fixed path cost, throughput, and idle penalty — before the
   camera is involved.
3. **Session at July settings** (`send_long_edge=0`, quality 85) for a
   like-for-like comparison against July 10.
4. **Session at `send_long_edge=320`, quality 65.** Compare `uplink_one_way_ms`
   and `jpeg_bytes`.
5. **Video replay of one fixed clip**, local then cloud. Byte-identical payloads
   on both, which removes camera, scene, lighting and encoder. The residual
   difference is path *plus* backend — relay, hardware, configuration, model
   build, load — so it is a network comparison only if both endpoints are
   confirmed to terminate on the same server configuration.
6. **Cloud path repeat.** Note that the July "cloud" endpoint was
   `172.24.100.5:9000` — the same private lab address as local, so that traffic
   was relayed rather than going direct. Trace that relay before attributing its
   cost to the air interface.

Report the **p50 and p95 of `uplink_one_way_ms`** as phone-to-DGX application
uplink latency, with `capture_to_result_ms` beside it for the full user-visible
picture. Report `clock_sync_rtt_ms` separately; half of it is directional
clock-offset ambiguity at synchronization, not a statistical error bar on the
latency distribution.

## Recommended clip

One fixed 30-second recording, reused for every replay run:

- 0–10 s: no face
- 10–20 s: face present
- 20–30 s: no face

The known face-on/face-off boundaries double as a correctness check: `state`
should flip at the right `source_video_ms`.

## Out of scope for the app

`SO_TIMESTAMPING` can expose kernel transmit timestamps but is driver-dependent,
and even then it does not prove when the radio transmitted. Anything below the
socket needs modem or RAN telemetry from the lab side.
