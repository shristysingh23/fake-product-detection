ALTER TABLE product_reference_images
	ADD COLUMN IF NOT EXISTS reviewed_at TIMESTAMPTZ;

ALTER TABLE product_reference_images
	ADD COLUMN IF NOT EXISTS reviewed_by VARCHAR(200);
