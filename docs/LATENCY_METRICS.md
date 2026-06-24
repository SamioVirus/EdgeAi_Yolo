# Latency Metrics

The Android client logs one CSV row per frame sent to the server.

## Run Context

- `network_mode`: `wifi_lan` or `5g_cellular`.
- `camera`: `front` or `back`.
- `host` and `port`: server endpoint used for the run.
- `send_fps`, `imgsz`, `conf`, and `jpeg_quality`: app settings.
- `face_count`: number of faces returned by YOLO.
- `state`: `FACE_PRESENT` or `FACE_NOT_PRESENT`.
- `device`: server inference device, normally `cuda:0` on the DGX.
- `model`: exact YOLO model filename reported by the server.

## Client Metrics

- `jpeg_bytes`: compressed frame payload size.
- `encode_ms`: Android YUV-to-JPEG conversion time.
- `round_trip_ms`: time from TCP send start to full response received.
- `total_ms`: `encode_ms + round_trip_ms`.
- `skipped_throttle`: frames intentionally skipped to maintain the configured send FPS.
- `skipped_busy`: frames skipped because a prior inference request was still in flight.

## Server Metrics

- `preprocess_ms`: Ultralytics preprocessing time.
- `inference_ms`: model inference time.
- `postprocess_ms`: Ultralytics postprocessing time.
- `server_wall_ms`: server-side wall time around the YOLO predict call.

For 5G-path evaluation, use `total_ms` as the main app-visible latency. Compare
`round_trip_ms` with `server_wall_ms` to estimate transport and non-inference
overhead. This is application-layer latency; it is not a modem or radio-only
latency measurement.
