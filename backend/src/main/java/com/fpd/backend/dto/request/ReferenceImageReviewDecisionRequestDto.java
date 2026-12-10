package com.fpd.backend.dto.request;

import jakarta.validation.constraints.NotNull;

public record ReferenceImageReviewDecisionRequestDto(@NotNull Decision decision) {

	public enum Decision {
		APPROVE, REJECT
	}
}
