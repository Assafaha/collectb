package com.example.collectb.brand.service;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.brand.entity.Brand;
import com.example.collectb.brand.model.BrandLicenseStatus;
import com.example.collectb.brand.repository.BrandRepository;

/** Brands that hold a licence, also while it is suspended. For what only an active brand may do, see ActiveBrandDirectory. */
@Service
public class LicensedBrandDirectory {

	private static final Set<BrandLicenseStatus> LICENSED = Set.of(BrandLicenseStatus.ACTIVE,
			BrandLicenseStatus.SUSPENDED);

	public record LicensedBrand(UUID brandId, String name, boolean active) {
	}

	private final BrandRepository repository;

	public LicensedBrandDirectory(BrandRepository repository) {
		this.repository = repository;
	}

	@Transactional(readOnly = true)
	public List<LicensedBrand> all() {
		return repository.findByLicenseStatusInOrderByNameAscBrandIdAsc(LICENSED).stream()
				.map(LicensedBrandDirectory::toLicensed).toList();
	}

	@Transactional(readOnly = true)
	public Optional<LicensedBrand> find(UUID brandId) {
		return repository.findById(brandId).filter(brand -> LICENSED.contains(brand.getLicenseStatus()))
				.map(LicensedBrandDirectory::toLicensed);
	}

	private static LicensedBrand toLicensed(Brand brand) {
		return new LicensedBrand(brand.getBrandId(), brand.getName(),
				brand.getLicenseStatus() == BrandLicenseStatus.ACTIVE);
	}
}
