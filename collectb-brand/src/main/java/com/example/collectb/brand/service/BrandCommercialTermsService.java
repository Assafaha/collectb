package com.example.collectb.brand.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Currency;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.brand.config.CommercialTermsDefaults;
import com.example.collectb.brand.entity.BrandCommercialTerms;
import com.example.collectb.brand.repository.BrandCommercialTermsRepository;
import com.example.collectb.brand.repository.BrandRepository;

/**
 * Versioned brand commercial terms (decision PK-02): platform admins add versions, a brand's own admins read them, and
 * commerce asks through {@link BrandCommercialTermsPort}.
 */
@Service
public class BrandCommercialTermsService implements BrandCommercialTermsPort {

	private static final Logger log = LoggerFactory.getLogger(BrandCommercialTermsService.class);

	private static final String MAY_READ = "hasAuthority('PLATFORM_BRAND:MANAGE') or "
			+ "@brandScopeAuthorizationService.hasBrandRole(authentication, #brandId, 'BRAND_ADMIN')";

	private final BrandRepository brands;
	private final BrandCommercialTermsRepository repository;
	private final CommercialTermsDefaults defaults;

	public BrandCommercialTermsService(BrandRepository brands, BrandCommercialTermsRepository repository,
			CommercialTermsDefaults defaults) {
		this.brands = brands;
		this.repository = repository;
		this.defaults = defaults;
	}

	@Override
	@Transactional(readOnly = true)
	public CommercialTerms termsAt(UUID brandId, Instant at) {
		requireBrand(brandId);
		return resolve(brandId, at);
	}

	@Override
	@Transactional(readOnly = true)
	public CommercialTerms version(UUID brandId, UUID termsId) {
		return repository.findById(termsId).filter(terms -> terms.getBrandId().equals(brandId))
				.map(BrandCommercialTermsService::toTerms)
				.orElseThrow(() -> new IllegalArgumentException("No terms " + termsId + " for brand " + brandId));
	}

	/** The terms in force now. */
	@PreAuthorize(MAY_READ)
	@Transactional(readOnly = true)
	public CommercialTerms current(UUID brandId) {
		requireBrand(brandId);
		return resolve(brandId, Instant.now());
	}

	/** Every contract version, newest first, including ones not yet in force. */
	@PreAuthorize(MAY_READ)
	@Transactional(readOnly = true)
	public List<CommercialTerms> history(UUID brandId) {
		requireBrand(brandId);
		return repository.findByBrandIdOrderByEffectiveFromDesc(brandId).stream()
				.map(BrandCommercialTermsService::toTerms)
				.toList();
	}

	@PreAuthorize("hasAuthority('PLATFORM_BRAND:MANAGE')")
	@Transactional
	public CommercialTerms addVersion(UUID brandId, NewCommercialTerms request, UUID actingUserId) {
		requireBrand(brandId);
		if (request.platformFeeBps() == null || request.platformFeeBps() < 0 || request.platformFeeBps() > 10_000) {
			throw new IllegalArgumentException("platformFeeBps is required, between 0 and 10000");
		}
		if (request.minimumPayoutMinor() == null || request.minimumPayoutMinor() < 0) {
			throw new IllegalArgumentException("minimumPayoutMinor is required and cannot be negative");
		}
		String currency = requireCurrency(request.payoutCurrency());
		int holdMinutes = request.holdMinutes() == null ? defaults.holdMinutes() : request.holdMinutes();
		CommercialTermsDefaults.requireHold(holdMinutes);
		int reserveDays = request.reserveDays() == null ? defaults.reserveDays() : request.reserveDays();
		CommercialTermsDefaults.requireReserve(reserveDays);
		int reserveBps = request.reserveBps() == null ? defaults.reserveBps() : request.reserveBps();
		CommercialTermsDefaults.requireReserveShare(reserveBps);

		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		Instant effectiveFrom = request.effectiveFrom() == null ? now
				: request.effectiveFrom().truncatedTo(ChronoUnit.MICROS);
		if (effectiveFrom.isBefore(now)) {
			// a backdated version would change the terms of sales already made
			throw new IllegalArgumentException("effectiveFrom cannot be in the past; leave it out to start now");
		}
		if (repository.existsByBrandIdAndEffectiveFrom(brandId, effectiveFrom)) {
			throw duplicate(effectiveFrom);
		}

		BrandCommercialTerms version = new BrandCommercialTerms(brandId, effectiveFrom, holdMinutes,
				request.platformFeeBps(),
				request.payoutSchedule() == null ? defaults.payoutSchedule() : request.payoutSchedule(), currency,
				request.minimumPayoutMinor(), reserveDays, reserveBps,
				actingUserId);
		BrandCommercialTerms saved;
		try {
			saved = repository.saveAndFlush(version);
		}
		catch (DataIntegrityViolationException e) {
			// another request added the same start between the check and the insert
			if (String.valueOf(e.getMessage()).contains("uq_brand_commercial_terms_effective")) {
				throw duplicate(effectiveFrom);
			}
			throw e;
		}
		log.info("Added commercial terms termsId={} brandId={} effectiveFrom={} createdBy={}", saved.getTermsId(),
				brandId, effectiveFrom, actingUserId);
		return toTerms(saved);
	}

	private static CommercialTermsConflictException duplicate(Instant effectiveFrom) {
		return new CommercialTermsConflictException("Terms already start at " + effectiveFrom);
	}

	private CommercialTerms resolve(UUID brandId, Instant at) {
		return repository.findFirstByBrandIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(brandId, at)
				.map(BrandCommercialTermsService::toTerms)
				.orElseGet(() -> new CommercialTerms(brandId, null, null, defaults.holdMinutes(), null,
						defaults.payoutSchedule(), null, null, defaults.reserveDays(), defaults.reserveBps()));
	}

	private void requireBrand(UUID brandId) {
		if (!brands.existsById(brandId)) {
			throw new BrandNotFoundException("No brand for id " + brandId);
		}
	}

	private static String requireCurrency(String code) {
		if (code != null && code.matches("[A-Z]{3}")) {
			try {
				Currency currency = Currency.getInstance(code);
				// XXX, XTS and the metal codes have no minor unit, so nothing can be paid out in them
				if (currency.getDefaultFractionDigits() >= 0) {
					return currency.getCurrencyCode();
				}
			}
			catch (IllegalArgumentException e) {
				// falls through to the message below
			}
		}
		throw new IllegalArgumentException("payoutCurrency is required, an ISO 4217 code such as EUR");
	}

	private static CommercialTerms toTerms(BrandCommercialTerms terms) {
		return new CommercialTerms(terms.getBrandId(), terms.getTermsId(), terms.getEffectiveFrom(),
				terms.getHoldMinutes(), terms.getPlatformFeeBps(), terms.getPayoutSchedule(), terms.getPayoutCurrency(),
				terms.getMinimumPayoutMinor(), terms.getReserveDays(), terms.getReserveBps());
	}
}
