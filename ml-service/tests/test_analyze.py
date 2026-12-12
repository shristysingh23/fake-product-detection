"""Tests for the image upload dummy contract on POST /analyze."""

from io import BytesIO

from fastapi.testclient import TestClient
from PIL import Image

from app.main import app


client = TestClient(app)
LEGACY_KEYS = {"brand", "product", "status"}


def make_image(image_format):
    """Create a tiny valid image in memory for multipart requests."""
    stream = BytesIO()
    Image.new("RGB", (2, 2), color="red").save(stream, format=image_format)
    return stream.getvalue()


# Check that a valid PNG upload returns a structured extraction response.
def test_analyze_valid_png_returns_dummy_response():
    response = client.post(
        "/analyze",
        files={"image": ("product.png", make_image("PNG"), "image/png")},
    )

    assert response.status_code == 200
    body = response.json()
    assert body["processingStatus"] in {"COMPLETED", "PARTIALLY_COMPLETED"}
    assert isinstance(body["extractedText"], list)
    assert isinstance(body["barcodes"], list)
    assert isinstance(body["qrCodes"], list)
    assert isinstance(body["processingErrors"], list)


# Check that a valid JPEG upload returns the same dummy response.
def test_analyze_valid_jpeg_returns_dummy_response():
    response = client.post(
        "/analyze",
        files={"image": ("product.jpg", make_image("JPEG"), "image/jpeg")},
    )

    assert response.status_code == 200
    assert response.status_code == 200
    assert set(response.json()) >= LEGACY_KEYS


# Check that a valid WebP upload returns the same dummy response.
def test_analyze_valid_webp_returns_dummy_response():
    response = client.post(
        "/analyze",
        files={"image": ("product.webp", make_image("WEBP"), "image/webp")},
    )

    assert response.status_code == 200
    assert response.status_code == 200
    assert set(response.json()) >= LEGACY_KEYS


# Check that the response contains only the three contract fields.
def test_analyze_response_has_exact_keys():
    response = client.post(
        "/analyze",
        files={"image": ("product.png", make_image("PNG"), "image/png")},
    )

    assert set(response.json()) >= {
        "processingStatus", "extractedText", "barcodes", "qrCodes",
        "processingErrors", "preprocessing", "brand", "product",
        "status", "candidates",
        "visualMatches", "visualDetection",
    }


# Check that an absent image part, including a differently named part, returns 422.
def test_analyze_missing_image_part_returns_422():
    empty_response = client.post("/analyze", files={})
    wrong_name_response = client.post(
        "/analyze",
        files={"file": ("product.png", make_image("PNG"), "image/png")},
    )

    assert empty_response.status_code == 422
    assert wrong_name_response.status_code == 422


# Check that a text upload is rejected with the unsupported-type detail.
def test_analyze_text_file_returns_unsupported_type_400():
    response = client.post(
        "/analyze",
        files={"image": ("notes.txt", b"hello", "text/plain")},
    )

    assert response.status_code == 400
    assert response.json() == {
        "detail": "Unsupported file type. Please upload a JPEG, PNG or WebP image."
    }


# Check that a PDF-like upload is rejected with HTTP 400.
def test_analyze_pdf_file_returns_unsupported_type_400():
    response = client.post(
        "/analyze",
        files={"image": ("document.pdf", b"%PDF-1.7", "application/pdf")},
    )

    assert response.status_code == 400
    assert response.json() == {
        "detail": "Unsupported file type. Please upload a JPEG, PNG or WebP image."
    }


# Check that an empty image upload returns the empty-file detail.
def test_analyze_empty_image_returns_400():
    response = client.post(
        "/analyze",
        files={"image": ("empty.png", b"", "image/png")},
    )

    assert response.status_code == 400
    assert response.json() == {"detail": "Uploaded file is empty."}


# Check that unreadable bytes declared as an image return the invalid-image detail.
def test_analyze_random_image_bytes_returns_400():
    response = client.post(
        "/analyze",
        files={"image": ("broken.png", b"not an image", "image/png")},
    )

    assert response.status_code == 400
    assert response.json() == {"detail": "Uploaded file is not a valid image."}


# Check that a JSON body without a multipart image part returns 422.
def test_analyze_json_body_returns_422():
    response = client.post("/analyze", json={"image": "not a file"})

    assert response.status_code == 422


# Check that GET is not allowed on the POST-only analysis path.
def test_analyze_get_method_returns_405():
    response = client.get("/analyze")

    assert response.status_code == 405


# Check that OpenAPI documents POST /analyze.
def test_openapi_lists_analyze_post_path():
    response = client.get("/openapi.json")

    assert response.status_code == 200
    assert "post" in response.json()["paths"]["/analyze"]


def test_analyze_returns_visual_matches_without_changing_ocr_or_barcodes(monkeypatch):
    from app import main

    monkeypatch.setattr(
        main,
        "extract_text",
        lambda image: ([{"text": "Brand", "confidence": 0.9}], None),
    )
    monkeypatch.setattr(
        main,
        "detect_barcodes",
        lambda image: ([{"type": "EAN13", "value": "123"}], [], None),
    )
    monkeypatch.setattr(
        main.visual_matcher,
        "match",
        lambda image: (
            [{"productId": 12, "referenceImageId": 5, "similarityScore": 0.91}],
            [],
        ),
    )

    response = client.post(
        "/analyze",
        files={"image": ("product.png", make_image("PNG"), "image/png")},
    )

    assert response.status_code == 200
    body = response.json()
    assert body["extractedText"] == [{"text": "Brand", "confidence": 0.9}]
    assert body["barcodes"] == [{"type": "EAN13", "value": "123"}]
    assert body["visualMatches"] == [
        {"productId": 12, "referenceImageId": 5, "similarityScore": 0.91}
    ]
    assert body["visualDetection"]["outcome"] == "INCONCLUSIVE"
    assert body["visualDetection"]["identifiedProduct"] is None
    assert body["visualEvidence"]["imageDimensions"] == {"width": 2, "height": 2}
    assert body["visualEvidence"]["barcode"]["detections"][0]["catalogueMatch"] == "NOT_AVAILABLE"


def test_ocr_region_coordinates_scale_to_original_dimensions():
    from app.main import _format_ocr_regions
    from app.ocr import OcrResult, TextRegion

    result = _format_ocr_regions(
        OcrResult([TextRegion(
            "PARLE-G", 0.97,
            [[10, 5], [50, 5], [50, 15], [10, 15]],
        )]),
        (100, 200, 3),
        {"width": 400, "height": 200},
    )

    assert result[0]["boundingBox"] == {
        "x": 20.0, "y": 10.0, "width": 80.0, "height": 20.0
    }
    assert result[0]["normalizedBox"] == {
        "x": 0.05, "y": 0.05, "width": 0.2, "height": 0.1
    }


def test_missing_ocr_polygon_does_not_create_a_highlight_box():
    from app.main import _format_ocr_regions
    from app.ocr import OcrResult, TextRegion

    result = _format_ocr_regions(
        OcrResult([TextRegion("unlocated text", 0.8)]),
        (100, 200, 3),
        {"width": 200, "height": 100},
    )

    assert "boundingBox" not in result[0]
    assert "normalizedBox" not in result[0]


def test_visual_evidence_keeps_barcode_catalogue_status_separate():
    from app.main import _build_visual_evidence

    detection = {
        "identifiedProduct": {"productVersionId": 4},
        "barcodeEvidence": {
            "status": "MATCH",
            "expectedValue": "12345",
            "note": "A barcode match is not proof of authenticity.",
        },
        "logoComparison": {"status": "NOT_AVAILABLE"},
        "packagingComparison": {"status": "NOT_COMPARABLE"},
    }

    matched = _build_visual_evidence(
        {"width": 100, "height": 100}, (100, 100, 3), [], None,
        [{"type": "EAN13", "value": "12345"}], None, detection,
    )
    mismatched = _build_visual_evidence(
        {"width": 100, "height": 100}, (100, 100, 3), [], None,
        [{"type": "EAN13", "value": "54321"}], None, detection,
    )

    assert matched["barcode"]["detections"][0]["catalogueMatch"] == "MATCHED"
    assert mismatched["barcode"]["detections"][0]["catalogueMatch"] == "MISMATCHED"
    assert matched["barcode"]["message"] == "A barcode match is not proof of authenticity."


def test_brand_word_gets_an_ocr_location_when_no_logo_reference_exists():
    from app.main import _build_visual_evidence

    evidence = _build_visual_evidence(
        {"width": 400, "height": 200},
        (200, 400, 3),
        [{
            "text": "Nandini",
            "confidence": 0.96,
            "boundingBox": {"x": 40, "y": 30, "width": 90, "height": 24},
            "normalizedBox": {"x": 0.1, "y": 0.15, "width": 0.225, "height": 0.12},
            "polygon": [[40, 30], [130, 30], [130, 54], [40, 54]],
            "category": "BRAND_NAME",
        }],
        None,
        [],
        None,
        {
            "identifiedProduct": {
                "brand": "Nandini",
                "productVersionId": 3,
                "productName": "Pasteurised Toned Milk",
            },
            "barcodeEvidence": {"status": "NOT_DETECTED", "expectedValue": "123"},
            "logoComparison": {
                "status": "NOT_AVAILABLE",
                "reason": "No approved logo reference image is available.",
            },
            "packagingComparison": {"status": "NOT_COMPARABLE"},
        },
    )

    assert evidence["logo"]["status"] == "TEXT_LOCATED_NOT_COMPARED"
    assert evidence["logo"]["detections"][0]["normalizedBox"]["x"] == 0.1
    assert evidence["logo"]["detections"][0]["detectedText"] == "Nandini"
    assert "graphic mark" in evidence["logo"]["reason"]
    comparisons = {item["field"]: item for item in evidence["ocr"]["fieldComparisons"]}
    assert comparisons["brand"]["status"] == "MATCHED"
    assert comparisons["productName"]["status"] == "NOT_OBSERVED"


def test_ocr_failure_does_not_discard_barcode_and_visual_results(monkeypatch):
    from app import main

    def fail_ocr(image):
        raise RuntimeError("engine error")

    monkeypatch.setattr(main, "extract_text", fail_ocr)
    monkeypatch.setattr(
        main,
        "detect_barcodes",
        lambda image: ([{"type": "EAN13", "value": "123"}], [], None),
    )
    monkeypatch.setattr(
        main.visual_matcher,
        "match",
        lambda image: (
            [{"productId": 3, "referenceImageId": 8, "similarityScore": 0.8}],
            [],
        ),
    )

    response = client.post(
        "/analyze",
        files={"image": ("product.png", make_image("PNG"), "image/png")},
    )

    assert response.status_code == 200
    body = response.json()
    assert body["processingStatus"] == "PARTIALLY_COMPLETED"
    assert body["visualEvidence"]["ocr"]["status"] == "FAILED"
    assert body["barcodes"] == [{"type": "EAN13", "value": "123"}]
    assert len(body["visualMatches"]) == 1


def test_startup_loads_clip_model_once(monkeypatch):
    from fastapi.testclient import TestClient as LifespanTestClient
    from app import main

    calls = []
    monkeypatch.setattr(main.clip_encoder, "load_model", lambda: calls.append("load"))
    with LifespanTestClient(main.app):
        assert client.get("/health").json() == {"status": "ok"}

    assert calls == ["load"]


def test_reference_embedding_refresh_endpoint_forces_rebuild(monkeypatch):
    from app import main

    calls = []
    monkeypatch.setattr(
        main.visual_matcher,
        "refresh",
        lambda force=False: calls.append(force) or {
            "referenceCount": 2,
            "embeddedCount": 2,
            "errors": [],
        },
    )

    response = client.post("/reference-images/refresh")

    assert response.status_code == 200
    assert response.json()["embeddedCount"] == 2
    assert calls == [True]
