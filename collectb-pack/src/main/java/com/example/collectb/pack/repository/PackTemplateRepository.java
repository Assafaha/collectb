package com.example.collectb.pack.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.example.collectb.pack.entity.PackTemplate;

public interface PackTemplateRepository extends JpaRepository<PackTemplate, PackTemplate.Key> {

	List<PackTemplate> findByIdPackDefinitionId(UUID packDefinitionId);
}
