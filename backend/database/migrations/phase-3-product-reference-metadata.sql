BEGIN;

ALTER TABLE products
    ADD COLUMN IF NOT EXISTS external_id VARCHAR(120),
    ADD COLUMN IF NOT EXISTS subcategory VARCHAR(100);

CREATE UNIQUE INDEX IF NOT EXISTS uk_products_external_id
    ON products(external_id);

ALTER TABLE product_versions
    ADD COLUMN IF NOT EXISTS manufacturer_or_marketer VARCHAR(500),
    ADD COLUMN IF NOT EXISTS net_weight VARCHAR(100),
    ADD COLUMN IF NOT EXISTS fssai_license_number VARCHAR(500),
    ADD COLUMN IF NOT EXISTS market VARCHAR(100);

ALTER TABLE product_reference_images
    ADD COLUMN IF NOT EXISTS provenance TEXT,
    ADD COLUMN IF NOT EXISTS source_identifier VARCHAR(255),
    ADD COLUMN IF NOT EXISTS verification_status VARCHAR(20) NOT NULL DEFAULT 'UNVERIFIED',
    ADD COLUMN IF NOT EXISTS verified_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN IF NOT EXISTS verified_by VARCHAR(200);

CREATE UNIQUE INDEX IF NOT EXISTS uk_reference_images_source_identifier
    ON product_reference_images(source_identifier);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'ck_reference_image_verification_status'
          AND conrelid = 'public.product_reference_images'::regclass
    ) THEN
        ALTER TABLE product_reference_images
            ADD CONSTRAINT ck_reference_image_verification_status
            CHECK (verification_status IN ('UNVERIFIED', 'PENDING_REVIEW', 'VERIFIED', 'REJECTED'));
    END IF;
END $$;

COMMIT;
