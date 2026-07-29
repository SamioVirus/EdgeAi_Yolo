# Validation Record

## 1.1.1 — July 28, 2026

Same phone (Samsung SM-F741U), server on `cuda:0`, over an adb reverse tunnel
rather than the lab network. Transport figures from this run are therefore not
representative of 5G; the phone-side and server-side figures are real.

### Passed

- Clean build; Python syntax checks on all three server files.
- Protocol v2 end to end: ping, clocksync, two-phase `upload_ack`, echo, and
  v1 compatibility (a client omitting `want_ack` still gets a single result).
- Clock sync on loopback returned offset `0.002 ms`, as it must on one host.
- Cross-machine application uplink: `9.25 ms` for a 9.3 KB payload, with
  clock-sync RTT `4.06 ms` and maximum directional offset ambiguity `2.03 ms`
  recorded separately. The result was correctly below the `13.95 ms`
  upload-to-ack upper bound.
- CSV integrity: 52 columns, zero header/row mismatches across four runs.
- `network_executor_queue_ms` median `0.21 ms`, p95 `1.17 ms` — measured, not
  asserted.
- Encode `11.5 ms` at 640x480 and `5.5 ms` at 320x240, against `57 ms` in July.
- Payload `22.1 KB` at 640x480, `7.1 KB` at 320x240.
- Video replay determinism: two runs of one clip, zero `jpeg_bytes` mismatches
  across all 67 overlapping `video_frame_index` values.
- Transport probe produced a usable fit and detected an idle-dependent effect.
- `smoke_test.py` correctly accepts a protocol 2 endpoint (exit 0) and rejects a
  protocol 1 endpoint (exit 1), naming the missing capabilities and reporting
  the failed echo.
- Kit APK installs from clean and reports `versionName 1.1.1`.
- Physical-phone failure path: an endpoint advertising `clocksync` but failing
  all nine handshake samples was rejected with a clear connection error. The
  endpoint received zero inference requests, so no invalid one-way value or
  session data escaped.
- Physical-phone resynchronization path: one persistent TCP connection carried
  nine initial clocksync samples, more than 1,000 inference frames and two
  further nine-sample synchronizations at 60-second intervals.
- The resynchronization run saved 1,057 rows with 53 columns and zero malformed
  rows. `clock_sync_age_ms` reset twice and never exceeded 59,937 ms.

### Still not proven

The 5G lab route remains untested from this location, unchanged from below.
The transport numbers above came from an adb tunnel and say nothing about radio
behaviour.

---

## 1.0.0 — June 24, 2026

## Tested Configuration

- Phone: Samsung SM-F741U
- App package: `com.samiovirus.edgeaiyolo`
- App version: `1.0.0`
- Network mode: `wifi_lan`
- Phone address: `192.168.0.102`
- Server address: `192.168.0.205:8900`
- Model: `yolov10n-face.pt`
- Inference device: `cuda:0`

## Passed Checks

- Clean Android command-line build with the repository Gradle wrapper.
- APK install and launch on a physical Android phone.
- Camera permission workflow.
- Front/back camera selection.
- TCP connection from phone to the real YOLO server.
- Live camera preview.
- Both `FACE_NOT_PRESENT` and `FACE_PRESENT`.
- Live total, round-trip, encode, server, and inference timings.
- Stop during an active stream without a false `Not connected` error.
- Automatic CSV save on Stop.
- In-app CSV viewer.
- Android share sheet with the CSV attached.
- Wi-Fi/LAN and 5G cellular mode controls and explanatory hints.
- Python compilation and DGX shell-script syntax checks.
- Protocol ping and real blank-image inference using CUDA.

## Sample Run

The physical-phone Wi-Fi/LAN run produced:

- 933 result rows
- states: `FACE_NOT_PRESENT`, `FACE_PRESENT`
- average `total_ms`: `122.012`
- minimum `total_ms`: `84.148`
- maximum `total_ms`: `1428.565`

The first request includes model/CUDA warm-up and should not be treated as
steady-state performance.

## Not Yet Proven

The actual 5G lab route has not been tested from this development location.
That test requires:

- the target DGX Spark
- the lab SIM/eSIM and 5G network
- a DGX IP/port reachable through the 5G user-plane path

A successful Wi-Fi/LAN run proves the app, protocol, model, and server work. It
does not prove lab 5G routing or radio performance.
