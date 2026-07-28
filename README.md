# EdgeAI YOLO

Android-to-edge face detection for Wi-Fi/LAN setup checks and measured 5G
cellular tests.

The Android phone captures camera frames and sends JPEG images directly to a
Python YOLO server running on an NVIDIA/DGX system. The app displays
`FACE_PRESENT` or `FACE_NOT_PRESENT`, reports latency, and saves a CSV for each
completed run.

This repository intentionally contains one mobile app and one compatible
server. It does not use Expo Go, React Native, Node.js, a PC hotspot, or
synthetic detections.

## Architecture

```text
Android phone
  camera -> JPEG -> TCP port 8900
                         |
                         v
                 NVIDIA / DGX Spark
                 YOLO face inference
                         |
                         v
Android phone <- face count + server timings
```

The phone supports two network paths:

- `Wi-Fi / LAN setup`: prove the app and server work before the lab run.
- `5G cellular test`: bind the app to Android's cellular network for the
  measured test.

## Repository Layout

- `android/EdgeAiYolo`: native Kotlin Android Studio project.
- `server`: Python TCP YOLO face server and DGX scripts.
- `BARUCH_INSTRUCTIONS.md`: single end-to-end guide — DGX install, phone setup,
  and the full run order. Send this one to the tester.
- `START_HERE.md`: role split for the handoff package.
- `VALIDATION.md`: physical-device and real-model validation record.
- `BARUCH_TEST_GUIDE.md`: tester-only phone instructions.
- `DGX_OPERATOR_GUIDE.md`: server setup and verification.
- `docs/LATENCY_METRICS.md`: CSV field definitions (schema 2).
- `docs/ROADMAP.md`: measurement strategy, what the July 10 data does and does
  not support, and the plan for the live lab session.
- `docs/RELEASE_CHECKLIST.md`: maintainer handoff checklist.
- `server/PROTOCOL.md`: wire protocol, including the v2 two-phase ack.

## Tester Requirements

Baruch needs only:

1. An Android 8 or newer phone with a camera and the lab SIM/eSIM.
2. `edgeai-yolo-1.1.1-test.apk` from the
   [v1.1.1 release](https://github.com/SamioVirus/EdgeAi_Yolo/releases/tag/v1.1.1).
3. The DGX server IP address and TCP port, normally `8900`.
4. A DGX running **protocol 2** on every port under test. Confirm with
   `python smoke_test.py <host> --port <port>`.

Baruch does not need Expo Go, Node.js, Android Studio, Python, or source code.

## Developer Build

Open `android/EdgeAiYolo` in Android Studio, allow Gradle sync to complete, and
run the `app` configuration on a connected phone.

Command-line debug build:

```powershell
cd android\EdgeAiYolo
.\gradlew.bat assembleDebug
```

The APK is created under:

```text
android/EdgeAiYolo/app/build/outputs/apk/debug/app-debug.apk
```

Debug APKs are appropriate for controlled internal testing. A separately
managed release signing key is required before public distribution.

## Start Here

- Phone tester: [BARUCH_TEST_GUIDE.md](BARUCH_TEST_GUIDE.md)
- DGX operator: [DGX_OPERATOR_GUIDE.md](DGX_OPERATOR_GUIDE.md)
