package com.example.collectb.commerce.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.example.collectb.commerce.entity.CheckoutRefusal;

public interface CheckoutRefusalRepository extends JpaRepository<CheckoutRefusal, UUID> {

	boolean existsByCollectorIdAndReasonAndCreatedAtAfter(UUID collectorId, String reason, java.time.Instant after);
}
