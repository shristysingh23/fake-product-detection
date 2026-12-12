from typing import Any

import cv2


def _region(points: Any, image_shape: tuple[int, ...]) -> dict | None:
    try:
        normalized_points = [
            (float(point[0]), float(point[1])) for point in points
        ]
    except (TypeError, ValueError, IndexError):
        return None
    if not normalized_points:
        return None
    height, width = image_shape[:2]
    left = max(0.0, min(point[0] for point in normalized_points))
    top = max(0.0, min(point[1] for point in normalized_points))
    right = min(float(width), max(point[0] for point in normalized_points))
    bottom = min(float(height), max(point[1] for point in normalized_points))
    if right <= left or bottom <= top:
        return None
    return {
        "boundingBox": {
            "x": round(left, 2),
            "y": round(top, 2),
            "width": round(right - left, 2),
            "height": round(bottom - top, 2),
        },
        "normalizedBox": {
            "x": round(left / width, 6),
            "y": round(top / height, 6),
            "width": round((right - left) / width, 6),
            "height": round((bottom - top) / height, 6),
        },
        "polygon": [
            [round(x, 2), round(y, 2)] for x, y in normalized_points
        ],
    }


def detect_barcodes(image) -> tuple[list[dict], list[dict], str | None]:
    barcodes: list[dict] = []
    qr_codes: list[dict] = []
    errors = []

    try:
        detector = cv2.QRCodeDetector()
        ok, decoded_info, points, _ = detector.detectAndDecodeMulti(image)
        if ok:
            for index, value in enumerate(decoded_info):
                value = str(value).strip()
                if value:
                    result = {"type": "QR_CODE", "value": value}
                    if points is not None and index < len(points):
                        region = _region(points[index], image.shape)
                        if region:
                            result.update(region)
                    qr_codes.append(result)
    except Exception:
        errors.append("QR code detection failed.")

    try:
        from pyzbar.pyzbar import decode
        from PIL import Image
        import numpy as np
        pil_image = Image.fromarray(cv2.cvtColor(image, cv2.COLOR_BGR2RGB))
        for decoded in decode(pil_image):
            value = decoded.data.decode("utf-8", errors="replace").strip()
            if not value:
                continue
            type_name = str(decoded.type)
            rect = decoded.rect
            left, top = int(rect.left), int(rect.top)
            region = _region(
                [
                    (left, top),
                    (left + int(rect.width), top),
                    (left + int(rect.width), top + int(rect.height)),
                    (left, top + int(rect.height)),
                ],
                image.shape,
            )
            if type_name.upper().startswith("QR"):
                result = {"type": type_name, "value": value}
                if region:
                    result.update(region)
                qr_codes.append(result)
            else:
                result = {"type": type_name, "value": value}
                if region:
                    result.update(region)
                barcodes.append(result)
    except (ImportError, OSError):
        errors.append("Barcode decoder is unavailable.")
    except Exception:
        errors.append("Barcode decoding failed.")

    return barcodes, qr_codes, "; ".join(errors) if errors else None
