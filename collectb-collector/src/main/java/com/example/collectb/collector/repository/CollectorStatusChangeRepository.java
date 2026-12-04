package com.example.collectb.collector.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.example.collectb.collector.entity.CollectorStatusChange;

public interface CollectorStatusChangeRepository extends JpaRepository<CollectorStatusChange, UUID> {

	List<CollectorStatusChange> findByCollectorIdOrderByChangedAtAsc(UUID collectorId);
}
