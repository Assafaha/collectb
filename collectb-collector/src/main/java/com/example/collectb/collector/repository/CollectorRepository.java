package com.example.collectb.collector.repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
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

	/** Gives up the collector's current nickname; its row stays, so nobody else can take it during the hold. */
	@Modifying
	@Query(nativeQuery = true, value = """
			UPDATE collector_nickname SET released_at = :now
			WHERE collector_id = :collectorId AND released_at IS NULL
			""")
	int releaseNickname(@Param("collectorId") UUID collectorId, @Param("now") Instant now);

	/** Takes a nickname that is new, was the collector's own, or was given up before {@code heldSince}; 0 if not free. */
	@Modifying
	@Query(nativeQuery = true, value = """
			INSERT INTO collector_nickname AS n (nickname_key, collector_id, taken_at)
			VALUES (:key, :collectorId, :now)
			ON CONFLICT (nickname_key) DO UPDATE
				SET collector_id = excluded.collector_id, taken_at = excluded.taken_at, released_at = NULL
				WHERE n.released_at IS NOT NULL
					AND (n.collector_id = excluded.collector_id OR n.released_at < :heldSince)
			""")
	int claimNickname(@Param("key") String key, @Param("collectorId") UUID collectorId, @Param("now") Instant now,
			@Param("heldSince") Instant heldSince);
}
