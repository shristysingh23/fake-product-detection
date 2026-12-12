package com.fpd.backend.dto.response;

import java.util.List;
import java.util.Map;

import io.swagger.v3.oas.annotations.media.Schema;

public record AnalyzeResponseDto(
		@Schema(example = "MAGGI") String brand,
		@Schema(example = "2-Minute Noodles") String product,
		@Schema(example = "NOT_IDENTIFIED",
				description = "Product identification outcome only; it is not an authenticity assessment")
		String status,
		@Schema(example = "COMPLETED") String processingStatus,
		List<TextRegionDto> extractedText,
		List<BarcodeDto> barcodes,
		List<BarcodeDto> qrCodes,
		List<String> processingErrors,
		List<ProductCandidateDto> candidates,
		Object preprocessing,
		List<VisualMatchDto> visualMatches,
		@Schema(description = "Preliminary explainable visual assessment; not an authenticity certificate",
				example = "{\"outcome\":\"INCONCLUSIVE\",\"calibrationStatus\":\"NOT_CALIBRATED\"}")
		Map<String, Object> visualDetection,
		Map<String, Object> visualEvidence) {

	public AnalyzeResponseDto(String brand, String product, String status) {
		this(brand, product, status, "COMPLETED", List.of(), List.of(), List.of(),
				List.of(), List.of(), null, List.of(), null, null);
	}

	public AnalyzeResponseDto(String brand, String product, String status,
			String processingStatus, List<TextRegionDto> extractedText,
			List<BarcodeDto> barcodes, List<BarcodeDto> qrCodes,
			List<String> processingErrors, List<ProductCandidateDto> candidates,
			Object preprocessing, List<VisualMatchDto> visualMatches) {
		this(brand, product, status, processingStatus, extractedText, barcodes,
				qrCodes, processingErrors, candidates, preprocessing, visualMatches, null, null);
	}

	public AnalyzeResponseDto(String brand, String product, String status,
			String processingStatus, List<TextRegionDto> extractedText,
			List<BarcodeDto> barcodes, List<BarcodeDto> qrCodes,
			List<String> processingErrors, List<ProductCandidateDto> candidates,
			Object preprocessing, List<VisualMatchDto> visualMatches,
			Map<String, Object> visualDetection) {
		this(brand, product, status, processingStatus, extractedText, barcodes,
				qrCodes, processingErrors, candidates, preprocessing, visualMatches,
				visualDetection, null);
	}

	public AnalyzeResponseDto(String brand, String product, String status,
			String processingStatus, List<TextRegionDto> extractedText,
			List<BarcodeDto> barcodes, List<BarcodeDto> qrCodes,
			List<String> processingErrors, List<ProductCandidateDto> candidates,
			Object preprocessing) {
		this(brand, product, status, processingStatus, extractedText, barcodes,
				qrCodes, processingErrors, candidates, preprocessing, List.of(), null, null);
	}

	public record TextRegionDto(
			@Schema(example = "MAGGI") String text,
			@Schema(example = "0.98") Double confidence,
			Map<String, Object> boundingBox,
			Map<String, Object> normalizedBox,
			List<List<Double>> polygon,
			String category) {
		public TextRegionDto(String text, Double confidence) {
			this(text, confidence, null, null, List.of(), null);
		}
	}

	public record BarcodeDto(
			@Schema(example = "EAN13") String type,
			@Schema(example = "8901234567890") String value,
			Map<String, Object> boundingBox,
			Map<String, Object> normalizedBox,
			List<List<Double>> polygon) {
		public BarcodeDto(String type, String value) {
			this(type, value, null, null, List.of());
		}
	}
}
