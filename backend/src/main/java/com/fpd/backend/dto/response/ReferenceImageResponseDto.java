package com.fpd.backend.dto.response;

import java.time.Instant;

import com.fpd.backend.entity.ProductReferenceImage.ImageType;
import com.fpd.backend.entity.ProductReferenceImage.VerificationStatus;

public record ReferenceImageResponseDto(
		Long id, Long productVersionId, String imageUrl, String storageKey,
		ImageType imageType, String viewType, String originalFilename,
		String contentType, long fileSize, Instant createdAt,
		String provenance, String sourceIdentifier, VerificationStatus verificationStatus,
		Instant verifiedAt, String verifiedBy, Instant reviewedAt, String reviewedBy) {

	public ReferenceImageResponseDto(Long id, Long productVersionId, String imageUrl,
			String storageKey, ImageType imageType, String viewType, String originalFilename,
			String contentType, long fileSize, Instant createdAt) {
		this(id, productVersionId, imageUrl, storageKey, imageType, viewType,
				originalFilename, contentType, fileSize, createdAt, null, null,
				VerificationStatus.UNVERIFIED, null, null, null, null);
	}
}
