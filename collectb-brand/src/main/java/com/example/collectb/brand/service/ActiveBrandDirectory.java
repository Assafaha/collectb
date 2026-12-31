package com.example.collectb.brand.service;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.brand.entity.Brand;
import com.example.collectb.brand.model.BrandLicenseStatus;
import com.example.collectb.brand.repository.BrandRepository;

/**
 * The brands anyone may browse: those with an active license. Safe for anonymous use, because nothing else is ever
 * returned.
 */
@Service
public class ActiveBrandDirectory {

	private final BrandRepository repository;

	public ActiveBrandDirectory(BrandRepository repository) {
		this.repository = repository;
	}

	@Transactional(readOnly = true)
	public Page<ActiveBrand> page(int page, int size) {
		return repository
				.findByLicenseStatus(BrandLicenseStatus.ACTIVE, PageRequest.of(page, size, Sort.by("name", "brandId")))
				.map(ActiveBrandDirectory::toActive);
	}

	/** The active brands whose name contains {@code name}, together with any active ones among {@code alsoIds}. */
	@Transactional(readOnly = true)
	public Page<ActiveBrand> search(String name, Collection<UUID> alsoIds, int page, int size) {
		return repository
				.search(BrandLicenseStatus.ACTIVE, name, alsoIds, PageRequest.of(page, size, Sort.by("name", "brandId")))
				.map(ActiveBrandDirectory::toActive);
	}

	@Transactional(readOnly = true)
	public Optional<ActiveBrand> find(UUID brandId) {
		return repository.findByBrandIdAndLicenseStatus(brandId, BrandLicenseStatus.ACTIVE)
				.map(ActiveBrandDirectory::toActive);
	}

	private static ActiveBrand toActive(Brand brand) {
		return new ActiveBrand(brand.getBrandId(), brand.getBrandCode(), brand.getName(), brand.getDescription());
	}
}
