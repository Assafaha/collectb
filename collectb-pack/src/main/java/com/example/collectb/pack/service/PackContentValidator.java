package com.example.collectb.pack.service;

import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.example.collectb.pack.service.PackSlotTemplatePolicy.TemplateEligibility;

/**
 * The rules a pack's content must meet. They run when content is written and again at submit, approve and publish,
 * because templates can be retired in between. Stock is checked at publish only, and is a snapshot: checkout stays
 * authoritative. Every failure is an {@link IllegalArgumentException}.
 */
@Component
public class PackContentValidator {

	private static final int MAX_SLOTS = 20;
	private static final int MAX_POOL_SIZE = 500;
	private static final int MAX_RARITY_LENGTH = 50;

	private final PackSlotTemplatePolicy templatePolicy;
	private final Set<String> allowedCurrencies;
	private final int maxPackSize;

	public PackContentValidator(PackSlotTemplatePolicy templatePolicy,
			@Value("${collectb.pack.allowed-currencies:USD}") Set<String> allowedCurrencies,
			@Value("${collectb.pack.max-size:50}") int maxPackSize) {
		this.templatePolicy = templatePolicy;
		this.allowedCurrencies = allowedCurrencies;
		this.maxPackSize = maxPackSize;
	}

	public void validate(UUID brandId, PackContent content) {
		check(brandId, content, false);
	}

	/** The content rules plus: the sale has not already ended and every slot could be filled right now. */
	public void validateForPublish(UUID brandId, PackContent content) {
		if (content.saleEndsAt() != null && !content.saleEndsAt().isAfter(Instant.now())) {
			throw new IllegalArgumentException("sale end is in the past");
		}
		check(brandId, content, true);
	}

	private void check(UUID brandId, PackContent content, boolean requireStock) {
		if (content.currency() == null || !allowedCurrencies.contains(content.currency().toUpperCase(Locale.ROOT))
				|| !content.currency().equals(content.currency().toUpperCase(Locale.ROOT))) {
			throw new IllegalArgumentException("currency must be one of " + allowedCurrencies);
		}
		if (content.slots() == null || content.slots().isEmpty() || content.slots().size() > MAX_SLOTS) {
			throw new IllegalArgumentException("a pack needs between 1 and " + MAX_SLOTS + " slots");
		}
		Set<UUID> all = new LinkedHashSet<>();
		long packSize = 0;
		for (PackContent.Slot slot : content.slots()) {
			if (slot == null || slot.itemCount() < 1) {
				throw new IllegalArgumentException("every slot needs an item count of at least 1");
			}
			if (slot.rarity() != null && slot.rarity().strip().length() > MAX_RARITY_LENGTH) {
				throw new IllegalArgumentException("rarity must not exceed " + MAX_RARITY_LENGTH + " characters");
			}
			if (slot.templateIds() == null || slot.templateIds().size() > MAX_POOL_SIZE
					|| new HashSet<>(slot.templateIds()).size() < slot.itemCount()) {
				throw new IllegalArgumentException("every slot needs at least as many different templates as cards"
						+ " and at most " + MAX_POOL_SIZE);
			}
			for (UUID templateId : slot.templateIds()) {
				if (templateId == null || !all.add(templateId)) {
					throw new IllegalArgumentException("a template may appear only once in a pack");
				}
			}
			packSize += slot.itemCount();
		}
		if (packSize > maxPackSize) {
			throw new IllegalArgumentException("a pack holds at most " + maxPackSize + " cards");
		}
		var eligibility = templatePolicy.evaluate(brandId, all);
		for (UUID templateId : all) {
			TemplateEligibility result = eligibility.get(templateId);
			if (result == TemplateEligibility.NOT_PUBLISHED) {
				throw new IllegalArgumentException("template " + templateId + " is not published");
			}
			if (result != TemplateEligibility.ELIGIBLE && result != TemplateEligibility.SOLD_OUT) {
				throw new IllegalArgumentException("template " + templateId + " is not available");
			}
		}
		if (requireStock) {
			for (PackContent.Slot slot : content.slots()) {
				long inStock = slot.templateIds().stream()
						.filter(id -> eligibility.get(id) == TemplateEligibility.ELIGIBLE).count();
				if (inStock < slot.itemCount()) {
					throw new IllegalArgumentException("a slot cannot be filled: not enough templates have stock");
				}
			}
		}
	}
}
