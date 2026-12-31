package com.example.collectb.catalog.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.collectb.catalog.entity.Collection;
import com.example.collectb.catalog.model.CollectionStatus;

public interface CollectionRepository extends JpaRepository<Collection, UUID> {

	List<Collection> findByBrandIdOrderByCreatedAtDesc(UUID brandId);

	/** The brand's collections in the given status whose release has started and whose name contains {@code name}. */
	@Query("select c from Collection c where c.brandId = :brandId and c.releaseStatus = :status "
			+ "and (c.releaseStartAt is null or c.releaseStartAt <= :now) and locate(lower(:name), lower(c.name)) > 0")
	Page<Collection> findReleased(@Param("brandId") UUID brandId, @Param("status") CollectionStatus status,
			@Param("now") Instant now, @Param("name") String name, Pageable pageable);

	/** The brands that have such a collection. */
	@Query("select distinct c.brandId from Collection c where c.releaseStatus = :status "
			+ "and (c.releaseStartAt is null or c.releaseStartAt <= :now) and locate(lower(:name), lower(c.name)) > 0")
	List<UUID> findBrandIdsWithReleased(@Param("status") CollectionStatus status, @Param("now") Instant now,
			@Param("name") String name);

	Optional<Collection> findByCollectionIdAndBrandId(UUID collectionId, UUID brandId);

	boolean existsByBrandIdAndCollectionCode(UUID brandId, String collectionCode);

	boolean existsByBrandIdAndCollectionCodeAndCollectionIdNot(UUID brandId, String collectionCode,
			UUID collectionId);
}
