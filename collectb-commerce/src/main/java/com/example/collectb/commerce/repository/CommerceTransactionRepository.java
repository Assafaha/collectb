package com.example.collectb.commerce.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.collectb.commerce.entity.CommerceTransaction;

import jakarta.persistence.LockModeType;

public interface CommerceTransactionRepository extends JpaRepository<CommerceTransaction, UUID> {

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select t from CommerceTransaction t where t.transactionId = :id")
	Optional<CommerceTransaction> lockById(@Param("id") UUID id);
}
