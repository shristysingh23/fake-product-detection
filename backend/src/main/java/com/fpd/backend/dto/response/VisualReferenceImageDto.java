package com.fpd.backend.dto.response;

public record VisualReferenceImageDto(
		Long referenceImageId,
		Long productId,
		String brand,
		String productName,
		String expectedText,
		String barcode,
		String imageType,
		String contentType,
		long fileSize,
		long lastModifiedNanos,
		boolean available,
		Long productVersionId,
		String versionName,
		String versionCode,
		String manufacturerOrMarketer,
		String netWeight) {

	public VisualReferenceImageDto(Long referenceImageId, Long productId, String brand,
			String productName, String expectedText, String barcode, String imageType,
			String contentType, long fileSize, long lastModifiedNanos, boolean available) {
		this(referenceImageId, productId, brand, productName, expectedText, barcode,
				imageType, contentType, fileSize, lastModifiedNanos, available,
				null, null, null, null, null);
	}
}
