package com.example.collectb.adc.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.example.collectb.adc.entity.RegistryEntry;

public interface RegistryEntryRepository extends JpaRepository<RegistryEntry, UUID> {

	Optional<RegistryEntry> findByAdcId(UUID adcId);
}
