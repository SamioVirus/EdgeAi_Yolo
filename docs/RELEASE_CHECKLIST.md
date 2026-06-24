# Internal Test Release Checklist

Before sending a test kit:

1. Build the APK from a clean checkout with `gradlew.bat assembleDebug`.
2. Install it on a physical Android phone.
3. Confirm the installed package is `com.samiovirus.edgeaiyolo`.
4. Run the server with `yolov10n-face.pt`.
5. Confirm the app displays the model name and `cuda:0` or the intended NVIDIA
   device.
6. Verify front and back camera switching.
7. Verify `FACE_PRESENT` and `FACE_NOT_PRESENT`.
8. Stop while inference is active and confirm no false `Not connected` error.
9. Confirm Stop saves a CSV.
10. Open **View last log** and **Export last log**.
11. Run the Wi-Fi/LAN setup path.
12. Record that the actual 5G path still requires the lab network and DGX.
13. Rename the APK to `edgeai-yolo-1.0.0-test.apk`.
14. Compute and include its SHA-256 checksum.

Do not tell a tester that the 5G path passed based only on a Wi-Fi/LAN run.
