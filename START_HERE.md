# Start Here

**Doing both the DGX and the phone yourself? Read `BARUCH_INSTRUCTIONS.md`** —
it covers install, configure and test for both sides in one document. The
role-split guides below are for when two different people are involved.

This kit has two independent roles. **Both sides must be at 1.1.0 / protocol 2.**

The measurement this round exists to produce is one-way phone-to-DGX latency,
and it requires the app and the server to cooperate. A mismatched pair still
runs, still detects faces, and still writes a CSV — it just leaves that one
column empty. Check versions before testing, not afterwards.

## Phone Tester

Open `BARUCH_TEST_GUIDE.md` and install:

```text
edgeai-yolo-1.1.0-test.apk
```

Uninstall any earlier EdgeAI YOLO first; both builds share a name.

The phone tester does not install Expo Go, Node.js, Python, or Android Studio.

## DGX Operator

Open `DGX_OPERATOR_GUIDE.md`. The server files are:

- `server/` in the full Git repository
- `DGX_server/` in the compact test ZIP

The DGX operator starts the real YOLO model and gives the phone tester a
reachable IP address and TCP port. The smoke test must print `protocol=2`.

## Required Test Order

1. Prove the app and DGX server over **Wi-Fi / LAN setup**.
2. Only after that passes, run **5G cellular test**.
3. Run the **transport probe** before drawing conclusions from camera data.
4. Run the **video replay** of one fixed clip against each port.
5. Export the CSV after each run.

A Wi-Fi pass does not prove the 5G lab route. A 5G connection failure after a
Wi-Fi pass should be investigated as network routing/firewall/APN reachability.

## Reference

- `LATENCY_METRICS.md` — every CSV column, and what each one does *not* mean.
- `ROADMAP.md` — why the schema changed and what the July 10 data does and does
  not support.
