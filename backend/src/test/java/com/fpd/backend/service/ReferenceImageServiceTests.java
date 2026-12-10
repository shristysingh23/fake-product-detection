package com.fpd.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import com.fpd.backend.config.ReferenceStorageProperties;
import com.fpd.backend.entity.Product;
import com.fpd.backend.entity.ProductReferenceImage;
import com.fpd.backend.entity.ProductReferenceImage.VerificationStatus;
import com.fpd.backend.entity.ProductVersion;
import com.fpd.backend.exception.ImageValidationException;
import com.fpd.backend.exception.ReferenceNotFoundException;
import com.fpd.backend.exception.ReferenceReviewConflictException;
import com.fpd.backend.repository.ProductReferenceImageRepository;
import com.fpd.backend.repository.ProductVersionRepository;
import com.fpd.backend.storage.ReferenceImageStorage;

class ReferenceImageServiceTests {
	private ProductVersionRepository versionRepository;
	private ProductReferenceImageRepository imageRepository;
	private ReferenceImageStorage storage;
	private ReferenceImageService service;
	private ProductVersion version;

	@BeforeEach
	void setUp() {
		versionRepository = org.mockito.Mockito.mock(ProductVersionRepository.class);
		imageRepository = org.mockito.Mockito.mock(ProductReferenceImageRepository.class);
		storage = org.mockito.Mockito.mock(ReferenceImageStorage.class);
		ReferenceStorageProperties properties = new ReferenceStorageProperties();
		service = new ReferenceImageService(versionRepository, imageRepository,
				storage, properties, new ImageUploadValidator());
		Product product = new Product("Adidas", "Ultraboost", "Shoes", null, null);
		ReflectionTestUtils.setField(product, "id", 2L);
		version = new ProductVersion(product, "2025", "v2", null, null, null, true);
		ReflectionTestUtils.setField(version, "id", 5L);
		when(versionRepository.findById(5L)).thenReturn(Optional.of(version));
	}

	@Test
	void uploadsJpegPngAndWebpReferenceImages() throws Exception {
		for (MockMultipartFile image : List.of(
				image("front.jpg", "image/jpeg", "jpg"),
				image("back.png", "image/png", "png"),
				webpImage())) {
			when(storage.store(any(), eq(image.getContentType()), eq(image.getSize()), any()))
					.thenAnswer(invocation -> new ReferenceImageStorage.StoredImage(
							invocation.getArgument(0), "/storage/" + invocation.getArgument(0)));
			when(imageRepository.save(any(ProductReferenceImage.class)))
					.thenAnswer(invocation -> {
						ProductReferenceImage saved = invocation.getArgument(0);
						ReflectionTestUtils.setField(saved, "id", 10L);
						return saved;
					});

			var result = service.upload(5L, image, ProductReferenceImage.ImageType.FRONT, "front");
			assertEquals(5L, result.productVersionId());
			assertEquals(image.getContentType(), result.contentType());
		}
		verify(imageRepository, times(3)).save(any(ProductReferenceImage.class));
	}

	@Test
	void rejectsEmptyUnsupportedInvalidAndOversizedUploads() throws Exception {
		assertThrows(ImageValidationException.class,
				() -> service.upload(5L, new MockMultipartFile(
						"image", "empty.png", "image/png", new byte[0]),
						ProductReferenceImage.ImageType.FRONT, null));
		assertThrows(ImageValidationException.class,
				() -> service.upload(5L, new MockMultipartFile(
						"image", "doc.pdf", "application/pdf", new byte[] {1}),
						ProductReferenceImage.ImageType.LABEL, null));
		assertThrows(ImageValidationException.class,
				() -> service.upload(5L, new MockMultipartFile(
						"image", "bad.png", "image/png", "not image".getBytes()),
						ProductReferenceImage.ImageType.FRONT, null));
		assertThrows(ImageValidationException.class,
				() -> service.upload(5L, new MockMultipartFile(
						"image", "large.png", "image/png",
						new byte[(int) (10L * 1024 * 1024 + 1)]),
						ProductReferenceImage.ImageType.FRONT, null));
		verify(imageRepository, never()).save(any(ProductReferenceImage.class));
	}

	@Test
	void handlesMissingVersionAndReturnsImageMetadata() throws Exception {
		when(versionRepository.findById(404L)).thenReturn(Optional.empty());
		assertThrows(ReferenceNotFoundException.class, () -> service.upload(404L,
				image("front.png", "image/png", "png"),
				ProductReferenceImage.ImageType.FRONT, null));

		ProductReferenceImage image = new ProductReferenceImage(version, "key",
				"/storage/key", ProductReferenceImage.ImageType.FRONT,
				"front", "front.png", "image/png", 100);
		ReflectionTestUtils.setField(image, "id", 22L);
		when(imageRepository.findById(22L)).thenReturn(Optional.of(image));
		when(imageRepository.findByProductVersionIdOrderByIdAsc(5L)).thenReturn(List.of(image));

		assertEquals(22L, service.findById(22L).id());
		assertEquals(1, service.findByVersion(5L).size());
	}

	@Test
	void listsVisualReferenceMetadataAndReadsStoredBytes() {
		ProductReferenceImage image = new ProductReferenceImage(version, "key",
				null, ProductReferenceImage.ImageType.FRONT,
				"front", "front.png", "image/png", 100);
		image.markVerified("test reviewer");
		ReflectionTestUtils.setField(image, "id", 22L);
		when(imageRepository.findByVerificationStatusOrderByIdAsc(VerificationStatus.VERIFIED))
				.thenReturn(List.of(image));
		when(storage.exists("key")).thenReturn(true);
		when(storage.lastModifiedNanos("key")).thenReturn(123L);
		when(imageRepository.findById(22L)).thenReturn(Optional.of(image));
		when(storage.read("key")).thenReturn(new byte[] {1, 2, 3});

		var reference = service.findVisualReferences().getFirst();

		assertEquals(22L, reference.referenceImageId());
		assertEquals(2L, reference.productId());
		assertEquals("Adidas", reference.brand());
		assertEquals("Ultraboost", reference.productName());
		assertEquals("FRONT", reference.imageType());
		assertEquals(123L, reference.lastModifiedNanos());
		assertEquals(true, reference.available());
		assertEquals(3, service.readContent(22L).length);
		verify(imageRepository).findByVerificationStatusOrderByIdAsc(VerificationStatus.VERIFIED);
	}

	@Test
	void uploadedDatasetImageRetainsProvenanceAndPendingStatus() throws Exception {
		MockMultipartFile upload = webpImage();
		when(storage.store(any(), eq(upload.getContentType()), eq(upload.getSize()), any()))
				.thenAnswer(invocation -> new ReferenceImageStorage.StoredImage(
						invocation.getArgument(0), null));
		when(imageRepository.save(any(ProductReferenceImage.class)))
				.thenAnswer(invocation -> invocation.getArgument(0));

		var result = service.upload(5L, upload, ProductReferenceImage.ImageType.FRONT,
				"front", "user-provided source; origin unverified", "dataset:item:front",
				VerificationStatus.PENDING_REVIEW);

		assertEquals("user-provided source; origin unverified", result.provenance());
		assertEquals("dataset:item:front", result.sourceIdentifier());
		assertEquals(VerificationStatus.PENDING_REVIEW, result.verificationStatus());
		assertEquals(null, result.verifiedAt());
	}

	@Test
	void listsImagesWithProductVersionAndReviewMetadata() {
		ProductReferenceImage image = new ProductReferenceImage(version, "key",
				null, ProductReferenceImage.ImageType.BACK,
				"back", "back.png", "image/png", 100, "supplier catalog",
				"dataset:product:back", VerificationStatus.PENDING_REVIEW);
		ReflectionTestUtils.setField(image, "id", 22L);
		when(imageRepository.findAllByOrderByIdAsc()).thenReturn(List.of(image));

		var result = service.findForReview().getFirst();

		assertEquals(22L, result.imageId());
		assertEquals(2L, result.productId());
		assertEquals("Adidas", result.brand());
		assertEquals("Ultraboost", result.productName());
		assertEquals(5L, result.productVersionId());
		assertEquals("2025", result.versionName());
		assertEquals(ProductReferenceImage.ImageType.BACK, result.imageType());
		assertEquals(VerificationStatus.PENDING_REVIEW, result.verificationStatus());
		assertEquals("supplier catalog", result.provenance());
		assertEquals("/api/admin/reference-images/22/content", result.contentUrl());
	}

	@Test
	void reviewerCanApproveOrRejectPendingImagesAndAuditTheDecision() {
		ProductReferenceImage approved = pendingImage(22L);
		when(imageRepository.findById(22L)).thenReturn(Optional.of(approved));
		when(imageRepository.save(any(ProductReferenceImage.class)))
				.thenAnswer(invocation -> invocation.getArgument(0));

		var approvedResult = service.review(22L,
				com.fpd.backend.dto.request.ReferenceImageReviewDecisionRequestDto.Decision.APPROVE,
				" reviewer.one ");

		assertEquals(VerificationStatus.VERIFIED, approvedResult.verificationStatus());
		assertEquals("reviewer.one", approvedResult.verifiedBy());
		assertEquals("reviewer.one", approvedResult.reviewedBy());
		assertEquals(approvedResult.verifiedAt(), approvedResult.reviewedAt());

		ProductReferenceImage rejected = pendingImage(23L);
		when(imageRepository.findById(23L)).thenReturn(Optional.of(rejected));

		var rejectedResult = service.review(23L,
				com.fpd.backend.dto.request.ReferenceImageReviewDecisionRequestDto.Decision.REJECT,
				"reviewer.two");

		assertEquals(VerificationStatus.REJECTED, rejectedResult.verificationStatus());
		assertEquals(null, rejectedResult.verifiedAt());
		assertEquals(null, rejectedResult.verifiedBy());
		assertEquals("reviewer.two", rejectedResult.reviewedBy());
		org.junit.jupiter.api.Assertions.assertNotNull(rejectedResult.reviewedAt());
	}

	@Test
	void preventsReReviewingDecidedImages() {
		ProductReferenceImage image = pendingImage(22L);
		image.markVerified("reviewer");
		when(imageRepository.findById(22L)).thenReturn(Optional.of(image));

		assertThrows(ReferenceReviewConflictException.class, () -> service.review(22L,
				com.fpd.backend.dto.request.ReferenceImageReviewDecisionRequestDto.Decision.REJECT,
				"reviewer.two"));
		verify(imageRepository, never()).save(any(ProductReferenceImage.class));
	}

	@Test
	void verifiedMlContentRouteRejectsPendingReferences() {
		ProductReferenceImage image = pendingImage(22L);
		when(imageRepository.findById(22L)).thenReturn(Optional.of(image));

		assertThrows(ReferenceNotFoundException.class, () -> service.readVerifiedContent(22L));
		verifyNoInteractions(storage);
	}

	@Test
	void uploadCannotSetVerifiedOrRejectedStatus() throws Exception {
		MockMultipartFile upload = image("front.png", "image/png", "png");

		assertThrows(ImageValidationException.class, () -> service.upload(5L, upload,
				ProductReferenceImage.ImageType.FRONT, null, null, "trusted",
				VerificationStatus.VERIFIED));
		assertThrows(ImageValidationException.class, () -> service.upload(5L, upload,
				ProductReferenceImage.ImageType.FRONT, null, null, "rejected",
				VerificationStatus.REJECTED));
		verifyNoInteractions(storage);
	}

	@Test
	void rejectsDuplicateImageSourceIdentifierBeforeWritingBytes() throws Exception {
		MockMultipartFile upload = image("front.png", "image/png", "png");
		ProductReferenceImage existing = new ProductReferenceImage(version, "existing",
				null, ProductReferenceImage.ImageType.FRONT,
				"front", "front.png", "image/png", 100);
		when(imageRepository.findBySourceIdentifier("dataset:item:front"))
				.thenReturn(Optional.of(existing));

		assertThrows(com.fpd.backend.exception.DuplicateReferenceException.class,
				() -> service.upload(5L, upload, ProductReferenceImage.ImageType.FRONT,
						"front", "source", "dataset:item:front",
						VerificationStatus.PENDING_REVIEW));
		verifyNoInteractions(storage);
	}

	@Test
	void replacesReferenceImageBytesWithoutChangingItsIdentity() throws Exception {
		ProductReferenceImage existing = new ProductReferenceImage(version, "key",
				null, ProductReferenceImage.ImageType.FRONT,
				"front", "front.png", "image/png", 100);
		existing.markVerified("reviewer");
		ReflectionTestUtils.setField(existing, "id", 22L);
		MockMultipartFile replacement = image("replacement.jpg", "image/jpeg", "jpg");
		when(imageRepository.findById(22L)).thenReturn(Optional.of(existing));
		when(imageRepository.save(any(ProductReferenceImage.class)))
				.thenAnswer(invocation -> invocation.getArgument(0));

		var updated = service.updateContent(22L, replacement);

		assertEquals(22L, updated.id());
		assertEquals("image/jpeg", updated.contentType());
		assertEquals(replacement.getSize(), updated.fileSize());
		assertEquals("replacement.jpg", updated.originalFilename());
		assertEquals(VerificationStatus.UNVERIFIED, updated.verificationStatus());
		assertEquals(null, updated.verifiedAt());
		assertEquals(null, updated.reviewedAt());
		assertEquals(null, updated.reviewedBy());
		verify(storage).store(eq("key"), eq("image/jpeg"), eq(replacement.getSize()), any());
	}

	@Test
	void deletesStorageBeforeDeletingMetadata() {
		ProductReferenceImage image = new ProductReferenceImage(version, "key",
				null, ProductReferenceImage.ImageType.FRONT,
				"front", "front.png", "image/png", 100);
		when(imageRepository.findById(22L)).thenReturn(Optional.of(image));

		service.delete(22L);

		verify(storage).delete("key");
		verify(imageRepository).delete(image);
	}

	private MockMultipartFile image(String name, String contentType, String format)
			throws Exception {
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), format, output);
		return new MockMultipartFile("image", name, contentType, output.toByteArray());
	}

	private MockMultipartFile webpImage() {
		byte[] data = Base64.getDecoder().decode(
				"UklGRjwAAABXRUJQVlA4IDAAAADQAQCdASoCAAIAAUAmJaACdLoB+AADsAD+8ut//NgVzXPv9//S4P0uD9Lg/9KQAAA=");
		return new MockMultipartFile("image", "logo.webp", "image/webp", data);
	}

	private ProductReferenceImage pendingImage(Long id) {
		ProductReferenceImage image = new ProductReferenceImage(version, "key",
				null, ProductReferenceImage.ImageType.FRONT,
				"front", "front.png", "image/png", 100, null, null,
				VerificationStatus.PENDING_REVIEW);
		ReflectionTestUtils.setField(image, "id", id);
		return image;
	}
}
