package com.example.collectb.commerce.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.example.collectb.commerce.entity.SettlementRecord;

public interface SettlementRecordRepository extends JpaRepository<SettlementRecord, UUID> {

	Optional<SettlementRecord> findByTransactionId(UUID transactionId);
}
