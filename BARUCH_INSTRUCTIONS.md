# EdgeAI YOLO — Install, Configure, Test

Everything for the 5G session in one place: DGX side, phone side, and the runs.

Version **1.1.1 / protocol 2**. Both sides must match — see step 0.

Everything downloads directly from GitHub. No archive attachment needed.

**Repository:** https://github.com/SamioVirus/EdgeAi_Yolo

**Phone APK** — download from the release page:
https://github.com/SamioVirus/EdgeAi_Yolo/releases/tag/v1.1.1

**DGX server** — clone, or download the files individually:

```bash
git clone https://github.com/SamioVirus/EdgeAi_Yolo.git
cd EdgeAi_Yolo/server
```

If the DGX has no outbound git access, download these six files from
`server/` in the web UI (**Raw** → save):
`face_flag_server.py`, `face_flag_tcp.py`, `smoke_test.py`,
`requirements.txt`, `setup_dgx.sh`, `start_dgx.sh`

**Docs** — read in the browser, no download needed:
`BARUCH_INSTRUCTIONS.md` (this file), `docs/LATENCY_METRICS.md`,
`docs/ROADMAP.md`

---

## 0. Why the version matters

This round measures **one-way latency: roughly how long a frame takes to get
from the phone to the DGX**. That is the number the edge case rests on, and it
is new in 1.1.0. It needs the app and the server to cooperate.

Here is the trap: an old server accepts everything the new app sends and still
returns correct face results. Nothing errors. The app just records `-1` for the
one measurement the session exists to produce, and you find out afterwards.

So confirm before testing — **on every endpoint you plan to use**, which means
both `8900` and `9000` if you are doing the cloud comparison. A relay in front
of one port can be running a different build from the other. Checks are in
steps 3 and 8.

### What we measure

The headline metric is **phone-to-DGX application uplink latency**:
`uplink_one_way_ms`. It starts when the phone begins sending a frame and ends
when the DGX application has completed reading that frame. Those are the
boundaries the deployed inference system actually experiences.

The phone and DGX align their clocks with a nine-sample NTP-style exchange on
the same persistent TCP connection used for inference. The client keeps the
lowest-RTT sample and refreshes the clock offset every 60 seconds.

Report the measured latency distribution first, with clock synchronization as
a separate quality diagnostic:

```text
Phone-to-DGX application uplink: p50 9.3 ms, p95 12.1 ms
Clock sync: RTT 4.1 ms; maximum directional offset ambiguity at sync 2.1 ms
End to end: p50 <value> ms, p95 <value> ms
```

`clock_sync_rtt_ms / 2` is not a statistical error bar on the latency result.
It is the maximum directional ambiguity in the clock-offset estimate at the
time of synchronization. Frame-to-frame behavior belongs in p50/p95.

Methodology boundary: this is deliberately an application-path measurement,
not a modem-only air-interface measurement. Isolating radio scheduling alone
requires modem or RAN-side telemetry.

---

# PART A — DGX

## 1. Requirements

- Linux on the DGX, Python 3.10+
- Working NVIDIA driver and CUDA-enabled PyTorch
- Inbound TCP port `8900` allowed from the phone setup network and the 5G path
- If you also want the cloud comparison: a second port, normally `9000`

## 2. Install

```bash
cd EdgeAi_Yolo/server
chmod +x setup_dgx.sh start_dgx.sh
./setup_dgx.sh
```

The setup uses `--system-site-packages` so it reuses the NVIDIA PyTorch build.

Output must say:

```text
CUDA available: True
Ultralytics import: OK
```

**Stop if CUDA is False.** A CPU run is not a 5G edge-performance test.

If you already have an older copy of this server on the DGX, replace
`face_flag_server.py`, `face_flag_tcp.py` and `smoke_test.py`. That is the whole
update — protocol 2 is backward compatible, so an older phone still works
against it.

Offline DGX: copy `yolov10n-face.pt` into the folder first, otherwise the server
tries to download it on first start.

## 3. Start and verify

```bash
./start_dgx.sh
```

Expected:

```text
Loaded yolov10n-face.pt on cuda:0; listening on 0.0.0.0:8900
```

In a second terminal, run the smoke test **against every endpoint you will
test** — not just the local one:

```bash
cd EdgeAi_Yolo/server
source .venv/bin/activate
python smoke_test.py 127.0.0.1 --port 8900
python smoke_test.py <cloud-or-relay-address> --port 9000
```

Each must print:

```text
Server ready: protocol=2 ... capabilities=upload_ack,clocksync,echo
127.0.0.1:8900 is ready: one-way measurement and probe both work.
```

The smoke test also performs a real echo request rather than trusting the
advertisement, since a relay can forward a ping and still mishandle probe
traffic. If anything is missing or broken it exits non-zero and names it. Fix
that endpoint before testing it.

**Check each port separately.** `8900` answering correctly says nothing about
`9000`: a relay or proxy in front of one port can be forwarding to a different
build entirely. Capabilities are checked rather than the version number alone
for exactly this reason — the version is what a build claims, the capability
list is what the endpoint you actually dialled will answer.

## 4. Get the address for the phone

```bash
hostname -I
```

Pick the address reachable from the phone's network — the DGX usually has
several, and a management address often is not the right one. Note it down with
the port.

## 5. Record a baseline ping

Before the app runs, ping the DGX from the phone's path and save the output.

Two things to be aware of when comparing it to app numbers later:

- **ICMP ping has no ports, so it is not the same five-tuple as the app's TCP
  connection.** It shares the destination and the UE path, which is what makes
  it useful, but it is a different flow and may be treated differently.
- **A 64-byte ping and a 150 KB frame are not comparable.** Ping measures
  latency on an empty path. It cannot tell you how long a payload two thousand
  times larger takes to push uplink.

For a genuine same-five-tuple baseline, use the app's **transport probe**
(step 10). It runs on the actual persistent TCP socket, on the same port, and
its 0 KB samples are the closest thing to a ping that shares the app's flow.
Record both: the ping for the lab's reference, the probe for the comparison.

---

# PART B — Phone

## 6. Install

1. On the phone, open
   https://github.com/SamioVirus/EdgeAi_Yolo/releases/tag/v1.1.1
   and download `edgeai-yolo-1.1.1-test.apk`.
2. **Uninstall any earlier EdgeAI YOLO first.** Both builds are called EdgeAI
   YOLO, and mixing them is easy to do and hard to spot in the data afterwards.
3. Open the APK from Files or Downloads.
4. If Android blocks it, allow **Install unknown apps** for that app, then retry.
5. Open **EdgeAI YOLO** and allow camera access.

## 7. Configure

| Setting | Value |
| --- | --- |
| Server IP / host | the DGX address from step 4 |
| Port | `8900` |
| Input source | `Live camera` |
| Network path | `Wi-Fi / LAN setup` (for now) |
| Send FPS | `10` |
| YOLO image size | `320` |
| Confidence threshold | `0.35` |
| JPEG quality | `85` |
| Upload long edge | `0` |
| Camera | `Front` |

`Upload long edge = 0` means send the full camera frame. That reproduces the
July 10 configuration, so this run is directly comparable to it.

## 8. Prove it works on Wi-Fi first

Do this before touching 5G. It separates app and server problems from 5G routing
problems, which otherwise look identical.

1. Put the phone on a network that can reach the DGX.
2. Tap **Start**.
3. Confirm you see: `connected`, the model name and NVIDIA device,
   `FACE_PRESENT` / `FACE_NOT_PRESENT` tracking correctly, and moving numbers.
4. **Confirm the top metrics line shows a real uplink number and a clock-sync
   diagnostic:**

```text
PHONE -> DGX one way 9.25 ms (+/-2.03)
```

The compact `+/-` value on screen is half the latest clock-sync RTT. Treat it
as synchronization quality, not as observed latency variance or a confidence
interval.

If it says `n/a`, that endpoint lacks clocksync. Stop, fix step 2 for that
endpoint, restart. Repeat this check after switching to port `9000`.

5. Tap **Stop**. The CSV saves automatically.

Do not continue until this passes.

---

# PART C — The runs

Run these in order. Each one removes a variable, so skipping ahead loses the
ability to interpret what follows.

## 9. Switch to 5G

Select **5G cellular test**, keep the same IP and port, turn Wi-Fi off. The app
binds itself to cellular regardless, but turning Wi-Fi off makes the state
obvious. Confirm Android shows 5G.

If Wi-Fi passed but 5G fails to connect, report exactly that — it means the
cellular path cannot route to the DGX IP/port. Reinstalling the app will not fix
a routing condition.

## 10. Transport probe — run this first

Tap **Run transport probe** with no session running. Takes about 90 seconds;
leave the phone alone. Saves `edgeai_transport_probe_<timestamp>.csv`.

It sends fixed-size payloads on the same socket and port as a real session, with
no camera and no inference in the path. It sweeps 0/32/64/128/256 KB against
idle gaps of 0/25/50/100/250/500/1000 ms, in randomised order.

This separates four things a ping cannot:

- fixed path cost — the intercept at 0 KB, 0 ms idle
- uplink throughput — the slope against payload size
- idle / DRX wake-up penalty — the rise with idle gap
- server processing — excluded by construction, the probe does none

A single small ping measures only the first of those. The app uploads 150–180 KB
per frame, so throughput and idle behaviour are exactly what we need to know.

Run it against both ports.

## 11. Live camera, baseline

`Upload long edge = 0`, quality `85`. Run:

- 30-second smoke test
- 1-minute baseline
- 5-minute measured run

Include periods with a face visible and with no face visible. Stop after each.

## 12. Live camera, reduced payload

Repeat the 1-minute run with `Upload long edge = 320` and JPEG quality `65`.

The server resizes to 320 before inference anyway, so every pixel above that
crosses the uplink and is then discarded. Compare `jpeg_bytes` and
`uplink_one_way_ms` against step 11.

Note the lighting. Dim scenes produce sensor noise, and noise makes JPEGs much
larger, which directly inflates upload time.

## 13. Video replay — the cleanest local vs cloud comparison

Record one 30-second clip and reuse it for every replay run:

- 0–10 s: no face
- 10–20 s: face present
- 20–30 s: no face

Then:

1. Set **Input source** to `Upload face video`.
2. Tap **Choose video file**, pick the clip.
3. Tap **Start**. It shows `Preparing video...` while it decodes and encodes
   every frame up front — deliberately, so that work stays outside the
   measurement.
4. It replays the cached frames and stops on its own.
5. Repeat against the other port, changing nothing else.

Re-pick the file if you restart the app; the selection is not saved.

Why this matters: both runs send **byte-identical payloads**, which removes the
camera, the scene, the lighting and the encoder as variables. That is the
strongest local-vs-cloud evidence the app can produce.

Be careful what you conclude from it, though. A difference between the two ports
is the **whole path plus the backend** — network, relay, server hardware, server
configuration, model build and current load. It is only a clean network
comparison if both ports are confirmed to terminate on the same server
configuration. Worth checking, given the July "cloud" endpoint was the same
private lab address as local and so was clearly relayed.

Sanity check: `state` should flip to `FACE_PRESENT` around `source_video_ms`
10000 and back around 20000.

---

# PART D — Results

## 14. Export

- **View last log** reads the newest CSV in the app.
- **Export last log** sends it by email, Drive, or any share target.

Export after every run.

## 15. What the numbers mean

**The headline:**

- `uplink_one_way_ms` — phone send-call start to DGX userspace-read completion.
  Report its p50 and p95 as **phone-to-DGX application uplink latency**.
- `clock_sync_rtt_ms` — synchronization quality. Report it separately; half of
  it is the maximum directional clock-offset ambiguity at the latest sync, not
  a statistical error bar on the latency distribution.
- `clock_sync_age_ms` — age of the offset used for that row. The client refreshes
  the offset every 60 seconds.

**Supporting:**

- `capture_to_result_ms` — sensor to result in hand. Full user-visible latency.
- `upload_ack_ms` — upper bound on uplink; it also contains the ack coming back.
- `server_process_ms` — server decode through result build.
- `network_executor_queue_ms` — time waiting for the app's network thread.
  Should be near zero. If it is not, the app is queueing and everything
  downstream is suspect.
- `jpeg_bytes` with `sent_width` / `sent_height` — what was actually on the wire.

Two naming notes: `request_response_ms` replaces the old `round_trip_ms` — same
measurement point, but it was never a network-only round trip. And schema 1's
`server_wall_ms` started *after* JPEG decode, so it understated server cost;
`server_process_ms` is the honest figure.

Full column reference: `LATENCY_METRICS.md`.

## 16. Send with the CSVs

- phone model and Android version
- Wi-Fi/LAN or 5G, and which port
- server IP and port
- start time and duration of each run
- input source, and the clip filename for replay runs
- lighting conditions
- the baseline ping output from step 5
- whether face state tracked correctly
- screenshot of any error

---

## Quick reference

| Step | What | Why |
| --- | --- | --- |
| 3 | Smoke test shows `capabilities=upload_ack,clocksync,echo` **on every port** | Otherwise the main measurement is silently absent |
| 8 | App shows a real one-way number, not `n/a` | Same check from the phone side |
| 10 | Transport probe, both ports | Isolates the path with no camera, no model |
| 11 | Live camera, long edge `0` | Comparable to July 10 |
| 12 | Live camera, long edge `320`, quality `65` | Tests the payload hypothesis |
| 13 | Video replay, both ports | Identical bytes; removes camera and scene |

Steps 10 and 13 are the ones that isolate the path. Please do not skip them.
