# Internal Test Kit

## Current: 1.1.1

Download:

```text
EdgeAi_Yolo_Baruch_Test_Kit_1.1.1.zip
```

ZIP SHA-256:

```text
78d32b43a06ad825bb470db5ddc151b7554be68ad861e397674e201840284e3a
```

APK SHA-256 inside the ZIP:

```text
b320d4261609cd1e01e3f7391aa37508cc20a7fe6c70edbeef979ab448378f5d
```

**The DGX server must be updated to protocol 2 as well.** 1.1.1 measures one-way
phone-to-DGX latency, which needs both sides. Against an older server the app
still runs and still detects faces, but logs `-1` for that measurement. The
server files are in `DGX_server/` inside the ZIP, or `server/` in the repo.

Changes since 1.0.0:

- one-way phone-to-DGX latency via a clock-sync handshake
- two-phase upload acknowledgement separating uplink from server processing
- full client and server timing decomposition (see `LATENCY_METRICS.md`)
- transport probe: payload size against idle gap, randomised order
- video replay mode for byte-identical payloads across runs
- upload downscale knob, faster JPEG path
- `round_trip_ms` renamed `request_response_ms`

## Previous: 1.0.0

```text
EdgeAi_Yolo_Baruch_Test_Kit_1.0.0.zip
```

Kept for reproducing the July 10 sessions. Protocol 1.

---

These are debug-signed internal test builds, suitable for controlled lab
testing, not Play Store or public production distribution.
