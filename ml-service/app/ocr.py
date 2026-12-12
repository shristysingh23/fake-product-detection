from __future__ import annotations

from dataclasses import dataclass, field
import logging
import threading
from typing import Any

import numpy as np


DEFAULT_MIN_CONFIDENCE = 0.5
OcrEngine = Any
logger = logging.getLogger(__name__)
_ocr_lock = threading.Lock()
_paddle_reader = None
_easy_reader = None
_ocr_load_error: str | None = None


@dataclass
class TextRegion:
    text: str
    confidence: float
    box: list[list[float]] = field(default_factory=list)


@dataclass
class OcrResult:
    lines: list[TextRegion]
    error: str | None = None

    @property
    def texts(self) -> list[str]:
        return [line.text for line in self.lines]

    @property
    def full_text(self) -> str:
        return "\n".join(self.texts)


def _get_paddle_reader():
    global _paddle_reader, _ocr_load_error
    if _paddle_reader is None:
        try:
            from paddleocr import PaddleOCR
            _paddle_reader = PaddleOCR(use_angle_cls=True, lang="en", show_log=False)
        except Exception as exc:
            logger.info("PaddleOCR could not be loaded: %s", exc)
            _ocr_load_error = str(exc)
            _paddle_reader = False
    return _paddle_reader


def _get_easy_reader():
    global _easy_reader, _ocr_load_error
    if _easy_reader is None:
        try:
            import easyocr
            _easy_reader = easyocr.Reader(["en"], gpu=False)
        except Exception as exc:
            logger.exception("EasyOCR could not be initialized.")
            _ocr_load_error = str(exc)
            _easy_reader = False
    return _easy_reader


def get_ocr_engine():
    paddle = _get_paddle_reader()
    return paddle if paddle else _get_easy_reader()


def _as_points(raw_box: Any) -> list[list[float]]:
    try:
        points = np.asarray(raw_box, dtype=float).reshape(-1, 2)
    except (TypeError, ValueError):
        return []
    if len(points) < 4 or not np.isfinite(points).all():
        return []
    return [[float(x), float(y)] for x, y in points]


def _walk_paddle_result(raw: Any):
    if raw is None:
        return
    if isinstance(raw, dict):
        if "res" in raw:
            yield from _walk_paddle_result(raw["res"])
            return
        texts = raw.get("rec_texts")
        if isinstance(texts, (list, tuple)):
            scores = raw.get("rec_scores")
            boxes = raw.get("rec_polys")
            if boxes is None:
                boxes = raw.get("dt_polys")
            scores = list(scores) if scores is not None else []
            boxes = list(boxes) if boxes is not None else []
            for index, text in enumerate(texts):
                score = scores[index] if index < len(scores) else 0.0
                box = boxes[index] if index < len(boxes) else []
                yield text, score, box
            return
        return
    if isinstance(raw, (list, tuple)):
        if (
            len(raw) >= 2
            and isinstance(raw[1], (list, tuple))
            and len(raw[1]) >= 2
            and isinstance(raw[1][0], (str, bytes))
        ):
            yield raw[1][0], raw[1][1], raw[0]
            return
        for item in raw:
            yield from _walk_paddle_result(item)


def parse_paddle_output(raw: Any, min_confidence: float = DEFAULT_MIN_CONFIDENCE) -> OcrResult:
    lines: list[TextRegion] = []
    for text, confidence, raw_box in _walk_paddle_result(raw):
        normalized_text = " ".join(str(text).split())
        if not normalized_text:
            continue
        try:
            score = float(confidence)
        except (TypeError, ValueError):
            score = 0.0
        if not np.isfinite(score):
            score = 0.0
        score = min(1.0, max(0.0, score))
        if score < min_confidence:
            continue
        lines.append(TextRegion(normalized_text, score, _as_points(raw_box)))
    return OcrResult(lines)


def _run_engine(engine: Any, image: np.ndarray) -> Any:
    predict = getattr(engine, "predict", None)
    if callable(predict):
        return predict(image)
    readtext = getattr(engine, "readtext", None)
    if callable(readtext):
        return readtext(image, detail=1)
    ocr = getattr(engine, "ocr", None)
    if callable(ocr):
        return ocr(image, cls=True)
    raise TypeError("OCR engine does not expose a supported inference method.")


def _parse_easy_output(raw: Any, min_confidence: float) -> OcrResult:
    lines = []
    for item in raw or []:
        if not isinstance(item, (list, tuple)) or len(item) < 3:
            continue
        text, confidence, box = item[1], item[2], item[0]
        parsed = parse_paddle_output([[box, (text, confidence)]], min_confidence)
        lines.extend(parsed.lines)
    return OcrResult(lines)


def extract_text(
    image: np.ndarray,
    engine: OcrEngine | None = None,
    min_confidence: float = DEFAULT_MIN_CONFIDENCE,
) -> OcrResult:
    if not isinstance(image, np.ndarray):
        raise TypeError("image must be a NumPy array.")
    if image.ndim != 3 or image.shape[0] == 0 or image.shape[1] == 0:
        raise ValueError("image must be a non-empty color image.")

    with _ocr_lock:
        selected_engine = engine if engine is not None else get_ocr_engine()
        if not selected_engine:
            return OcrResult(
                [],
                "OCR engine unavailable. Install EasyOCR or PaddleOCR and confirm "
                f"the OCR model can initialize. {_ocr_load_error or ''}".strip(),
            )
        try:
            raw = _run_engine(selected_engine, image)
            if callable(getattr(selected_engine, "readtext", None)):
                return _parse_easy_output(raw, min_confidence)
            return parse_paddle_output(raw, min_confidence)
        except Exception as exc:
            if engine is not None:
                raise
            easy_reader = _get_easy_reader()
            if easy_reader and easy_reader is not selected_engine:
                try:
                    return _parse_easy_output(
                        _run_engine(easy_reader, image), min_confidence
                    )
                except Exception as fallback_exc:
                    return OcrResult([], f"OCR processing failed: {fallback_exc}")
            return OcrResult([], f"OCR processing failed: {exc}")


def ocr_result_to_dict(result: OcrResult) -> dict:
    return {
        "lines": [
            {"text": line.text, "confidence": line.confidence, "box": line.box}
            for line in result.lines
        ],
        "full_text": result.full_text,
    }
