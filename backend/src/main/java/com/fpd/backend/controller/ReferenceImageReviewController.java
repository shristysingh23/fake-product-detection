package com.fpd.backend.controller;

import java.security.Principal;
import java.util.List;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fpd.backend.dto.request.ReferenceImageReviewDecisionRequestDto;
import com.fpd.backend.dto.response.ReferenceImageReviewResponseDto;
import com.fpd.backend.dto.response.ReferenceImageResponseDto;
import com.fpd.backend.service.ReferenceImageService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/admin/reference-images")
@Validated
public class ReferenceImageReviewController {
	private final ReferenceImageService imageService;

	public ReferenceImageReviewController(ReferenceImageService imageService) {
		this.imageService = imageService;
	}

	@GetMapping
	public List<ReferenceImageReviewResponseDto> findForReview() {
		return imageService.findForReview();
	}

	@GetMapping("/csrf")
	public CsrfToken csrfToken(CsrfToken csrfToken) {
		return csrfToken;
	}

	@GetMapping("/{imageId}/content")
	public ResponseEntity<byte[]> readContent(@PathVariable Long imageId) {
		ReferenceImageResponseDto metadata = imageService.findById(imageId);
		byte[] content = imageService.readContent(imageId);
		return ResponseEntity.ok()
				.cacheControl(CacheControl.noStore())
				.contentType(MediaType.parseMediaType(metadata.contentType()))
				.header(HttpHeaders.CONTENT_LENGTH, Integer.toString(content.length))
				.body(content);
	}

	@PutMapping("/{imageId}/review")
	public ReferenceImageReviewResponseDto review(
			@PathVariable Long imageId,
			@Valid @RequestBody ReferenceImageReviewDecisionRequestDto request,
			Principal principal) {
		return imageService.review(imageId, request.decision(), principal.getName());
	}
}
