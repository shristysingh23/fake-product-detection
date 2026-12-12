from io import BytesIO
import asyncio
from contextlib import asynccontextmanager
import difflib
import logging
import re

import cv2
from fastapi import FastAPI, File, HTTPException, UploadFile
from PIL import Image, UnidentifiedImageError

from app.detection import detect_barcodes
from app.schemas import AnalyzeResponse
from app.preprocessing import preprocess_image
from app.ocr import OcrResult, extract_text
from app.clip_service import ClipImageEncoder, ClipModelLoadError
from app.visual_matching import (
    BackendReferenceClient,
    ReferenceServiceError,
    VisualMatcher,
)
from app.visual_analysis import VisualDetectionEngine

logger = logging.getLogger(__name__)
clip_encoder = ClipImageEncoder()
visual_matcher = VisualMatcher(clip_encoder, BackendReferenceClient())
visual_detection_engine = VisualDetectionEngine()


def _text_category(text: str) -> str | None:
    normalized = " ".join(text.lower().split())
    if any(token in normalized for token in ("net wt", "net weight", "weight")):
        return "NET_WEIGHT"
    if "ingredient" in normalized:
        return "INGREDIENTS"
    if any(token in normalized for token in ("manufactured by", "marketed by", "manufacturer")):
        return "MANUFACTURER"
    return None


def _format_ocr_regions(ocr_result, processed_shape, original_dimensions):
    if isinstance(ocr_result, OcrResult):
        source = ocr_result.lines
    elif hasattr(ocr_result, "lines"):
        source = ocr_result.lines
    else:
        source = ocr_result

    processed_height, processed_width = processed_shape[:2]
    original_width = int(original_dimensions["width"])
    original_height = int(original_dimensions["height"])
    scale_x = original_width / processed_width
    scale_y = original_height / processed_height
    regions = []
    for item in source or []:
        if isinstance(item, dict):
            text = str(item.get("text", "")).strip()
            confidence = item.get("confidence")
            polygon = item.get("polygon", item.get("box", []))
        else:
            text = str(getattr(item, "text", "")).strip()
            confidence = getattr(item, "confidence", None)
            polygon = getattr(item, "box", [])
        if not text:
            continue
        points = []
        try:
            points = [
                (float(point[0]) * scale_x, float(point[1]) * scale_y)
                for point in polygon
            ]
        except (TypeError, ValueError, IndexError):
            points = []

        region = {
            "text": text,
            "confidence": confidence,
            "polygon": [[round(x, 2), round(y, 2)] for x, y in points],
            "category": _text_category(text),
        }
        if len(points) >= 4:
            left = max(0.0, min(x for x, _ in points))
            top = max(0.0, min(y for _, y in points))
            right = min(float(original_width), max(x for x, _ in points))
            bottom = min(float(original_height), max(y for _, y in points))
            if right > left and bottom > top:
                region["boundingBox"] = {
                    "x": round(left, 2),
                    "y": round(top, 2),
                    "width": round(right - left, 2),
                    "height": round(bottom - top, 2),
                }
                region["normalizedBox"] = {
                    "x": round(left / original_width, 6),
                    "y": round(top / original_height, 6),
                    "width": round((right - left) / original_width, 6),
                    "height": round((bottom - top) / original_height, 6),
                }
        regions.append(region)
    return regions


def _normalized_text(value):
    return "".join(character.lower() for character in value if character.isalnum())


def _reference_text_match(observed, expected):
    observed_normalized = _normalized_text(observed)
    expected_normalized = _normalized_text(expected)
    if not observed_normalized or not expected_normalized:
        return False
    if expected_normalized in observed_normalized:
        return True
    observed_tokens = set(re.findall(r"[a-z0-9]+", observed.lower()))
    expected_tokens = set(re.findall(r"[a-z0-9]+", expected.lower()))
    if expected_tokens and expected_tokens.issubset(observed_tokens):
        return True
    return difflib.SequenceMatcher(
        None, observed_normalized, expected_normalized, autojunk=False
    ).ratio() >= 0.88


def _assign_reference_categories(ocr_regions, visual_detection):
    identified = visual_detection.get("identifiedProduct") or {}
    fields = (
        ("brand", "BRAND_NAME"),
        ("productName", "PRODUCT_NAME"),
        ("netWeight", "NET_WEIGHT"),
        ("manufacturerOrMarketer", "MANUFACTURER"),
    )
    for region in ocr_regions:
        if region.get("category"):
            continue
        for field_name, category in fields:
            expected = identified.get(field_name)
            if expected and _reference_text_match(region["text"], str(expected)):
                region["category"] = category
                break


def _scale_detection_regions(regions, processed_shape, original_dimensions):
    processed_height, processed_width = processed_shape[:2]
    original_width = int(original_dimensions["width"])
    original_height = int(original_dimensions["height"])
    scale_x = original_width / processed_width
    scale_y = original_height / processed_height
    scaled = []
    for item in regions:
        result = dict(item)
        box = item.get("boundingBox")
        if box:
            result["boundingBox"] = {
                "x": round(float(box["x"]) * scale_x, 2),
                "y": round(float(box["y"]) * scale_y, 2),
                "width": round(float(box["width"]) * scale_x, 2),
                "height": round(float(box["height"]) * scale_y, 2),
            }
        polygon = item.get("polygon")
        if polygon:
            result["polygon"] = [
                [round(float(point[0]) * scale_x, 2),
                 round(float(point[1]) * scale_y, 2)]
                for point in polygon
            ]
        scaled.append(result)
    return scaled


def _build_visual_evidence(
    dimensions, processed_shape, ocr_regions, ocr_error, barcodes,
    barcode_error, visual_detection
):
    identified = visual_detection.get("identifiedProduct") or {}
    fields = (
        ("brand", identified.get("brand")),
        ("productName", identified.get("productName")),
        ("netWeight", identified.get("netWeight")),
        ("manufacturerOrMarketer", identified.get("manufacturerOrMarketer")),
    )
    field_comparisons = []
    for field_name, expected in fields:
        if not expected:
            continue
        matched_region = next(
            (
                region for region in ocr_regions
                if _reference_text_match(region["text"], str(expected))
            ),
            None,
        )
        field_comparisons.append({
            "field": field_name,
            "expected": expected,
            "observed": matched_region["text"] if matched_region else None,
            "status": "MATCHED" if matched_region else "NOT_OBSERVED",
        })

    barcode_evidence = visual_detection.get("barcodeEvidence") or {}
    expected_barcode = barcode_evidence.get("expectedValue")
    expected_available = expected_barcode is not None
    barcode_detections = []
    for item in barcodes:
        value = item.get("value")
        catalogue_match = (
            "NOT_AVAILABLE"
            if not expected_available
            else "MATCHED" if value == expected_barcode else "MISMATCHED"
        )
        barcode_detections.append({
            **item,
            "catalogueMatch": catalogue_match,
        })
    barcode_status = (
        "DETECTED" if barcode_detections
        else "UNAVAILABLE" if barcode_error
        else "NOT_DETECTED" if barcode_evidence.get("status") != "UNAVAILABLE"
        else "UNAVAILABLE"
    )

    logo_comparison = visual_detection.get("logoComparison") or {}
    logo_detection = {
        key: logo_comparison.get(key)
        for key in (
            "boundingBox", "normalizedBox", "referenceImageId",
            "referenceVersionId", "structuralSimilarity", "colorSimilarity",
            "method", "findings",
        )
        if logo_comparison.get(key) is not None
    }
    if logo_detection.get("boundingBox"):
        logo_detection["boundingBox"] = {
            "x": round(
                float(logo_detection["boundingBox"]["x"])
                * dimensions["width"] / processed_shape[1], 2
            ),
            "y": round(
                float(logo_detection["boundingBox"]["y"])
                * dimensions["height"] / processed_shape[0], 2
            ),
            "width": round(
                float(logo_detection["boundingBox"]["width"])
                * dimensions["width"] / processed_shape[1], 2
            ),
            "height": round(
                float(logo_detection["boundingBox"]["height"])
                * dimensions["height"] / processed_shape[0], 2
            ),
        }
    logo_status = logo_comparison.get("status", "NOT_COMPARABLE")
    logo_reason = logo_comparison.get("reason")
    if not logo_detection and identified.get("brand"):
        brand_region = next(
            (
                region for region in ocr_regions
                if region.get("boundingBox")
                and _reference_text_match(region["text"], str(identified["brand"]))
            ),
            None,
        )
        if brand_region is not None:
            logo_detection = {
                "boundingBox": brand_region["boundingBox"],
                "normalizedBox": brand_region.get("normalizedBox"),
                "polygon": brand_region.get("polygon", []),
                "detectedText": brand_region["text"],
                "referenceVersionId": identified.get("productVersionId"),
                "method": "OCR_BRAND_TEXT_LOCALIZATION",
                "findings": [
                    "Brand text localized from OCR; the graphic logo was not compared."
                ],
            }
            logo_status = "TEXT_LOCATED_NOT_COMPARED"
            logo_reason = (
                "The brand word was located by OCR, but no approved logo-region "
                "reference is available to compare the graphic mark."
            )
    packaging_comparison = visual_detection.get("packagingComparison") or {}
    packaging_status = packaging_comparison.get("status", "NOT_COMPARABLE")
    packaging_regions = []
    for comparison in packaging_comparison.get("referencesCompared", []):
        for region in comparison.get("suspiciousRegions", []):
            normalized = {
                "x": region.get("x"),
                "y": region.get("y"),
                "width": region.get("width"),
                "height": region.get("height"),
            }
            packaging_regions.append({
                **region,
                "normalizedBox": normalized,
                "boundingBox": {
                    "x": round(float(region["x"]) * dimensions["width"], 2),
                    "y": round(float(region["y"]) * dimensions["height"], 2),
                    "width": round(float(region["width"]) * dimensions["width"], 2),
                    "height": round(float(region["height"]) * dimensions["height"], 2),
                },
                "referenceImageId": comparison.get("referenceImageId"),
                "referenceVersionId": comparison.get("referenceVersionId"),
            })

    return {
        "imageDimensions": dimensions,
        "ocr": {
            "status": "FAILED" if ocr_error else "COMPLETED" if ocr_regions else "NOT_DETECTED",
            "regions": ocr_regions,
            "fieldComparisons": field_comparisons,
            "message": ocr_error,
            "interpretation": (
                "Missing or unreadable packaging text is not proof of counterfeiting."
            ),
        },
        "barcode": {
            "status": barcode_status,
            "detections": _scale_detection_regions(
                barcode_detections, processed_shape, dimensions
            ),
            "catalogueMatch": (
                "UNAVAILABLE" if barcode_error and not barcode_detections
                else "NOT_AVAILABLE" if not expected_available
                else "NOT_DETECTED" if not barcode_detections
                else "MATCHED" if any(
                    item.get("catalogueMatch") == "MATCHED"
                    for item in barcode_detections
                )
                else "MISMATCHED"
            ),
            "expectedValue": expected_barcode,
            "message": barcode_error or barcode_evidence.get("note"),
        },
        "logo": {
            "status": logo_status,
            "detections": [logo_detection] if logo_detection else [],
            "reason": logo_reason,
            "referenceVersionId": logo_comparison.get("referenceVersionId"),
        },
        "packaging": {
            "status": "COMPARED" if packaging_status == "COMPARABLE" else packaging_status,
            "referenceVersionId": (
                packaging_comparison.get("referenceVersionId")
                or identified.get("productVersionId")
            ),
            "referenceImageId": packaging_comparison.get("bestReferenceImageId"),
            "similarity": packaging_comparison.get("structuralSimilarity"),
            "metricName": packaging_comparison.get("metricName", "SSIM"),
            "differenceRegions": packaging_regions,
            "reason": packaging_comparison.get("reason"),
        },
    }


@asynccontextmanager
async def lifespan(application: FastAPI):
    try:
        await asyncio.to_thread(clip_encoder.load_model)
    except ClipModelLoadError:
        logger.exception("CLIP is unavailable; OCR and barcode extraction remain enabled.")
    yield


app = FastAPI(title="Fake Product Detection API", lifespan=lifespan)


@app.get("/")
def root():
    return {"message": "Fake Product Detection API is running"}


@app.get("/health")
def health():
    return {"status": "ok"}


@app.post("/reference-images/refresh")
def refresh_reference_embeddings():
    """Force regeneration of cached CLIP embeddings from Spring reference images."""
    try:
        return visual_matcher.refresh(force=True)
    except ReferenceServiceError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc

@app.post(
    "/analyze",
    response_model=AnalyzeResponse,
    response_model_exclude_unset=True,
)
async def analyze(image: UploadFile = File(...)):
    """Extract OCR text and identifier values from a product image."""
    # Check the declared content type before reading or inspecting the uploaded bytes.
    accepted_types = {"image/jpeg", "image/png", "image/webp"}
    if image.content_type not in accepted_types:
        raise HTTPException(
            status_code=400,
            detail="Unsupported file type. Please upload a JPEG, PNG or WebP image.",
        )

    # Read the upload into memory only; the image is never saved to disk.
    image_bytes = await image.read()
    if not image_bytes:
        raise HTTPException(status_code=400, detail="Uploaded file is empty.")

    # Verify that the declared image file contains readable image data.
    try:
        with Image.open(BytesIO(image_bytes)) as uploaded_image:
            uploaded_image.verify()
    except (UnidentifiedImageError, OSError, ValueError, SyntaxError):
        raise HTTPException(
            status_code=400,
            detail="Uploaded file is not a valid image.",
        )

    try:
        preprocessed, preprocessing = preprocess_image(image_bytes)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc))

    processing_errors = []

    ocr_error = None
    barcode_error = None
    try:
        ocr_result = extract_text(preprocessed)
        if isinstance(ocr_result, tuple):
            extracted_text, ocr_error = ocr_result
        else:
            ocr_error = getattr(ocr_result, "error", None)
            extracted_text = _format_ocr_regions(
                ocr_result,
                preprocessed.shape,
                preprocessing["originalDimensions"],
            )
        if ocr_error:
            processing_errors.append(ocr_error)
    except Exception as exc:
        extracted_text = []
        ocr_error = "OCR processing failed."
        processing_errors.append("OCR processing failed.")

    try:
        barcodes, qr_codes, detection_error = detect_barcodes(preprocessed)
        if detection_error:
            barcode_error = detection_error
            processing_errors.append(detection_error)
    except Exception:
        barcodes = []
        qr_codes = []
        barcode_error = "Barcode or QR processing failed."
        processing_errors.append("Barcode or QR processing failed.")
    if not barcode_error:
        barcodes = _scale_detection_regions(
            barcodes, preprocessed.shape, preprocessing["originalDimensions"]
        )
        qr_codes = _scale_detection_regions(
            qr_codes, preprocessed.shape, preprocessing["originalDimensions"]
        )

    try:
        rgb_image = cv2.cvtColor(preprocessed, cv2.COLOR_BGR2RGB)
        visual_matches, visual_errors = visual_matcher.match(
            Image.fromarray(rgb_image)
        )
        processing_errors.extend(visual_errors)
    except Exception:
        visual_matches = []
        visual_errors = ["CLIP visual matching failed."]
        processing_errors.append("CLIP visual matching failed.")

    try:
        visual_detection = visual_detection_engine.analyze(
            preprocessed,
            visual_matcher.cached_references(),
            visual_matches,
            extracted_text,
            barcodes,
            qr_codes,
            preprocessing,
            visual_errors,
        )
    except Exception:
        logger.exception("Visual counterfeit analysis could not be completed.")
        processing_errors.append("Visual counterfeit analysis could not be completed.")
        visual_detection = visual_detection_engine.unavailable(
            "Visual evidence comparison failed; no detection outcome is supported."
        )

    _assign_reference_categories(extracted_text, visual_detection)
    if extracted_text:
        brand = extracted_text[0]["text"]
        product = " ".join(region["text"] for region in extracted_text[1:3])
    else:
        brand = None
        product = None

    status = "NOT_IDENTIFIED"
    processing_status = "COMPLETED" if not processing_errors else "PARTIALLY_COMPLETED"
    visual_evidence = _build_visual_evidence(
        preprocessing["originalDimensions"],
        preprocessed.shape,
        extracted_text,
        ocr_error,
        barcodes,
        barcode_error,
        visual_detection,
    )

    return {
        "processingStatus": processing_status,
        "extractedText": extracted_text,
        "barcodes": barcodes,
        "qrCodes": qr_codes,
        "processingErrors": processing_errors,
        "preprocessing": preprocessing,
        "brand": brand,
        "product": product,
        "status": status,
        "candidates": [],
        "visualMatches": visual_matches,
        "visualDetection": visual_detection,
        "visualEvidence": visual_evidence,
    }
