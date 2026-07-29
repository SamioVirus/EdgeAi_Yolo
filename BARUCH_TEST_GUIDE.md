# Baruch Test Guide

## What You Receive

- `edgeai-yolo-1.1.1-test.apk`
- DGX server IP address
- Server port, normally `8900`

You do not need Expo Go, Node.js, Android Studio, Python, or this repository.

## 0. Before You Start: Version Check

The app and the DGX server must both be at version 1.1.1 / protocol 2. The main
number this session exists to produce — one-way phone-to-DGX latency — needs
both sides. An older server still accepts everything and still returns face
results, so a mismatch does not look like a failure; the number is just missing.

Ask the DGX operator to confirm their smoke test prints this **for every port
you will test**, including `9000` if you are doing the cloud comparison:

```text
Server ready: protocol=2 ... capabilities=upload_ack,clocksync,echo
<host>:<port> is ready: one-way measurement and probe both work.
```

One port answering correctly says nothing about another — a relay in front of
one can be forwarding to a different build.

Then, once you have started a run, confirm the app's first metrics line shows a
real number and not `n/a`:

```text
PHONE -> DGX one way 9.25 ms (+/-2.03)
```

The compact `+/-` value is a clock-synchronization diagnostic: half the latest
sync RTT. It is not the observed latency variance or a statistical confidence
interval. Report p50/p95 for the latency result and keep synchronization
quality separate.

If it says `n/a`, that endpoint does not support clocksync. Stop and tell the
operator; carrying on will produce a CSV with `-1` in the column that matters.
Re-check after switching to port `9000`.

## 1. Install the App

1. Copy or download `edgeai-yolo-1.1.1-test.apk` onto the Android phone.
2. Open the APK from the phone's Files or Downloads app.
3. If Android blocks the install, allow **Install unknown apps** for that Files
   or browser app, then retry.
4. If an older EdgeAI YOLO is already installed, uninstall it first. Both builds
   are called EdgeAI YOLO and the CSV records the version, so mixing them is
   easy to do and hard to spot afterwards.
5. Open **EdgeAI YOLO**.
6. Allow camera access when Android asks. Video replay does not need the camera,
   but the live-camera runs do.

## 2. Run the Wi-Fi/LAN Setup Check First

Do this before measuring 5G. It separates app/server problems from 5G routing
problems.

1. Confirm the DGX operator says the server is running.
2. Connect the phone to a Wi-Fi/LAN that can reach the DGX.
3. In the app, select **Wi-Fi / LAN setup**.
4. Enter the DGX IP address in **Server IP / host**.
5. Leave **Port** set to `8900` unless the operator gives another port.
6. Leave the initial test settings at:
   - Input source: `Live camera`
   - Send FPS: `10`
   - YOLO image size: `320`
   - Confidence threshold: `0.35`
   - JPEG quality: `85`
   - Upload long edge: `0` (no downscale, matches the July 10 runs)
7. Choose **Camera: Front** for a simple face test.
8. Tap **Start**.
9. Confirm the app shows:
   - `connected`
   - model name and NVIDIA device
   - `FACE_PRESENT` when a face is visible
   - `FACE_NOT_PRESENT` when no face is visible
   - changing latency numbers
10. Tap **Stop**. The app automatically saves the CSV.

Do not continue to the 5G measurement until this setup check passes.

## 3. Run the 5G Cellular Test

1. Select **5G cellular test**.
2. Keep the same server IP and port supplied by the DGX operator.
3. Turn phone Wi-Fi off. This is not strictly required because the app binds
   itself to cellular, but it makes the test state obvious.
4. Confirm Android shows a 5G cellular connection.
5. Tap **Start**.
6. Run:
   - 30-second smoke test
   - 1-minute baseline
   - 5-minute measured run
7. Include periods with a face visible and no face visible.
8. Tap **Stop** after each run.

If Wi-Fi/LAN succeeds but 5G fails, report that exact result. It usually means
the cellular lab path cannot route to the DGX IP/port; reinstalling the app will
not fix that network condition.

## 4. Run the Transport Probe

Do this **before** drawing any conclusion from a camera session. The probe sends
fixed-size payloads on the same socket and port as a real run, with no camera and
no inference involved, so it measures the path by itself.

1. Make sure a session is stopped.
2. Tap **Run transport probe**.
3. Leave the phone alone for about 90 seconds. Progress appears in the status
   line.
4. It saves `edgeai_transport_probe_<timestamp>.csv`.

It sweeps payload sizes 0/32/64/128/256 KB against idle gaps of
0/25/50/100/250/500/1000 ms. That separates four things a ping cannot:

- fixed path cost (the intercept at 0 KB, 0 ms idle)
- uplink throughput (the slope against payload size)
- idle or DRX wake-up penalty (the rise with idle gap)
- server processing (excluded by construction — the probe does none)

This is the measurement to run first in a live session with the lab.

## 5. Run the Video Replay Comparison

Both runs send **exactly the same bytes**, which removes the camera, the scene,
the lighting and the encoder as variables.

A difference between two ports is then the whole path *plus* the backend —
relay, hardware, configuration, model build and load. It is a clean network
comparison only if both ports are confirmed to terminate on the same server
configuration.

Record one 30-second clip and reuse it for every run:

- 0–10 s: no face
- 10–20 s: face present
- 20–30 s: no face

Then:

1. Set **Input source** to `Upload face video`.
2. Tap **Choose video file** and pick the clip.
3. Tap **Start**. It shows `Preparing video...` while it decodes and encodes
   every frame up front — that work is deliberately kept outside the measurement.
4. It then replays the cached frames and stops on its own at the end.
5. Repeat against the other port without changing anything else.

Re-pick the file if you restart the app; the selection is not saved.

Check that `state` flips to `FACE_PRESENT` around `source_video_ms` 10000 and
back around 20000. If it does, the pipeline is behaving on known input.

## 6. Run the Payload Comparison

Repeat the 1-minute 5G run twice, changing only **Upload long edge**:

- `0` — uploads the full camera frame, as in July
- `320` — downscales before encoding

The server resizes to `imgsz` before inference anyway, so anything above that is
paid for on the uplink and then discarded. Compare `jpeg_bytes` and
`upload_ack_ms` between the two runs.

If `jpeg_bytes` is far larger than expected for the resolution, the cause is
usually scene noise in dim lighting rather than resolution. Try JPEG quality 65
and 50 as well, and note the lighting.

## 7. Read or Send the Results

- Tap **View last log** to read the newest CSV in the app.
- Tap **Export last log** to send the CSV by email, Drive, or another Android
  share target.

**The number this whole exercise exists to produce:**

- `uplink_one_way_ms` — **phone-to-DGX application uplink latency**, from the
  phone's send-call start to DGX userspace-read completion. Report p50 and p95.
- `clock_sync_rtt_ms` — synchronization quality. Report it separately; half is
  the maximum directional clock-offset ambiguity at the latest sync, not a
  statistical error bar.
- `clock_sync_age_ms` — age of the offset used for each row. The client refreshes
  it every 60 seconds.

This measures the application path the deployed system experiences. A
modem-only air-interface measurement would require modem or RAN telemetry.

Supporting values:

- `capture_to_result_ms`: sensor to result in hand. Full user-visible latency.
- `upload_ack_ms`: upper bound on uplink — it also contains the ack coming back.
- `server_process_ms`: server decode through result build.
- `response_read_ms`: result body read. Not the whole downlink.
- `network_executor_queue_ms`: time waiting for the app's network thread. Should
  be near zero; if it is not, the app is queueing and everything else is suspect.
- `jpeg_bytes` with `sent_width`/`sent_height`: what was actually on the wire.

`request_response_ms` replaces the old `round_trip_ms`. Same measurement point,
more accurate name — it was never a network-only round trip. Full column
reference is in `docs/LATENCY_METRICS.md`.

## What to Report

Send these details with the CSV:

- phone model
- Android version
- Wi-Fi/LAN or 5G cellular
- server IP and port
- test start time and duration
- input source used, and the clip filename if replaying video
- lighting conditions (this affects JPEG size a lot)
- whether face state changed correctly
- screenshot of any error

## Run Order for the Live Session

1. Operator ping to the same destination over the same UE path, recorded.
   Note that ICMP has no ports, so this is not the app's five-tuple — the
   transport probe below is the same-socket baseline.
2. Transport probe, both ports.
3. Live camera, `Upload long edge = 0` — the July-comparable baseline.
4. Live camera, `Upload long edge = 320`, quality 65.
5. Video replay of the fixed clip, port 8900 then port 9000.

Steps 2 and 5 are the ones that isolate the path; do not skip them.
