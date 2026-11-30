package com.example.collectb.collector.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.example.collectb.collector.entity.Collector;

public interface CollectorRepository extends JpaRepository<Collector, UUID> {

	Optional<Collector> findByUserId(UUID userId);
}
