# Start Here

This kit has two independent roles.

## Phone Tester

Open `BARUCH_TEST_GUIDE.md` and install:

```text
edgeai-yolo-1.0.0-test.apk
```

The phone tester does not install Expo Go, Node.js, Python, or Android Studio.

## DGX Operator

Open `DGX_OPERATOR_GUIDE.md`. The server files are:

- `server/` in the full Git repository
- `DGX_server/` in the compact test ZIP

The DGX operator starts the real YOLO model and gives the phone tester a
reachable IP address and TCP port.

## Required Test Order

1. Prove the app and DGX server over **Wi-Fi / LAN setup**.
2. Only after that passes, run **5G cellular test**.
3. Export the CSV after each run.

A Wi-Fi pass does not prove the 5G lab route. A 5G connection failure after a
Wi-Fi pass should be investigated as network routing/firewall/APN reachability.
