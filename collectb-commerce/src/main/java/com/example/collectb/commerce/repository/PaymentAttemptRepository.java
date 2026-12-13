package com.example.collectb.commerce.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.collectb.commerce.entity.PaymentAttempt;

import jakarta.persistence.LockModeType;

public interface PaymentAttemptRepository extends JpaRepository<PaymentAttempt, UUID> {

	/** One attempt per transaction. */
	Optional<PaymentAttempt> findByTransactionId(UUID transactionId);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select a from PaymentAttempt a where a.attemptId = :id")
	Optional<PaymentAttempt> lockById(@Param("id") UUID id);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select a from PaymentAttempt a where a.provider = :provider and a.providerRef = :providerRef")
	Optional<PaymentAttempt> lockByProviderRef(@Param("provider") String provider,
			@Param("providerRef") String providerRef);
}
