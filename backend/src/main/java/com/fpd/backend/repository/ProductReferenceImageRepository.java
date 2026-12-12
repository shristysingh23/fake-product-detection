package com.fpd.backend.repository;

import java.util.List;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import com.fpd.backend.entity.ProductReferenceImage;
import com.fpd.backend.entity.ProductReferenceImage.VerificationStatus;

public interface ProductReferenceImageRepository extends JpaRepository<ProductReferenceImage, Long> {
	List<ProductReferenceImage> findByProductVersionIdOrderByIdAsc(Long productVersionId);
	@EntityGraph(attributePaths = {"productVersion", "productVersion.product"})
	List<ProductReferenceImage> findByVerificationStatusOrderByIdAsc(
			VerificationStatus verificationStatus);
	@EntityGraph(attributePaths = {"productVersion", "productVersion.product"})
	List<ProductReferenceImage> findAllByOrderByIdAsc();
	java.util.Optional<ProductReferenceImage> findBySourceIdentifier(String sourceIdentifier);
	long countByProductVersionId(Long productVersionId);
}
