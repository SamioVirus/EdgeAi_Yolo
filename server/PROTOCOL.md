# Face Flag TCP Protocol

The Android client and Python server use the same protocol as the PC remote-inference app.

## Framing

Each message is:

```text
uint32_be json_header_length
uint32_be image_payload_length
json_header_bytes
optional_image_bytes
```

The JSON header is UTF-8. The image payload is a JPEG frame for inference requests.

## Ping

Request:

```json
{"type":"ping"}
```

Response:

```json
{"ok":true,"type":"pong","protocol_version":1,"device":"cuda:0","model":"yolov10n-face.pt"}
```

## Inference

Request header:

```json
{"type":"infer","imgsz":320,"conf":0.35}
```

The request includes a JPEG payload.

Response:

```json
{
  "ok": true,
  "face_count": 1,
  "boxes_xyxy": [[10.0, 20.0, 80.0, 120.0]],
  "preprocess_ms": 1.2,
  "inference_ms": 8.5,
  "postprocess_ms": 0.7,
  "server_wall_ms": 11.0,
  "device": "cuda:0",
  "model": "yolov10n-face.pt"
}
```
