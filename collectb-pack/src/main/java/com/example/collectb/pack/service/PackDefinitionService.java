package com.example.collectb.pack.service;

import java.util.List;
import java.util.Map;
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
import com.example.collectb.pack.entity.PackSlotTemplate;
import com.example.collectb.pack.model.PackDefinitionStatus;
import com.example.collectb.pack.repository.PackDefinitionRepository;
import com.example.collectb.pack.repository.PackSlotRepository;
import com.example.collectb.pack.repository.PackSlotTemplateRepository;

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
	private final PackSlotTemplateRepository members;
	private final PackContentValidator validator;
	private final PackBrandPolicy brandPolicy;

	public PackDefinitionService(PackDefinitionRepository definitions, PackSlotRepository slots,
			PackSlotTemplateRepository members, PackContentValidator validator, PackBrandPolicy brandPolicy) {
		this.definitions = definitions;
		this.slots = slots;
		this.members = members;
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
		PackDefinition pack = definitions.save(PackDefinition.draft(brandId, content.name(), content.priceMinor(),
				content.currency(), content.saleStartsAt(), content.saleEndsAt(), actor(authentication)));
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
				content.saleEndsAt(), actor(authentication));
		definitions.flush();
		members.deleteByPackDefinitionId(packId);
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
		requireStillValid(brandId, pack, true);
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

	/** Stored content that no longer passes is a conflict with the current state, not a bad request. */
	private void requireStillValid(UUID brandId, PackDefinition pack, boolean forPublish) {
		PackView view = view(pack);
		PackContent content = new PackContent(pack.getName(), pack.getPriceMinor(), pack.getCurrency(),
				pack.getSaleStartsAt(), pack.getSaleEndsAt(), view.slots().stream()
						.map(s -> new PackContent.Slot(s.slot().getRarity(), s.slot().getItemCount(), s.templateIds()))
						.toList());
		try {
			if (forPublish) {
				validator.validateForPublish(brandId, content);
			}
			else {
				validator.validate(brandId, content);
			}
		}
		catch (IllegalArgumentException ex) {
			throw new IllegalStateException(ex.getMessage(), ex);
		}
	}

	private void saveSlots(PackDefinition pack, PackContent content) {
		int order = 1;
		for (PackContent.Slot requested : content.slots()) {
			PackSlot slot = slots.save(PackSlot.fixedCount(pack.getPackDefinitionId(), requested.rarity(),
					requested.itemCount(), order++));
			members.saveAll(requested.templateIds().stream().map(id -> PackSlotTemplate.of(slot, id)).toList());
		}
	}

	/** Writes the change first, so the returned version is the one a follow-up call must send. */
	private PackView flushed(PackDefinition pack) {
		definitions.flush();
		return view(pack);
	}

	private PackView view(PackDefinition pack) {
		definitions.flush();
		Map<UUID, List<UUID>> pools = members.findByPackDefinitionId(pack.getPackDefinitionId()).stream()
				.collect(Collectors.groupingBy(PackSlotTemplate::getPackSlotId,
						Collectors.mapping(PackSlotTemplate::getTemplateId, Collectors.toList())));
		return new PackView(pack, slots.findByPackDefinitionIdOrderBySlotOrder(pack.getPackDefinitionId()).stream()
				.map(slot -> new PackView.SlotView(slot, pools.getOrDefault(slot.getPackSlotId(), List.of())))
				.toList());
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
