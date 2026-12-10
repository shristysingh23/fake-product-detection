# Product reference dataset import

The importer reads the CSV and image ZIP in place; it does not extract or copy
the dataset into the repository. Install the existing ML-service dependencies
so Pillow is available.

## 1. Apply the additive schema migration

The project uses `spring.jpa.hibernate.ddl-auto=validate` and has no automatic
migration runner. Back up the development database, then apply the migration
once with a PostgreSQL client:

```powershell
$databaseUrl = if ($env:DB_URL) {
  $env:DB_URL -replace '^jdbc:', ''
} else {
  'postgresql://localhost:5432/fake_product_detection'
}
psql $databaseUrl -v ON_ERROR_STOP=1 -f backend/database/migrations/phase-3-product-reference-metadata.sql
```

The migration adds nullable metadata columns and unique indexes. It does not
delete products, versions, images, or stored image files, and it does not alter
their existing fields. Existing image rows receive `UNVERIFIED`; review them
before expecting them to appear in the ML reference inventory. See
[`REFERENCE_VERIFICATION.md`](./REFERENCE_VERIFICATION.md).

## 2. Validate the dataset

From `ml-service`, validate the files first. This is the default and makes no
backend requests or database changes:

```powershell
python scripts/import_product_dataset.py `
  --dataset-csv "D:\path\to\dataset.csv" `
  --images-zip "D:\path\to\product-images.zip"
```

The validator reports missing barcodes and image issues. It does not invent
barcode or regulatory values. Any validation error blocks the import.

## 3. Import missing records and images

Start Spring Boot with the migrated development database, then explicitly pass
`--import`:

```powershell
python scripts/import_product_dataset.py `
  --dataset-csv "D:\path\to\dataset.csv" `
  --images-zip "D:\path\to\product-images.zip" `
  --base-url "http://127.0.0.1:8080" `
  --import
```

The import uses Product, ProductVersion, and reference-image APIs. It uses
`product_id` as the product external ID, stable version codes, and image content
hashes for image source identifiers. Existing matching records are reused;
conflicting records stop the import rather than being overwritten. A failed
partial import can be rerun after resolving the reported issue.

Imported images are `PENDING_REVIEW`. Spring's
`GET /api/ml/reference-images` exposes only images explicitly marked
`VERIFIED` by a trusted reviewer. Therefore the imported dataset is not
available to CLIP until independently reviewed; after review, the existing
`POST /reference-images/refresh` endpoint refreshes embeddings.
