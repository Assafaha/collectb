package com.example.collectb.issuance;

import java.util.Optional;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.adc.service.DirectIssuanceService;
import com.example.collectb.adc.service.DirectIssuanceService.Issuance;
import com.example.collectb.adc.service.DirectIssuanceService.Result;
import com.example.collectb.adc.service.IssuableTemplatePort;
import com.example.collectb.adc.service.IssuanceAuthorityPolicy;
import com.example.collectb.adc.service.IssuanceRecipientPolicy;
import com.example.collectb.audit.model.AuditAction;
import com.example.collectb.audit.model.AuditActor;
import com.example.collectb.audit.model.AuditEvent;
import com.example.collectb.audit.model.AuditOutcome;
import com.example.collectb.audit.model.AuditState;
import com.example.collectb.audit.service.AuditWriter;
import com.example.collectb.identity.security.AuditActors;
import com.example.collectb.outbox.model.CorrelationId;

/**
 * What a brand can do about issuing a card directly to a collector (A-12): issue it, try a failed one again, or give it
 * up. Each call is one transaction that checks the caller, changes the card and writes its event and audit entry. It only
 * records what is wanted: {@link IssuanceOrchestrator} talks to custody and the chain afterwards, so a card that is
 * accepted here is not issued yet.
 *
 * <p>Off unless {@code collectb.issuance.enabled}, like the job, so nothing is accepted that no job would finish.
 */
@Service
@ConditionalOnProperty(name = "collectb.issuance.enabled", havingValue = "true")
public class IssuanceCommandService {

	private final DirectIssuanceService issuances;
	private final IssuanceAuthorityPolicy authority;
	private final IssuableTemplatePort templates;
	private final IssuanceRecipientPolicy recipients;
	private final IssuanceEvents events;
	private final AuditWriter audit;

	public IssuanceCommandService(DirectIssuanceService issuances, IssuanceAuthorityPolicy authority,
			IssuableTemplatePort templates, IssuanceRecipientPolicy recipients, IssuanceEvents events, AuditWriter audit) {
		this.issuances = issuances;
		this.authority = authority;
		this.templates = templates;
		this.recipients = recipients;
		this.events = events;
		this.audit = audit;
	}

	/**
	 * Issues a card of the template to the collector. The same key from the same user for the same brand returns the
	 * same card, also after the template was retired.
	 *
	 * @throws AccessDeniedException the caller may not issue for this brand
	 * @throws com.example.collectb.adc.service.BrandNotActiveException the brand is suspended or revoked
	 * @throws com.example.collectb.adc.service.IdempotencyKeyConflictException the key was used for something else
	 * @throws com.example.collectb.adc.service.TemplateNotIssuableException the template is not published, or is not the brand's
	 * @throws com.example.collectb.adc.service.RecipientNotFoundException there is no such collector
	 * @throws com.example.collectb.adc.service.RecipientIneligibleException the collector may not receive a card
	 * @throws com.example.collectb.adc.service.EditionSoldOutException no serial is left
	 */
	@Transactional
	public Result issue(UUID brandId, UUID templateId, UUID collectorId, String idempotencyKey,
			Authentication authentication) {
		authority.requireMayIssue(brandId, authentication);
		UUID userId = userId(authentication);
		Optional<Issuance> earlier = issuances.findByRequest(brandId, userId, idempotencyKey, templateId, collectorId);
		if (earlier.isPresent()) {
			return new Result(earlier.get(), false, null);
		}
		templates.requireIssuable(templateId, brandId);
		recipients.requireEligible(collectorId);
		Result result = issuances.issue(brandId, userId, idempotencyKey, templateId, collectorId,
				CorrelationId.currentOrNew());
		if (result.changed()) {
			events.requested(result.issuance());
			record(AuditAction.ADC_ISSUANCE_REQUESTED, result, authentication);
		}
		return result;
	}

	/**
	 * Tries a failed issuance again, for the same collector and with the same serial.
	 *
	 * @param attempt the failed attempt the caller saw
	 * @throws com.example.collectb.adc.service.IssuanceNotFoundException the brand has no such direct issuance
	 * @throws com.example.collectb.adc.service.IssuanceConflictException it has not failed
	 */
	@Transactional
	public Result retry(UUID brandId, UUID adcId, int attempt, Authentication authentication) {
		authority.requireMayIssue(brandId, authentication);
		recipients.requireEligible(issuances.get(brandId, adcId).collectorId());
		Result result = issuances.retry(adcId, attempt, CorrelationId.currentOrNew());
		if (result.changed()) {
			events.retried(result.issuance());
			record(AuditAction.ADC_ISSUANCE_RETRIED, result, authentication);
		}
		return result;
	}

	/**
	 * Gives up an issuance that has not reached the chain or failed there. The serial is free again.
	 *
	 * @throws com.example.collectb.adc.service.IssuanceNotFoundException no such direct issuance
	 * @throws com.example.collectb.adc.service.IssuanceConflictException the card is issued or on its way
	 */
	@Transactional
	public Result cancel(UUID brandId, UUID adcId, Authentication authentication) {
		authority.requireMayCancel(brandId, authentication);
		issuances.get(brandId, adcId);
		Result result = issuances.cancel(adcId);
		if (result.changed()) {
			events.cancelled(result.issuance());
			record(AuditAction.ADC_ISSUANCE_CANCELLED, result, authentication);
		}
		return result;
	}

	private void record(AuditAction action, Result result, Authentication authentication) {
		Issuance now = result.issuance();
		Issuance before = result.before();
		AuditState after = state(now);
		if (before == null) {
			after = after.and("templateId", now.templateId().toString()).and("collectorId", now.collectorId().toString());
		}
		audit.record(AuditEvent.of(action, AuditOutcome.SUCCESS, AuditActors.of(authentication)).on("ADC", now.adcId())
				.inBrand(now.brandId()).changed(before == null ? null : state(before), after));
	}

	private static AuditState state(Issuance issuance) {
		return AuditState.of("status", issuance.status().name()).and("attempt", String.valueOf(issuance.attempt()));
	}

	private static UUID userId(Authentication authentication) {
		AuditActor actor = AuditActors.of(authentication);
		if (actor.type() != AuditActor.Type.USER) {
			throw new AccessDeniedException("Only a signed-in user can issue a card");
		}
		return UUID.fromString(actor.id());
	}
}
