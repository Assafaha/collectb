package com.example.collectb.commerce.service;

import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.commerce.entity.PurchaseBlockRule;
import com.example.collectb.commerce.repository.PurchaseBlockRuleRepository;

/**
 * Who may buy by age and place (PK-63, PK-06): the buyer must have confirmed a birth date that makes them at least the
 * minimum age, and their country, and for the US their state, must not be on the block list. What the buyer says about
 * themselves is not verified. The list is editable by platform admins only, and empty until counsel names places.
 */
@Service
public class PurchaseRestrictionService {

	private static final Set<String> COUNTRIES = Set.of(Locale.getISOCountries());

	private final PurchaseBlockRuleRepository rules;
	private final int minimumAge;

	public PurchaseRestrictionService(PurchaseBlockRuleRepository rules,
			@Value("${collectb.commerce.purchase.min-age:18}") int minimumAge) {
		this.rules = rules;
		this.minimumAge = minimumAge;
	}

	/** What the collector declared; null where they have not. */
	public record Facts(LocalDate birthDate, String country, String region) {
	}

	/** Why this buyer may not buy, if they may not. */
	@Transactional(readOnly = true)
	public Optional<BuyerRestrictedException.Reason> refusalFor(Facts facts) {
		if (facts.birthDate() == null) {
			return Optional.of(BuyerRestrictedException.Reason.AGE_UNCONFIRMED);
		}
		if (Period.between(facts.birthDate(), LocalDate.now(ZoneOffset.UTC)).getYears() < minimumAge) {
			return Optional.of(BuyerRestrictedException.Reason.UNDERAGE);
		}
		if (facts.country() == null) {
			return Optional.of(BuyerRestrictedException.Reason.LOCATION_UNKNOWN);
		}
		boolean blocked = rules.existsByCountryAndRegionIsNullAndRemovedAtIsNull(facts.country())
				|| (facts.region() != null
						&& rules.existsByCountryAndRegionAndRemovedAtIsNull(facts.country(), facts.region()));
		return blocked ? Optional.of(BuyerRestrictedException.Reason.LOCATION_BLOCKED) : Optional.empty();
	}

	public int minimumAge() {
		return minimumAge;
	}

	@PreAuthorize("hasAuthority('PURCHASE_RESTRICTION:MANAGE')")
	@Transactional(readOnly = true)
	public List<PurchaseBlockRuleView> list() {
		return rules.findByRemovedAtIsNullOrderByCountryAscRegionAsc().stream().map(PurchaseRestrictionService::view)
				.toList();
	}

	/** Blocks a country, or with {@code region} one US state. Blocking what is already blocked changes nothing. */
	@PreAuthorize("hasAuthority('PURCHASE_RESTRICTION:MANAGE') and @refundStepUpPolicy.hasRecentStepUp(authentication)")
	@Transactional
	public PurchaseBlockRuleView block(String country, String region, String note, UUID actorUserId) {
		String code = country == null ? "" : country.trim().toUpperCase(Locale.ROOT);
		if (!COUNTRIES.contains(code)) {
			throw new IllegalArgumentException("country must be a two-letter ISO country code");
		}
		String state = region == null || region.isBlank() ? null : region.trim().toUpperCase(Locale.ROOT);
		if (state != null && (!"US".equals(code) || !state.matches("[A-Z]{2}"))) {
			throw new IllegalArgumentException("region is a two-letter US state code and needs country US");
		}
		if (note != null && note.length() > 500) {
			throw new IllegalArgumentException("note is at most 500 characters");
		}
		var existing = rules.findByRemovedAtIsNullOrderByCountryAscRegionAsc().stream()
				.filter(rule -> rule.getCountry().equals(code) && java.util.Objects.equals(rule.getRegion(), state))
				.findFirst();
		if (existing.isPresent()) {
			return view(existing.get());
		}
		return view(rules.saveAndFlush(new PurchaseBlockRule(code, state, note, actorUserId)));
	}

	/** Lifts a block. The rule stays on record as removed. */
	@PreAuthorize("hasAuthority('PURCHASE_RESTRICTION:MANAGE') and @refundStepUpPolicy.hasRecentStepUp(authentication)")
	@Transactional
	public void unblock(UUID ruleId, UUID actorUserId) {
		PurchaseBlockRule rule = rules.findById(ruleId).filter(PurchaseBlockRule::isActive)
				.orElseThrow(PurchaseBlockRuleNotFoundException::new);
		rule.remove(actorUserId);
	}

	private static PurchaseBlockRuleView view(PurchaseBlockRule rule) {
		return new PurchaseBlockRuleView(rule.getRuleId(), rule.getCountry(), rule.getRegion(), rule.getNote(),
				rule.getCreatedAt());
	}
}
