"""Validate and import a product-reference CSV and its image ZIP through Spring APIs."""

from __future__ import annotations

import argparse
import csv
from dataclasses import dataclass, field
import hashlib
import io
import json
from pathlib import Path, PurePosixPath
import re
import sys
from typing import Any
from urllib.error import HTTPError, URLError
from urllib.parse import quote
from urllib.request import Request, urlopen
import uuid
import zipfile

from PIL import Image, UnidentifiedImageError


REQUIRED_COLUMNS = {
    "product_id",
    "brand",
    "product_name",
    "category",
    "subcategory",
    "manufacturer_or_marketer",
    "net_weight",
    "barcode",
    "fssai_license_number",
    "market",
    "packaging_version",
    "front_image",
    "back_image",
    "image_provenance",
    "verification_status",
    "notes",
}
IMAGE_FORMATS = {
    "JPEG": "image/jpeg",
    "PNG": "image/png",
    "WEBP": "image/webp",
}
MAX_IMAGE_SIZE = 10 * 1024 * 1024


@dataclass
class ValidationReport:
    rows: list[dict[str, str]] = field(default_factory=list)
    errors: list[str] = field(default_factory=list)
    warnings: list[str] = field(default_factory=list)
    image_count: int = 0

    @property
    def valid(self) -> bool:
        return not self.errors


class ImportFailure(RuntimeError):
    pass


class BackendError(ImportFailure):
    def __init__(self, message: str, status_code: int | None = None):
        super().__init__(message)
        self.status_code = status_code


def _clean(value: str | None) -> str:
    return (value or "").strip()


def _relative_archive_path(value: str, row_number: int, field_name: str,
                           report: ValidationReport) -> str | None:
    normalized = _clean(value)
    path = PurePosixPath(normalized)
    if (not normalized or "\\" in normalized or path.is_absolute() or not path.parts
            or any(part in {"", ".", ".."} for part in path.parts)):
        report.errors.append(
            f"Row {row_number}: {field_name} is not a safe relative ZIP path: {normalized!r}."
        )
        return None
    return path.as_posix()


def validate_dataset(csv_path: Path, archive_path: Path) -> ValidationReport:
    report = ValidationReport()
    try:
        with csv_path.open("r", encoding="utf-8-sig", newline="") as stream:
            reader = csv.DictReader(stream)
            headers = reader.fieldnames or []
            if len(headers) != len(set(headers)):
                report.errors.append("CSV contains duplicate column names.")
            missing_headers = sorted(REQUIRED_COLUMNS - set(headers))
            if missing_headers:
                report.errors.append(
                    "CSV is missing required columns: " + ", ".join(missing_headers)
                )
                return report
            report.rows = [
                {key: _clean(value) for key, value in row.items() if key is not None}
                for row in reader
            ]
    except (OSError, UnicodeError, csv.Error) as exc:
        report.errors.append(f"Could not read CSV: {exc}")
        return report

    if not report.rows:
        report.errors.append("CSV contains no product records.")
        return report

    product_ids: dict[str, tuple[int, dict[str, str]]] = {}
    exact_rows: dict[tuple[tuple[str, str], ...], int] = {}
    product_names: dict[tuple[str, str], set[str]] = {}
    image_owners: dict[str, tuple[int, str]] = {}
    for row_number, row in enumerate(report.rows, start=2):
        product_id = row.get("product_id", "")
        for field_name in ("product_id", "brand", "product_name", "category",
                           "packaging_version", "image_provenance", "verification_status"):
            if not row.get(field_name):
                report.errors.append(f"Row {row_number}: {field_name} is required.")
        if product_id:
            if product_id in product_ids:
                previous_row_number, previous_row = product_ids[product_id]
                conflicting_fields = sorted(
                    key for key in REQUIRED_COLUMNS
                    if previous_row.get(key, "") != row.get(key, "")
                )
                report.errors.append(
                    f"Rows {previous_row_number} and {row_number}: duplicate product_id "
                    f"{product_id!r}; conflicting fields: "
                    f"{', '.join(conflicting_fields) if conflicting_fields else 'none'}."
                )
            else:
                product_ids[product_id] = (row_number, row)

        canonical = tuple(sorted(row.items()))
        if canonical in exact_rows:
            report.errors.append(
                f"Rows {exact_rows[canonical]} and {row_number}: duplicate records."
            )
        else:
            exact_rows[canonical] = row_number

        product_key = (_clean(row.get("brand")).casefold(),
                       _clean(row.get("product_name")).casefold())
        if all(product_key):
            product_names.setdefault(product_key, set()).add(product_id)

        length_limits = {
            "product_id": 120,
            "brand": 120,
            "product_name": 200,
            "category": 100,
            "subcategory": 100,
            "manufacturer_or_marketer": 500,
            "net_weight": 100,
            "barcode": 64,
            "fssai_license_number": 500,
            "market": 100,
            "packaging_version": 200,
            "notes": 5000,
            "image_provenance": 3900,
        }
        for field_name, limit in length_limits.items():
            if len(row.get(field_name, "")) > limit:
                report.errors.append(
                    f"Row {row_number}: {field_name} exceeds {limit} characters."
                )

        if not row.get("barcode"):
            report.warnings.append(
                f"Row {row_number} ({product_id}): barcode is missing; it will remain unset."
            )

        for image_field in ("front_image", "back_image"):
            archive_name = _relative_archive_path(
                row.get(image_field, ""), row_number, image_field, report
            )
            if archive_name is None:
                continue
            previous = image_owners.get(archive_name)
            if previous:
                report.errors.append(
                    f"Rows {previous[0]} ({previous[1]}) and {row_number} reuse image path {archive_name!r}."
                )
            else:
                image_owners[archive_name] = (row_number, product_id)

    for (brand, product_name), ids in product_names.items():
        if len(ids) > 1:
            report.warnings.append(
                f"Possible duplicate product identity {brand!r} / {product_name!r} "
                f"uses product IDs: {', '.join(sorted(ids))}."
            )

    try:
        with zipfile.ZipFile(archive_path) as archive:
            entries = [item for item in archive.infolist() if not item.is_dir()]
            names = [item.filename for item in entries]
            if len(names) != len(set(names)):
                report.errors.append("ZIP contains duplicate file paths.")
            by_name = {item.filename: item for item in entries}
            embedded_csv = by_name.get("dataset.csv")
            if embedded_csv is not None:
                try:
                    external_bytes = csv_path.read_bytes()
                    if archive.read(embedded_csv) != external_bytes:
                        report.warnings.append(
                            "External CSV differs from the archive's dataset.csv; "
                            "the supplied external CSV will be used."
                        )
                except OSError as exc:
                    report.errors.append(f"Could not compare CSV with ZIP: {exc}")

            for archive_name, (row_number, product_id) in image_owners.items():
                info = by_name.get(archive_name)
                if info is None:
                    report.errors.append(
                        f"Row {row_number} ({product_id}): image {archive_name!r} is missing from ZIP."
                    )
                    continue
                if info.file_size > MAX_IMAGE_SIZE:
                    report.errors.append(
                        f"Row {row_number} ({product_id}): image {archive_name!r} "
                        "exceeds the backend's 10 MB limit."
                    )
                    continue
                try:
                    image_bytes = archive.read(info)
                    with Image.open(io.BytesIO(image_bytes)) as image:
                        image_format = image.format
                        image_size = image.size
                        image.verify()
                    with Image.open(io.BytesIO(image_bytes)) as image:
                        image.load()
                    if image_format not in IMAGE_FORMATS:
                        report.errors.append(
                            f"Row {row_number} ({product_id}): unsupported image format "
                            f"{image_format!r} for {archive_name!r}."
                        )
                    elif image_size[0] < 1 or image_size[1] < 1:
                        report.errors.append(
                            f"Row {row_number} ({product_id}): image {archive_name!r} is empty."
                        )
                    else:
                        report.image_count += 1
                except (OSError, ValueError, UnidentifiedImageError, zipfile.BadZipFile) as exc:
                    report.errors.append(
                        f"Row {row_number} ({product_id}): image {archive_name!r} "
                        f"is unreadable ({exc})."
                    )
            unreferenced = sorted(set(names) - set(image_owners) - {"dataset.csv"})
            if unreferenced:
                report.warnings.append(
                    "ZIP has unreferenced files: " + ", ".join(unreferenced)
                )
    except (OSError, zipfile.BadZipFile) as exc:
        report.errors.append(f"Could not read image ZIP: {exc}")

    return report


def stable_version_code(product_id: str, packaging_version: str) -> str:
    key = f"{product_id}:{packaging_version}"
    version_digest = hashlib.sha256(key.encode("utf-8")).hexdigest()[:16]
    return f"dataset-{version_digest}"


def stable_image_source_id(product_id: str, image_type: str, image_bytes: bytes) -> str:
    digest = hashlib.sha256(image_bytes).hexdigest()[:32]
    return f"dataset:{product_id}:{image_type}:{digest}"


class SpringApiClient:
    def __init__(self, base_url: str, timeout: float = 30.0):
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout

    def get(self, path: str) -> Any:
        return self._request("GET", path)

    def get_optional(self, path: str) -> Any | None:
        try:
            return self.get(path)
        except BackendError as exc:
            if exc.status_code == 404:
                return None
            raise

    def post_json(self, path: str, body: dict[str, Any]) -> Any:
        return self._request(
            "POST", path,
            body=json.dumps(body).encode("utf-8"),
            headers={"Content-Type": "application/json"},
        )

    def upload_image(self, path: str, fields: dict[str, str], filename: str,
                     content_type: str, content: bytes) -> Any:
        boundary = uuid.uuid4().hex
        parts: list[bytes] = []
        for name, value in fields.items():
            parts.extend([
                f"--{boundary}\r\n".encode(),
                f'Content-Disposition: form-data; name="{name}"\r\n\r\n'.encode(),
                value.encode("utf-8"),
                b"\r\n",
            ])
        safe_filename = re.sub(
            r"[^A-Za-z0-9._-]", "_", PurePosixPath(filename).name
        ) or "image"
        parts.extend([
            f"--{boundary}\r\n".encode(),
            f'Content-Disposition: form-data; name="image"; filename="{safe_filename}"\r\n'.encode(),
            f"Content-Type: {content_type}\r\n\r\n".encode(),
            content,
            b"\r\n",
            f"--{boundary}--\r\n".encode(),
        ])
        return self._request(
            "POST", path, body=b"".join(parts),
            headers={"Content-Type": f"multipart/form-data; boundary={boundary}"},
        )

    def _request(self, method: str, path: str, body: bytes | None = None,
                 headers: dict[str, str] | None = None) -> Any:
        request = Request(
            self.base_url + path,
            data=body,
            headers=headers or {},
            method=method,
        )
        try:
            with urlopen(request, timeout=self.timeout) as response:
                data = response.read()
        except HTTPError as exc:
            detail = exc.read().decode("utf-8", errors="replace")
            raise BackendError(
                f"Spring API returned HTTP {exc.code} for {method} {path}: {detail}",
                status_code=exc.code,
            ) from exc
        except (URLError, TimeoutError, OSError) as exc:
            raise BackendError(f"Spring API request failed for {method} {path}: {exc}") from exc
        if not data:
            return None
        try:
            return json.loads(data)
        except json.JSONDecodeError as exc:
            raise BackendError(f"Spring API returned invalid JSON for {method} {path}.") from exc


def _nullable(value: str) -> str | None:
    return value if value else None


def _required_match(existing: dict[str, Any], expected: dict[str, Any],
                    kind: str, external_id: str) -> None:
    mismatches = [
        key for key, value in expected.items()
        if existing.get(key) != value
    ]
    if mismatches:
        raise ImportFailure(
            f"Existing {kind} for product_id {external_id!r} differs in "
            f"{', '.join(mismatches)}; refusing to overwrite it."
        )


def _ensure_brand(client: SpringApiClient, name: str) -> dict[str, Any]:
    brands = client.get("/api/brands")
    existing = next(
        (brand for brand in brands if _clean(brand.get("name")).casefold() == name.casefold()),
        None,
    )
    if existing is not None:
        return existing
    return client.post_json("/api/brands", {
        "name": name,
        "description": None,
        "officialWebsite": None,
        "country": None,
    })


def _ensure_product(client: SpringApiClient, row: dict[str, str],
                    brand_id: int) -> tuple[dict[str, Any], bool]:
    external_id = row["product_id"]
    path = f"/api/products/by-external-id/{quote(external_id, safe='')}"
    expected = {
        "externalId": external_id,
        "brand": row["brand"],
        "brandId": brand_id,
        "productName": row["product_name"],
        "category": row["category"],
        "subcategory": _nullable(row.get("subcategory", "")),
        "barcode": _nullable(row.get("barcode", "")),
    }
    existing = client.get_optional(path)
    if existing is not None:
        _required_match(existing, expected, "product", external_id)
        return existing, False
    product = client.post_json("/api/products", {
        **expected,
        "expectedText": None,
        "brandId": brand_id,
    })
    return product, True


def _ensure_version(client: SpringApiClient, product: dict[str, Any],
                    row: dict[str, str]) -> tuple[dict[str, Any], bool]:
    external_id = row["product_id"]
    version_name = row["packaging_version"]
    version_code = stable_version_code(external_id, version_name)
    expected = {
        "versionName": version_name,
        "versionCode": version_code,
        "description": _nullable(row.get("notes", "")),
        "manufacturerOrMarketer": _nullable(row.get("manufacturer_or_marketer", "")),
        "netWeight": _nullable(row.get("net_weight", "")),
        "fssaiLicenseNumber": _nullable(row.get("fssai_license_number", "")),
        "market": _nullable(row.get("market", "")),
    }
    versions = client.get(f"/api/products/{product['id']}/versions")
    existing = next(
        (version for version in versions if version.get("versionCode") == version_code),
        None,
    )
    if existing is not None:
        _required_match(existing, expected, "product version", external_id)
        return existing, False
    version = client.post_json(
        f"/api/products/{product['id']}/versions",
        {
            **expected,
            "releaseDate": None,
            "packagingDetails": None,
            "active": True,
        },
    )
    return version, True


def _ensure_image(client: SpringApiClient, archive: zipfile.ZipFile,
                  version: dict[str, Any], row: dict[str, str],
                  image_type: str, image_path: str) -> bool:
    existing_images = client.get(f"/api/versions/{version['id']}/images")
    image_bytes = archive.read(image_path)
    source_id = stable_image_source_id(row["product_id"], image_type, image_bytes)
    existing = next(
        (image for image in existing_images
         if image.get("sourceIdentifier") == source_id),
        None,
    )
    if existing is not None:
        if existing.get("imageType") != image_type:
            raise ImportFailure(
                f"Existing source identifier {source_id!r} has a different image type."
            )
        return False

    with Image.open(io.BytesIO(image_bytes)) as image:
        content_type = IMAGE_FORMATS[image.format]
    client.upload_image(
        f"/api/versions/{version['id']}/images",
        {
            "imageType": image_type,
            "viewType": image_type.lower(),
            "provenance": (
                f"{row['image_provenance']} (archive path={image_path}) "
                f"(CSV verification_status={row['verification_status']})"
            ),
            "sourceIdentifier": source_id,
            "verificationStatus": "PENDING_REVIEW",
        },
        Path(image_path).name,
        content_type,
        image_bytes,
    )
    return True


def import_dataset(report: ValidationReport, archive_path: Path,
                   client: SpringApiClient) -> dict[str, int]:
    if not report.valid:
        raise ImportFailure("Import refused because dataset validation has errors.")
    counts = {
        "products_created": 0,
        "versions_created": 0,
        "images_created": 0,
        "products_existing": 0,
        "versions_existing": 0,
        "images_existing": 0,
    }
    brands: dict[str, dict[str, Any]] = {}
    with zipfile.ZipFile(archive_path) as archive:
        for index, row in enumerate(report.rows, start=1):
            brand_key = row["brand"].casefold()
            if brand_key not in brands:
                brands[brand_key] = _ensure_brand(client, row["brand"])
            product, created = _ensure_product(client, row, brands[brand_key]["id"])
            counts["products_created" if created else "products_existing"] += 1
            version, created = _ensure_version(client, product, row)
            counts["versions_created" if created else "versions_existing"] += 1
            for image_type, field_name in (
                ("FRONT", "front_image"),
                ("BACK", "back_image"),
            ):
                created = _ensure_image(
                    client, archive, version, row, image_type, row[field_name]
                )
                counts["images_created" if created else "images_existing"] += 1
            print(f"Processed {index}/{len(report.rows)}: {row['product_id']}")
    return counts


def _print_report(report: ValidationReport) -> None:
    print(f"Products in CSV: {len(report.rows)}")
    print(f"Referenced images validated: {report.image_count}")
    print(f"Validation: {'PASS' if report.valid else 'FAIL'}")
    for row in report.rows:
        barcode_state = row.get("barcode") or "missing (left unset)"
        print(
            f"  {row.get('product_id')}: {row.get('brand')} / "
            f"{row.get('product_name')} | barcode: {barcode_state} | "
            f"front: {row.get('front_image')} | back: {row.get('back_image')} | "
            "will import as PENDING_REVIEW"
        )
    for warning in report.warnings:
        print(f"WARNING: {warning}")
    for error in report.errors:
        print(f"ERROR: {error}")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dataset-csv", required=True, type=Path)
    parser.add_argument("--images-zip", required=True, type=Path)
    parser.add_argument("--base-url", default="http://127.0.0.1:8080")
    parser.add_argument("--import", dest="run_import", action="store_true",
                        help="Write valid records through the Spring Boot APIs.")
    parser.add_argument("--timeout", type=float, default=30.0)
    args = parser.parse_args(argv)

    report = validate_dataset(args.dataset_csv, args.images_zip)
    _print_report(report)
    if not report.valid:
        return 2
    if not args.run_import:
        print("Validation only; pass --import to create missing database records.")
        return 0

    try:
        counts = import_dataset(
            report, args.images_zip, SpringApiClient(args.base_url, args.timeout)
        )
    except (BackendError, ImportFailure) as exc:
        print(f"IMPORT FAILED: {exc}", file=sys.stderr)
        print("The import is resumable: rerun the same command after resolving the error.",
              file=sys.stderr)
        return 1
    print("Import complete:")
    for key, value in counts.items():
        print(f"  {key}: {value}")
    print("Imported images remain PENDING_REVIEW and are not sent to CLIP.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
