package com.example.collectb.adc.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.example.collectb.adc.entity.Adc;

public interface AdcRepository extends JpaRepository<Adc, UUID> {
}
