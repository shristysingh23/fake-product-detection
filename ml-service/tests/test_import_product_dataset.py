import csv
from io import BytesIO
import zipfile

from PIL import Image

from scripts.import_product_dataset import (
    REQUIRED_COLUMNS,
    import_dataset,
    stable_image_source_id,
    validate_dataset,
)


def _write_image() -> bytes:
    output = BytesIO()
    Image.new("RGB", (4, 4), "red").save(output, format="WEBP")
    return output.getvalue()


def _create_dataset(tmp_path, rows):
    csv_path = tmp_path / "dataset.csv"
    image_paths = sorted({
        path
        for row in rows
        for path in (row["front_image"], row["back_image"])
    })
    with csv_path.open("w", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=sorted(REQUIRED_COLUMNS))
        writer.writeheader()
        writer.writerows(rows)
    zip_path = tmp_path / "images.zip"
    with zipfile.ZipFile(zip_path, "w") as archive:
        archive.writestr("dataset.csv", csv_path.read_bytes())
        for path in image_paths:
            archive.writestr(path, _write_image())
    return csv_path, zip_path


def _row(product_id="ITEM_001"):
    return {
        "product_id": product_id,
        "brand": "Acme",
        "product_name": "Example Product",
        "category": "Food",
        "subcategory": "Dry Goods",
        "manufacturer_or_marketer": "Acme Foods",
        "net_weight": "1 kg",
        "barcode": "",
        "fssai_license_number": "",
        "market": "India",
        "packaging_version": "Green 1 kg pack",
        "front_image": f"food/{product_id}/front.webp",
        "back_image": f"food/{product_id}/back.webp",
        "image_provenance": "User-supplied; origin not confirmed.",
        "verification_status": "provisional_pending_independent_verification",
        "notes": "Do not interpret as an authenticity claim.",
    }


def test_validate_dataset_checks_files_and_warns_on_missing_barcode(tmp_path):
    csv_path, zip_path = _create_dataset(tmp_path, [_row()])

    report = validate_dataset(csv_path, zip_path)

    assert report.valid
    assert report.image_count == 2
    assert any("barcode is missing" in warning for warning in report.warnings)


def test_validate_dataset_rejects_missing_required_column(tmp_path):
    csv_path = tmp_path / "dataset.csv"
    csv_path.write_text("product_id,brand\nITEM_001,Acme\n", encoding="utf-8")
    zip_path = tmp_path / "images.zip"
    with zipfile.ZipFile(zip_path, "w"):
        pass

    report = validate_dataset(csv_path, zip_path)

    assert not report.valid
    assert any("missing required columns" in error for error in report.errors)


def test_validate_dataset_reports_duplicate_ids_missing_images_and_bad_paths(tmp_path):
    first = _row()
    second = _row()
    second["front_image"] = "../outside.webp"
    csv_path, zip_path = _create_dataset(tmp_path, [first, second])

    report = validate_dataset(csv_path, zip_path)

    assert not report.valid
    assert any("duplicate product_id" in error for error in report.errors)
    assert any("safe relative ZIP path" in error for error in report.errors)


def test_validate_dataset_reports_missing_zip_images_and_corrupt_image_bytes(tmp_path):
    row = _row()
    csv_path = tmp_path / "dataset.csv"
    with csv_path.open("w", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=sorted(REQUIRED_COLUMNS))
        writer.writeheader()
        writer.writerow(row)
    zip_path = tmp_path / "images.zip"
    with zipfile.ZipFile(zip_path, "w") as archive:
        archive.writestr("dataset.csv", csv_path.read_bytes())
        archive.writestr(row["front_image"], b"not an image")

    report = validate_dataset(csv_path, zip_path)

    assert not report.valid
    assert any("missing from ZIP" in error for error in report.errors)
    assert any("is unreadable" in error for error in report.errors)


class _MemoryClient:
    def __init__(self):
        self.brands = []
        self.products = {}
        self.versions = {}
        self.images = {}
        self.next_id = 1
        self.uploaded_statuses = []

    def get(self, path):
        if path == "/api/brands":
            return self.brands
        if path.endswith("/versions"):
            product_id = int(path.split("/")[3])
            return self.versions.get(product_id, [])
        if path.endswith("/images"):
            version_id = int(path.split("/")[3])
            return self.images.get(version_id, [])
        raise AssertionError(f"Unexpected GET path: {path}")

    def get_optional(self, path):
        external_id = path.rsplit("/", 1)[1]
        return self.products.get(external_id)

    def post_json(self, path, body):
        if path == "/api/brands":
            brand = {"id": self.next_id, **body}
            self.next_id += 1
            self.brands.append(brand)
            return brand
        if path == "/api/products":
            product = {"id": self.next_id, **body}
            self.next_id += 1
            self.products[product["externalId"]] = product
            return product
        if path.endswith("/versions"):
            product_id = int(path.split("/")[3])
            version = {"id": self.next_id, "productId": product_id, **body}
            self.next_id += 1
            self.versions.setdefault(product_id, []).append(version)
            return version
        raise AssertionError(f"Unexpected POST path: {path}")

    def upload_image(self, path, fields, filename, content_type, content):
        version_id = int(path.split("/")[3])
        image = {
            "id": self.next_id,
            "imageType": fields["imageType"],
            "sourceIdentifier": fields["sourceIdentifier"],
            "provenance": fields["provenance"],
            "verificationStatus": fields["verificationStatus"],
            "filename": filename,
            "contentType": content_type,
            "content": content,
        }
        self.next_id += 1
        self.images.setdefault(version_id, []).append(image)
        self.uploaded_statuses.append(fields["verificationStatus"])
        return image


def test_import_is_repeatable_and_does_not_duplicate_images(tmp_path):
    csv_path, zip_path = _create_dataset(tmp_path, [_row()])
    report = validate_dataset(csv_path, zip_path)
    client = _MemoryClient()

    first = import_dataset(report, zip_path, client)
    second = import_dataset(report, zip_path, client)

    assert first["products_created"] == 1
    assert first["versions_created"] == 1
    assert first["images_created"] == 2
    assert second["products_existing"] == 1
    assert second["versions_existing"] == 1
    assert second["images_existing"] == 2
    assert len(client.products) == 1
    assert sum(map(len, client.images.values())) == 2
    assert client.uploaded_statuses == ["PENDING_REVIEW", "PENDING_REVIEW"]


def test_image_source_identifier_is_stable_and_view_specific():
    image = _write_image()

    assert stable_image_source_id("ITEM_001", "FRONT", image) != \
        stable_image_source_id("ITEM_001", "BACK", image)
    assert stable_image_source_id("ITEM_001", "FRONT", image) != \
        stable_image_source_id("ITEM_001", "FRONT", image + b"different")
