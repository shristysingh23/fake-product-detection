package com.fpd.backend.dto.response;

import java.time.Instant;

import com.fpd.backend.entity.ProductReferenceImage.ImageType;
import com.fpd.backend.entity.ProductReferenceImage.VerificationStatus;

public record ReferenceImageReviewResponseDto(
		Long imageId,
		Long productId,
		String externalId,
		String brand,
		String productName,
		Long productVersionId,
		String versionName,
		String versionCode,
		ImageType imageType,
		String viewType,
		VerificationStatus verificationStatus,
		String provenance,
		Instant createdAt,
		Instant verifiedAt,
		String verifiedBy,
		Instant reviewedAt,
		String reviewedBy,
		String contentUrl) {
}
