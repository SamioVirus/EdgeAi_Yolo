# Internal Test Kit

## Current: 1.1.0

Download:

```text
EdgeAi_Yolo_Baruch_Test_Kit_1.1.0.zip
```

ZIP SHA-256:

```text
4294bb06c2f1a8168a0953ed9b383df6e7ec050e0289d9ad8e5c91cd9f82fd48
```

APK SHA-256 inside the ZIP:

```text
301e03300fb361253e113eeebb7b537e666fa54651c88246e522c46de3cbae91
```

**The DGX server must be updated to protocol 2 as well.** 1.1.0 measures one-way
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
