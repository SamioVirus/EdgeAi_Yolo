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
13. Rename the APK to `edgeai-yolo-<version>-test.apk`, matching `versionName`
    in `app/build.gradle.kts`. Bump `versionName` and `versionCode` for any
    schema or protocol change — the version is written into every CSV, and two
    builds sharing a version cannot be told apart afterwards.
14. Compute and include its SHA-256 checksum in `release/README.md`.
15. Run `smoke_test.py` against every endpoint the testers will use, not just
    one. It must report all of `upload_ack`, `clocksync`, `echo`.
16. Publish a GitHub release with the APK attached as a loose asset, so testers
    who cannot receive archive attachments can still download it.
17. Refresh the release kit: guides, `docs/`, server files, and regenerate
    `SHA256.txt`. Stale kits are the easiest way to ship a working app with a
    broken test plan.

Do not tell a tester that the 5G path passed based only on a Wi-Fi/LAN run.
