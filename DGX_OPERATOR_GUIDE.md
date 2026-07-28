# DGX Operator Guide

## Goal

Run the real YOLO face model on the DGX and make TCP port `8900` reachable from
the phone's setup network and 5G lab path.

The server has no synthetic fallback. A successful app connection means the
model loaded and answered the startup ping.

## Requirements

- Linux on the NVIDIA/DGX system
- Python 3.10 or newer
- working NVIDIA driver and CUDA-enabled PyTorch environment
- terminal access
- inbound TCP port `8900` allowed from the intended lab networks

## 1. Copy the Server Folder

Copy the server folder to the DGX.

From the full Git repository:

```bash
cd EdgeAi_Yolo/server
```

From the compact Baruch test ZIP:

```bash
cd DGX_server
```

## 2. Prepare the Python Environment

The setup script uses `--system-site-packages` so it can reuse the
NVIDIA-provided PyTorch installation:

```bash
chmod +x setup_dgx.sh start_dgx.sh
./setup_dgx.sh
```

The output must say:

```text
CUDA available: True
Ultralytics import: OK
```

Stop here if CUDA is false. Do not call a CPU run a 5G edge-performance test.

## 3. Start the Server

```bash
./start_dgx.sh
```

Expected output includes:

```text
Loaded yolov10n-face.pt on cuda:0; listening on 0.0.0.0:8900
```

If the model file is absent, the server attempts to download it from the
project's configured model release. For an offline DGX, copy
`yolov10n-face.pt` into the `server` folder before starting.

## 4. Verify Locally on the DGX

Open a second terminal:

```bash
cd EdgeAi_Yolo/server
source .venv/bin/activate
python smoke_test.py 127.0.0.1 --port 8900
```

Run this against **every endpoint the testers will use**, not just the local
one. If the cloud comparison uses port `9000`, check that separately:

```bash
python smoke_test.py 127.0.0.1 --port 8900
python smoke_test.py <cloud-or-relay-address> --port 9000
```

Expected output:

```text
Server ready: protocol=2 ... capabilities=upload_ack,clocksync,echo
127.0.0.1:8900 is ready: one-way measurement and probe both work.
```

The smoke test exits non-zero and names what is missing otherwise. It also
performs a real echo request rather than trusting the advertisement, since a
relay can forward a ping and still mishandle the probe traffic.

**Check the capability list, not just the version.** The version is what a build
claims; the capabilities are what the endpoint you actually dialled will answer.
Those differ when a relay or proxy sits in front, which is precisely the cloud
path's situation — `8900` answering correctly proves nothing about `9000`.

**If capabilities are missing, stop and update the server files.** The phone app
measures one-way phone-to-DGX latency by asking the server for an upload
acknowledgement and a clock-sync exchange. A protocol 1 server answers neither,
so the app silently logs `-1` in `uplink_one_way_ms` and `clock_sync_rtt_ms` and
the main number the session exists to produce is simply absent from the CSV.

The app still runs and still records everything else, which is exactly why this
is worth checking up front rather than discovering it in the data afterwards.

To update from the compact ZIP, replace `face_flag_server.py`, `face_flag_tcp.py`
and `PROTOCOL.md` from `DGX_server/`. From the Git repository:

```bash
cd EdgeAi_Yolo && git pull
```

Protocol 2 is backward compatible: an older phone app that does not request an
acknowledgement still works against this server unchanged.

## 5. Give Baruch the Endpoint

Find the DGX address that is reachable from the phone's network:

```bash
hostname -I
```

Give Baruch:

- reachable DGX IP or DNS name
- TCP port `8900`

The DGX may have multiple addresses. An address that works from a management
LAN is not automatically reachable from the 5G user-plane network.

## 6. Firewall and Routing Check

The lab network must permit:

```text
Android phone -> DGX_IP:8900/TCP
```

While Baruch taps **Start**, watch for:

```text
Client connected: PHONE_IP:PORT
```

Interpretation:

- No connection on Wi-Fi/LAN: wrong IP, server/firewall issue, or networks are
  isolated.
- Wi-Fi/LAN works but 5G does not: 5G routing/firewall/APN/user-plane issue.
- Both connect but face state is wrong: camera/model/confidence issue.

Do not expose this unauthenticated test server directly to the public internet.
Use an isolated lab network or network-level access control.
