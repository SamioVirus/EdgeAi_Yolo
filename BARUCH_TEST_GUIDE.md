# Baruch Test Guide

## What You Receive

- `edgeai-yolo-1.0.0-test.apk`
- DGX server IP address
- Server port, normally `8900`

You do not need Expo Go, Node.js, Android Studio, Python, or this repository.

## 1. Install the App

1. Copy or download `edgeai-yolo-1.0.0-test.apk` onto the Android phone.
2. Open the APK from the phone's Files or Downloads app.
3. If Android blocks the install, allow **Install unknown apps** for that Files
   or browser app, then retry.
4. Open **EdgeAI YOLO**.
5. Allow camera access when Android asks.

## 2. Run the Wi-Fi/LAN Setup Check First

Do this before measuring 5G. It separates app/server problems from 5G routing
problems.

1. Confirm the DGX operator says the server is running.
2. Connect the phone to a Wi-Fi/LAN that can reach the DGX.
3. In the app, select **Wi-Fi / LAN setup**.
4. Enter the DGX IP address in **Server IP / host**.
5. Leave **Port** set to `8900` unless the operator gives another port.
6. Leave the initial test settings at:
   - Send FPS: `10`
   - YOLO image size: `320`
   - Confidence threshold: `0.35`
   - JPEG quality: `85`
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

## 4. Read or Send the Results

- Tap **View last log** to read the newest CSV in the app.
- Tap **Export last log** to send the CSV by email, Drive, or another Android
  share target.

The most important values are:

- `total_ms`: JPEG encode time plus full TCP request/response time.
- `round_trip_ms`: full TCP request/response time.
- `inference_ms`: YOLO model inference time on the server.
- `server_wall_ms`: total server time around YOLO processing.

## What to Report

Send these details with the CSV:

- phone model
- Android version
- Wi-Fi/LAN or 5G cellular
- server IP and port
- test start time and duration
- whether face state changed correctly
- screenshot of any error
