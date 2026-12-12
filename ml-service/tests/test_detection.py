import sys
from types import ModuleType

import numpy as np

from app.detection import _region, detect_barcodes


def test_barcode_polygon_normalizes_to_image_coordinates():
    result = _region(
        np.array([[20, 10], [120, 10], [120, 50], [20, 50]]),
        (100, 200, 3),
    )

    assert result["boundingBox"] == {
        "x": 20.0, "y": 10.0, "width": 100.0, "height": 40.0
    }
    assert result["normalizedBox"] == {
        "x": 0.1, "y": 0.1, "width": 0.5, "height": 0.4
    }
    assert result["polygon"][0] == [20.0, 10.0]


def test_barcode_decoder_does_not_import_unused_locations_module(monkeypatch):
    decoder = ModuleType("pyzbar.pyzbar")
    decoder.decode = lambda _image: []
    monkeypatch.setitem(sys.modules, "pyzbar.pyzbar", decoder)

    barcodes, qr_codes, error = detect_barcodes(np.zeros((40, 40, 3), dtype=np.uint8))

    assert barcodes == []
    assert qr_codes == []
    assert error is None
