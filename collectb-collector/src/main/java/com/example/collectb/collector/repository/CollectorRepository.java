package com.example.collectb.collector.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.collectb.collector.entity.Collector;

import jakarta.persistence.LockModeType;

public interface CollectorRepository extends JpaRepository<Collector, UUID> {

	Optional<Collector> findByUserId(UUID userId);

	/** Row lock so an admin status change and an Identity sync on the same collector are serialised. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select c from Collector c where c.collectorId = :collectorId")
	Optional<Collector> findByIdForUpdate(@Param("collectorId") UUID collectorId);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select c from Collector c where c.userId = :userId")
	Optional<Collector> findByUserIdForUpdate(@Param("userId") UUID userId);
}
