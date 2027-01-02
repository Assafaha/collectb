package com.example.collectb.brand.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.collectb.brand.entity.Brand;
import com.example.collectb.brand.model.BrandLicenseStatus;

import jakarta.persistence.LockModeType;

/** Spring Data repository for {@link Brand}. */
public interface BrandRepository extends JpaRepository<Brand, UUID> {

	boolean existsByBrandCode(String brandCode);

	boolean existsByName(String name);

	/** For a change of status: a second one waits here, and then sees the status the first one left. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select b from Brand b where b.brandId = :brandId")
	Optional<Brand> findForChange(@Param("brandId") UUID brandId);

	@Query("select b.name from Brand b")
	List<String> findAllNames();

	Page<Brand> findByLicenseStatus(BrandLicenseStatus licenseStatus, Pageable pageable);

	/** Brands in one status whose name contains {@code name}, or that are among {@code alsoIds}. */
	@Query("select b from Brand b where b.licenseStatus = :licenseStatus "
			+ "and (locate(lower(:name), lower(b.name)) > 0 or b.brandId in :alsoIds)")
	Page<Brand> search(@Param("licenseStatus") BrandLicenseStatus licenseStatus, @Param("name") String name,
			@Param("alsoIds") Collection<UUID> alsoIds, Pageable pageable);

	List<Brand> findByLicenseStatusInOrderByNameAscBrandIdAsc(Collection<BrandLicenseStatus> licenseStatuses);

	Optional<Brand> findByBrandIdAndLicenseStatus(UUID brandId, BrandLicenseStatus licenseStatus);
}
