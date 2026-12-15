package com.example.collectb.pack.service;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.pack.entity.PackDefinition;
import com.example.collectb.pack.entity.PackSlot;
import com.example.collectb.pack.entity.PackSlotRarity;
import com.example.collectb.pack.entity.PackTemplate;
import com.example.collectb.pack.model.PackDefinitionStatus;
import com.example.collectb.pack.repository.PackDefinitionRepository;
import com.example.collectb.pack.repository.PackSlotRepository;
import com.example.collectb.pack.repository.PackSlotRarityRepository;
import com.example.collectb.pack.repository.PackTemplateRepository;

/**
 * Pack definition lifecycle: DRAFT, review by someone who did not author it, APPROVED, PUBLISHED, RETIRED. Content
 * changes only in DRAFT or CHANGES_REQUESTED. Every call is scoped to a brand; another brand's pack is "not found".
 * Callers of update, review and publish state the version they saw, so nobody approves content they did not read.
 */
@Service
public class PackDefinitionService {

	private static final Logger log = LoggerFactory.getLogger(PackDefinitionService.class);
	private static final String BRAND = "@brandScopeAuthorizationService.hasBrandRole(authentication, #brandId, ";
	private static final String BRAND_READ = "hasAuthority('PACK:READ') and " + BRAND
			+ "'BRAND_ADMIN', 'BRAND_EDITOR', 'BRAND_VIEWER')";
	private static final String BRAND_EDIT = BRAND + "'BRAND_ADMIN', 'BRAND_EDITOR')";
	private static final String BRAND_ADMIN = BRAND + "'BRAND_ADMIN')";
	private static final String STEP_UP = "@packStepUpAuthorizationService.hasRecentStepUp(authentication)";

	private final PackDefinitionRepository definitions;
	private final PackSlotRepository slots;
	private final PackSlotRarityRepository odds;
	private final PackTemplateRepository members;
	private final PackContentValidator validator;
	private final PackBrandPolicy brandPolicy;
	private final PackCatalogPolicy catalog;

	public PackDefinitionService(PackDefinitionRepository definitions, PackSlotRepository slots,
			PackSlotRarityRepository odds, PackTemplateRepository members, PackContentValidator validator,
			PackBrandPolicy brandPolicy, PackCatalogPolicy catalog) {
		this.definitions = definitions;
		this.slots = slots;
		this.odds = odds;
		this.members = members;
		this.catalog = catalog;
		this.validator = validator;
		this.brandPolicy = brandPolicy;
	}

	@PreAuthorize(BRAND_READ)
	@Transactional(readOnly = true)
	public List<PackDefinition> list(UUID brandId) {
		return definitions.findByBrandIdOrderByCreatedAtDesc(brandId);
	}

	@PreAuthorize(BRAND_READ)
	@Transactional(readOnly = true)
	public PackView get(UUID brandId, UUID packId) {
		return view(find(brandId, packId));
	}

	@PreAuthorize("hasAuthority('PACK:CREATE') and " + BRAND_EDIT)
	@Transactional
	public PackView create(UUID brandId, PackContent content, Authentication authentication) {
		brandPolicy.requireActiveBrand(brandId);
		validator.validate(brandId, content);
		PackDefinition draft = PackDefinition.draft(brandId, content.name(), content.priceMinor(), content.currency(),
				content.saleStartsAt(), content.saleEndsAt(), content.collectionId(), content.cardCount(),
				actor(authentication));
		draft.limitPerCollector(content.maxPerCollector());
		PackDefinition pack = definitions.save(draft);
		saveSlots(pack, content);
		log.info("Created pack packDefinitionId={} brandId={} createdBy={}", pack.getPackDefinitionId(), brandId,
				pack.getCreatedByUserId());
		return view(pack);
	}

	@PreAuthorize("hasAuthority('PACK:UPDATE') and " + BRAND_EDIT)
	@Transactional
	public PackView update(UUID brandId, UUID packId, PackContent content, long expectedVersion,
			Authentication authentication) {
		brandPolicy.requireActiveBrand(brandId);
		PackDefinition pack = find(brandId, packId);
		requireVersion(pack, expectedVersion);
		pack.requireStatus(PackDefinitionStatus.DRAFT, PackDefinitionStatus.CHANGES_REQUESTED);
		validator.validate(brandId, content);
		pack.revise(content.name(), content.priceMinor(), content.currency(), content.saleStartsAt(),
				content.saleEndsAt(), content.collectionId(), content.cardCount(), actor(authentication));
		pack.limitPerCollector(content.maxPerCollector());
		definitions.flush();
		// the database removes their odds with them
		slots.deleteByPackDefinitionId(packId);
		saveSlots(pack, content);
		return view(pack);
	}

	@PreAuthorize("hasAuthority('PACK:DELETE') and " + BRAND_EDIT)
	@Transactional
	public void delete(UUID brandId, UUID packId) {
		brandPolicy.requireActiveBrand(brandId);
		PackDefinition pack = find(brandId, packId);
		pack.requireStatus(PackDefinitionStatus.DRAFT);
		definitions.delete(pack);
	}

	@PreAuthorize("hasAuthority('PACK:SUBMIT_FOR_REVIEW') and " + BRAND_EDIT)
	@Transactional
	public PackView submitForReview(UUID brandId, UUID packId) {
		brandPolicy.requireActiveBrand(brandId);
		PackDefinition pack = find(brandId, packId);
		pack.requireStatus(PackDefinitionStatus.DRAFT, PackDefinitionStatus.CHANGES_REQUESTED);
		requireStillValid(brandId, pack, false);
		pack.submitForReview();
		return flushed(pack);
	}

	@PreAuthorize("hasAuthority('PACK:WITHDRAW_FROM_REVIEW') and " + BRAND_EDIT)
	@Transactional
	public PackView withdraw(UUID brandId, UUID packId) {
		PackDefinition pack = find(brandId, packId);
		pack.withdraw();
		return flushed(pack);
	}

	@PreAuthorize("hasAuthority('PACK:APPROVE') and " + BRAND_ADMIN + " and " + STEP_UP)
	@Transactional
	public PackView review(UUID brandId, UUID packId, String decision, String comment, long expectedVersion,
			Authentication authentication) {
		PackDefinition pack = find(brandId, packId);
		requireVersion(pack, expectedVersion);
		pack.requireStatus(PackDefinitionStatus.READY_FOR_REVIEW);
		UUID reviewer = actor(authentication);
		if (reviewer.equals(pack.getCreatedByUserId()) || reviewer.equals(pack.getUpdatedByUserId())) {
			throw new AccessDeniedException("The creator or last editor cannot review their own pack");
		}
		String note = comment == null || comment.isBlank() ? null : comment.strip();
		if ("APPROVE".equals(decision)) {
			requireStillValid(brandId, pack, false);
			pack.approve(reviewer, note);
		}
		else if ("REQUEST_CHANGES".equals(decision) && note != null) {
			pack.requestChanges(note);
		}
		else {
			throw new IllegalArgumentException("decision must be APPROVE, or REQUEST_CHANGES with a comment");
		}
		log.info("Reviewed pack packDefinitionId={} decision={} reviewer={}", packId, decision, reviewer);
		return flushed(pack);
	}

	@PreAuthorize("hasAuthority('PACK:PUBLISH') and " + BRAND_ADMIN + " and " + STEP_UP)
	@Transactional
	public PackView publish(UUID brandId, UUID packId, long expectedVersion, Authentication authentication) {
		brandPolicy.requireActiveBrand(brandId);
		PackDefinition pack = find(brandId, packId);
		requireVersion(pack, expectedVersion);
		pack.requireStatus(PackDefinitionStatus.APPROVED);
		Map<UUID, List<UUID>> pools = requireStillValid(brandId, pack, true);
		pools.forEach((rarityId, templateIds) -> members.saveAll(
				templateIds.stream().map(id -> PackTemplate.of(packId, id, rarityId)).toList()));
		pack.publish(actor(authentication));
		log.info("Published pack packDefinitionId={} publisher={}", packId, pack.getPublishedByUserId());
		return flushed(pack);
	}

	@PreAuthorize("hasAuthority('PACK:RETIRE') and " + BRAND_ADMIN + " and " + STEP_UP)
	@Transactional
	public PackView retire(UUID brandId, UUID packId, Authentication authentication) {
		PackDefinition pack = find(brandId, packId);
		pack.retire(actor(authentication));
		log.info("Retired pack packDefinitionId={} by={}", packId, pack.getRetiredByUserId());
		return flushed(pack);
	}

	private PackDefinition find(UUID brandId, UUID packId) {
		return definitions.findByPackDefinitionIdAndBrandId(packId, brandId)
				.orElseThrow(() -> new PackDefinitionNotFoundException("No pack " + packId + " for brand " + brandId));
	}

	private static void requireVersion(PackDefinition pack, long expectedVersion) {
		if (pack.getVersion() != expectedVersion) {
			throw new ObjectOptimisticLockingFailureException(PackDefinition.class, pack.getPackDefinitionId());
		}
	}

	/**
	 * Stored content that no longer passes is a conflict with the current state, not a bad request.
	 *
	 * @return for publish, the templates to freeze; otherwise empty
	 */
	private Map<UUID, List<UUID>> requireStillValid(UUID brandId, PackDefinition pack, boolean forPublish) {
		PackContent content = new PackContent(pack.getName(), pack.getPriceMinor(), pack.getCurrency(),
				pack.getSaleStartsAt(), pack.getSaleEndsAt(), pack.getCollectionId(), pack.getCardCount(),
				view(pack).slots().stream().map(s -> new PackContent.Slot(s.slot().getItemCount(), s.options().stream()
						.map(o -> new PackContent.Option(o.rarityId(), o.weightBp())).toList())).toList());
		try {
			if (forPublish) {
				return validator.validateForPublish(brandId, content);
			}
			validator.validate(brandId, content);
			return Map.of();
		}
		catch (IllegalArgumentException ex) {
			throw new IllegalStateException(ex.getMessage(), ex);
		}
	}

	private void saveSlots(PackDefinition pack, PackContent content) {
		int order = 1;
		for (PackContent.Slot requested : content.slots()) {
			PackSlot slot = slots.save(PackSlot.of(pack.getPackDefinitionId(), requested.itemCount(), order++));
			odds.saveAll(requested.options().stream()
					.map(o -> PackSlotRarity.of(slot, o.rarityId(), o.weightBp())).toList());
		}
	}

	/** Writes the change first, so the returned version is the one a follow-up call must send. */
	private PackView flushed(PackDefinition pack) {
		definitions.flush();
		return view(pack);
	}

	private PackView view(PackDefinition pack) {
		definitions.flush();
		List<PackSlot> packSlots = slots.findByPackDefinitionIdOrderBySlotOrder(pack.getPackDefinitionId());
		Map<UUID, List<PackSlotRarity>> options = odds
				.findByIdPackSlotIdIn(packSlots.stream().map(PackSlot::getPackSlotId).toList()).stream()
				.collect(Collectors.groupingBy(PackSlotRarity::getPackSlotId));
		Map<UUID, String> names = catalog.rarities(pack.getBrandId());
		List<UUID> order = List.copyOf(names.keySet());
		Map<UUID, Long> counts = templateCounts(pack, options.values().stream().flatMap(List::stream)
				.map(PackSlotRarity::getRarityId).collect(Collectors.toSet()));
		return new PackView(pack, packSlots.stream().map(slot -> new PackView.SlotView(slot,
				options.getOrDefault(slot.getPackSlotId(), List.of()).stream()
						.sorted(Comparator.comparingInt(o -> order.indexOf(o.getRarityId())))
						.map(o -> new PackView.OptionView(o.getRarityId(), names.get(o.getRarityId()), o.getWeightBp(),
								counts.getOrDefault(o.getRarityId(), 0L).intValue()))
						.toList()))
				.toList());
	}

	private Map<UUID, Long> templateCounts(PackDefinition pack, Set<UUID> rarityIds) {
		if (pack.getStatus() == PackDefinitionStatus.PUBLISHED || pack.getStatus() == PackDefinitionStatus.RETIRED) {
			// a frozen template that has since been retired is no longer drawn
			List<PackTemplate> frozen = members.findByIdPackDefinitionId(pack.getPackDefinitionId());
			Set<UUID> published = catalog.stillPublished(pack.getBrandId(),
					frozen.stream().map(PackTemplate::getTemplateId).toList());
			return frozen.stream().filter(t -> published.contains(t.getTemplateId()))
					.collect(Collectors.groupingBy(PackTemplate::getRarityId, Collectors.counting()));
		}
		return catalog.publishedPools(pack.getCollectionId(), rarityIds).entrySet().stream()
				.collect(Collectors.toMap(Map.Entry::getKey, e -> (long) e.getValue().size()));
	}

	private static UUID actor(Authentication authentication) {
		if (authentication instanceof JwtAuthenticationToken jwt) {
			String userId = jwt.getToken().getClaimAsString("user_id");
			if (userId != null && !userId.isBlank()) {
				return UUID.fromString(userId);
			}
		}
		try {
			return UUID.fromString(authentication.getName());
		}
		catch (IllegalArgumentException ex) {
			throw new IllegalStateException("Unable to resolve acting user id from authentication", ex);
		}
	}
}
