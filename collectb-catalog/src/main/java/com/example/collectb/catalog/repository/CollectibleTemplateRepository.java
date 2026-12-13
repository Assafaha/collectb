package com.example.collectb.catalog.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import com.example.collectb.catalog.entity.CollectibleTemplate;
import com.example.collectb.catalog.model.TemplateStatus;

public interface CollectibleTemplateRepository extends JpaRepository<CollectibleTemplate, UUID> {

	List<CollectibleTemplate> findByCollectionIdOrderByCreatedAtDesc(UUID collectionId);

	Optional<CollectibleTemplate> findByTemplateIdAndCollectionId(UUID templateId, UUID collectionId);

	Page<CollectibleTemplate> findByCollectionIdAndPublishStatus(UUID collectionId, TemplateStatus publishStatus,
			Pageable pageable);

	boolean existsByCollectionIdAndTemplateCode(UUID collectionId, String templateCode);

	boolean existsByCollectionIdAndTemplateCodeAndTemplateIdNot(UUID collectionId, String templateCode,
			UUID templateId);

	boolean existsByCollectionId(UUID collectionId);

	boolean existsByCollectionIdAndPublishStatus(UUID collectionId, TemplateStatus publishStatus);

	boolean existsByRarity_RarityId(UUID rarityId);

	boolean existsByRarity_RarityIdAndPublishStatusIn(UUID rarityId,
			java.util.Collection<com.example.collectb.catalog.model.TemplateStatus> statuses);

	/** Rows of rarity id and template id. */
	@org.springframework.data.jpa.repository.Query("""
			select t.rarity.rarityId, t.templateId from CollectibleTemplate t
			where t.collectionId = :collectionId and t.publishStatus = :status and t.rarity.rarityId in :rarityIds""")
	java.util.List<Object[]> findIdsByRarity(UUID collectionId,
			com.example.collectb.catalog.model.TemplateStatus status, java.util.Collection<UUID> rarityIds);
}
