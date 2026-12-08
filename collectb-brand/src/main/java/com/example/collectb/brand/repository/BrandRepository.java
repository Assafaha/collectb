package com.example.collectb.brand.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import com.example.collectb.brand.entity.Brand;
import com.example.collectb.brand.model.BrandLicenseStatus;

/** Spring Data repository for {@link Brand}. */
public interface BrandRepository extends JpaRepository<Brand, UUID> {

	boolean existsByBrandCode(String brandCode);

	boolean existsByName(String name);

	Page<Brand> findByLicenseStatus(BrandLicenseStatus licenseStatus, Pageable pageable);

	Optional<Brand> findByBrandIdAndLicenseStatus(UUID brandId, BrandLicenseStatus licenseStatus);
}
