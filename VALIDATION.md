# Validation Record

Validated on June 24, 2026.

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
