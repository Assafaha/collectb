package com.example.collectb.catalog.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import com.example.collectb.catalog.entity.CollectibleTemplate;
import com.example.collectb.catalog.model.TemplateStatus;

import jakarta.persistence.LockModeType;

public interface CollectibleTemplateRepository extends JpaRepository<CollectibleTemplate, UUID> {

	List<CollectibleTemplate> findByCollectionIdOrderByCreatedAtDesc(UUID collectionId);

	Optional<CollectibleTemplate> findByTemplateIdAndCollectionId(UUID templateId, UUID collectionId);

	/** For a change: a second one waits here, and then sees the status the first one left. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@org.springframework.data.jpa.repository.Query(
			"select t from CollectibleTemplate t where t.templateId = :templateId and t.collectionId = :collectionId")
	Optional<CollectibleTemplate> findForChange(UUID templateId, UUID collectionId);

	/**
	 * A collection's templates in one status whose name contains {@code name}, of one rarity when {@code rarity} is not
	 * empty. The rarity is joined as {@code r}, so a sort may use it.
	 */
	@org.springframework.data.jpa.repository.Query(value = """
			select t from CollectibleTemplate t left join t.rarity r
			where t.collectionId = :collectionId and t.publishStatus = :status
			and locate(lower(:name), lower(t.displayName)) > 0 and (:rarity = '' or r.name = :rarity)""",
			countQuery = """
			select count(t) from CollectibleTemplate t left join t.rarity r
			where t.collectionId = :collectionId and t.publishStatus = :status
			and locate(lower(:name), lower(t.displayName)) > 0 and (:rarity = '' or r.name = :rarity)""")
	Page<CollectibleTemplate> search(UUID collectionId, TemplateStatus status, String name, String rarity,
			Pageable pageable);

	/** The rarity names used by a collection's templates in one status, highest level first. */
	@org.springframework.data.jpa.repository.Query("""
			select r.name from CollectibleTemplate t join t.rarity r
			where t.collectionId = :collectionId and t.publishStatus = :status
			group by r.name, r.sortOrder order by r.sortOrder desc""")
	List<String> findRarityNames(UUID collectionId, TemplateStatus status);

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
