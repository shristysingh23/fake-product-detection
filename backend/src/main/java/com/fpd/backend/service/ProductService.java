package com.fpd.backend.service;

import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import com.fpd.backend.dto.request.ProductCreateRequestDto;
import com.fpd.backend.dto.request.ProductUpdateRequestDto;
import com.fpd.backend.dto.response.ProductResponseDto;
import com.fpd.backend.entity.Product;
import com.fpd.backend.exception.DuplicateReferenceException;
import com.fpd.backend.exception.ProductNotFoundException;
import com.fpd.backend.repository.ProductRepository;
import com.fpd.backend.entity.Brand;
import com.fpd.backend.exception.BrandNotFoundException;
import com.fpd.backend.repository.BrandRepository;

@Service
public class ProductService {

	private static final int MAX_PAGE_SIZE = 100;

	private final ProductRepository productRepository;
	private final BrandRepository brandRepository;

	public ProductService(ProductRepository productRepository, BrandRepository brandRepository) {
		this.productRepository = productRepository;
		this.brandRepository = brandRepository;
	}

	public ProductResponseDto createProduct(ProductCreateRequestDto request) {
		if (request.externalId() != null && !request.externalId().isBlank()
				&& productRepository.existsByExternalId(request.externalId().trim())) {
			throw new DuplicateReferenceException("A product with this external ID already exists.");
		}
		Product product = new Product(
				request.brand(),
				request.productName(),
				request.category(),
				request.barcode(),
				request.expectedText());
		product.setExternalId(blankToNull(request.externalId()));
		if (request.subcategory() != null) {
			product.setSubcategory(blankToNull(request.subcategory()));
		}
		Brand brandReference = resolveBrand(request.brandId());
		product.setBrandReference(brandReference);
		if (brandReference != null) {
			product.setBrand(brandReference.getName());
		}

		return mapToResponseDto(productRepository.save(product));
	}

	public ProductResponseDto getProductByExternalId(String externalId) {
		Product product = productRepository.findByExternalId(externalId)
				.orElseThrow(() -> new ProductNotFoundException(
						"Product with external ID " + externalId + " was not found."));
		return mapToResponseDto(product);
	}

	public ProductResponseDto getProductById(Long id) {
		Product product = productRepository.findById(id)
				.orElseThrow(() -> new ProductNotFoundException("Product with id " + id + " was not found."));

		return mapToResponseDto(product);
	}

	public List<ProductResponseDto> getAllProducts() {
		return productRepository.findAll()
				.stream()
				.map(this::mapToResponseDto)
				.toList();
	}

	public Page<ProductResponseDto> getAllProducts(Pageable pageable) {
		validatePageable(pageable);

		Pageable effectivePageable = pageable.getSort().isSorted()
				? pageable
				: PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
						Sort.by(Sort.Direction.ASC, "id"));

		return productRepository.findAll(effectivePageable)
				.map(this::mapToResponseDto);
	}

	public Page<ProductResponseDto> getProductsByBrand(Long brandId, Pageable pageable) {
		validatePageable(pageable);
		if (brandRepository.findById(brandId).isEmpty()) {
			throw new BrandNotFoundException("Brand with id " + brandId + " was not found.");
		}
		return productRepository.findByBrandReferenceId(brandId, pageable)
				.map(this::mapToResponseDto);
	}

	public ProductResponseDto updateProduct(Long id, ProductUpdateRequestDto request) {
		Product product = productRepository.findById(id)
				.orElseThrow(() -> new ProductNotFoundException("Product with id " + id + " was not found."));

		product.setBrand(request.brand());
		product.setProductName(request.productName());
		product.setCategory(request.category());
		product.setBarcode(request.barcode());
		product.setExpectedText(request.expectedText());
		if (request.subcategory() != null) {
			product.setSubcategory(blankToNull(request.subcategory()));
		}
		Brand brandReference = resolveBrand(request.brandId());
		product.setBrandReference(brandReference);
		if (brandReference != null) {
			product.setBrand(brandReference.getName());
		}

		return mapToResponseDto(productRepository.save(product));
	}

	public void deleteProduct(Long id) {
		Product product = productRepository.findById(id)
				.orElseThrow(() -> new ProductNotFoundException("Product with id " + id + " was not found."));

		productRepository.delete(product);
	}

	private ProductResponseDto mapToResponseDto(Product product) {
		return new ProductResponseDto(
				product.getId(),
				product.getBrand(),
				product.getProductName(),
				product.getCategory(),
				product.getBarcode(),
				product.getExpectedText(),
				product.getBrandReference() == null ? null : product.getBrandReference().getId(),
				product.getExternalId(),
				product.getSubcategory());
	}

	private String blankToNull(String value) {
		return value == null || value.isBlank() ? null : value.trim();
	}

	private Brand resolveBrand(Long brandId) {
		if (brandId == null) {
			return null;
		}
		return brandRepository.findById(brandId)
				.orElseThrow(() -> new BrandNotFoundException(
						"Brand with id " + brandId + " was not found."));
	}

	private void validatePageable(Pageable pageable) {
		if (pageable.isUnpaged()) {
			throw new IllegalArgumentException("A paged request is required.");
		}
		if (pageable.getPageNumber() < 0) {
			throw new IllegalArgumentException("Page number must be zero or greater.");
		}
		if (pageable.getPageSize() < 1 || pageable.getPageSize() > MAX_PAGE_SIZE) {
			throw new IllegalArgumentException("Page size must be between 1 and " + MAX_PAGE_SIZE + ".");
		}
	}
}
