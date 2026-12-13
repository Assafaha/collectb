package com.example.collectb.catalog.service;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.catalog.entity.Rarity;
import com.example.collectb.catalog.model.TemplateStatus;
import com.example.collectb.catalog.repository.CollectibleTemplateRepository;
import com.example.collectb.catalog.repository.RarityRepository;

/** A brand's rarity list (PK-24). Brand Admins change it; every brand role reads it. */
@Service
public class RarityService {

	private static final Logger log = LoggerFactory.getLogger(RarityService.class);
	private static final int MAX_NAME_LENGTH = 50;
	private static final int MAX_RARITIES = 50;
	private static final String READ = "hasAuthority('RARITY:READ') and "
			+ "@brandScopeAuthorizationService.hasBrandRole(authentication, #brandId, "
			+ "'BRAND_ADMIN', 'BRAND_EDITOR', 'BRAND_VIEWER')";
	private static final String ADMIN = "@brandScopeAuthorizationService.hasBrandRole(authentication, "
			+ "#brandId, 'BRAND_ADMIN')";
	/** A name may not change under content that is being reviewed or has been approved. */
	private static final List<TemplateStatus> FROZEN = List.of(TemplateStatus.READY_FOR_REVIEW,
			TemplateStatus.APPROVED, TemplateStatus.PUBLISHED, TemplateStatus.RETIRED);

	@PersistenceContext
	private EntityManager em;

	private final RarityRepository rarities;
	private final CollectibleTemplateRepository templates;
	private final BrandCatalogPolicy brandCatalogPolicy;

	public RarityService(RarityRepository rarities, CollectibleTemplateRepository templates,
			BrandCatalogPolicy brandCatalogPolicy) {
		this.rarities = rarities;
		this.templates = templates;
		this.brandCatalogPolicy = brandCatalogPolicy;
	}

	@PreAuthorize(READ)
	@Transactional(readOnly = true)
	public List<Rarity> list(UUID brandId) {
		return rarities.findByBrandIdOrderBySortOrder(brandId);
	}

	/** Added above the highest level. */
	@PreAuthorize("hasAuthority('RARITY:CREATE') and " + ADMIN)
	@Transactional
	public Rarity create(UUID brandId, String name) {
		lockForChange(brandId);
		String normalized = normalize(name);
		List<Rarity> existing = rarities.findByBrandIdOrderBySortOrder(brandId);
		if (existing.size() >= MAX_RARITIES) {
			throw new IllegalArgumentException("a brand has at most " + MAX_RARITIES + " rarities");
		}
		if (rarities.existsByBrandIdAndNameIgnoreCase(brandId, normalized)) {
			throw new IllegalStateException("A rarity with that name already exists");
		}
		int next = existing.isEmpty() ? 1 : existing.getLast().getSortOrder() + 1;
		Rarity saved = rarities.save(new Rarity(brandId, normalized, next));
		log.info("Created rarity rarityId={} brandId={}", saved.getRarityId(), brandId);
		return saved;
	}

	@PreAuthorize("hasAuthority('RARITY:UPDATE') and " + ADMIN)
	@Transactional
	public Rarity rename(UUID brandId, UUID rarityId, String name) {
		lockForChange(brandId);
		Rarity rarity = find(brandId, rarityId);
		String normalized = normalize(name);
		if (normalized.equals(rarity.getName())) {
			return rarity;
		}
		if (!normalized.equalsIgnoreCase(rarity.getName())
				&& rarities.existsByBrandIdAndNameIgnoreCase(brandId, normalized)) {
			throw new IllegalStateException("A rarity with that name already exists");
		}
		if (templates.existsByRarity_RarityIdAndPublishStatusIn(rarityId, FROZEN)) {
			throw new IllegalStateException("The rarity is used by templates in review, approved or published");
		}
		rarity.rename(normalized);
		log.info("Renamed rarity rarityId={} brandId={}", rarityId, brandId);
		return rarity;
	}

	@PreAuthorize("hasAuthority('RARITY:DELETE') and " + ADMIN)
	@Transactional
	public void delete(UUID brandId, UUID rarityId) {
		lockForChange(brandId);
		Rarity rarity = find(brandId, rarityId);
		if (templates.existsByRarity_RarityId(rarityId)) {
			throw new IllegalStateException("The rarity is used by templates");
		}
		try {
			rarities.delete(rarity);
			rarities.flush();
		}
		catch (DataIntegrityViolationException ex) {
			// the other references are packs, which this module does not read
			throw new IllegalStateException("The rarity is used by packs", ex);
		}
		log.info("Deleted rarity rarityId={} brandId={}", rarityId, brandId);
	}

	/** The whole list in its new order, lowest first. A list that is out of date is refused. */
	@PreAuthorize("hasAuthority('RARITY:UPDATE') and " + ADMIN)
	@Transactional
	public List<Rarity> reorder(UUID brandId, List<UUID> rarityIds) {
		lockForChange(brandId);
		Map<UUID, Rarity> existing = rarities.findByBrandIdOrderBySortOrder(brandId).stream()
				.collect(Collectors.toMap(Rarity::getRarityId, Function.identity()));
		if (rarityIds == null || rarityIds.size() != existing.size()
				|| !new HashSet<>(rarityIds).equals(existing.keySet())) {
			throw new IllegalStateException("The rarity list has changed; reload it and try again");
		}
		for (int i = 0; i < rarityIds.size(); i++) {
			existing.get(rarityIds.get(i)).moveTo(i + 1);
		}
		return rarityIds.stream().map(existing::get).toList();
	}

	private Rarity find(UUID brandId, UUID rarityId) {
		return rarities.findByRarityIdAndBrandId(rarityId, brandId)
				.orElseThrow(() -> new RarityNotFoundException(rarityId));
	}

	/** One change to a brand's list at a time, so names and positions stay consistent. */
	private void lockForChange(UUID brandId) {
		brandCatalogPolicy.requireActiveBrand(brandId);
		em.createNativeQuery("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:key, 0))")
				.setParameter("key", "rarity:" + brandId).getSingleResult();
	}

	private static String normalize(String name) {
		String normalized = name == null ? "" : name.strip();
		if (normalized.isEmpty() || normalized.length() > MAX_NAME_LENGTH) {
			throw new IllegalArgumentException("name must be 1 to " + MAX_NAME_LENGTH + " characters");
		}
		return normalized;
	}
}
