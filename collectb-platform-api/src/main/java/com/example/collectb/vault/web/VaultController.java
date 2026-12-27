package com.example.collectb.vault.web;

import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.adc.service.CardTransferService;
import com.example.collectb.adc.service.VaultItem;
import com.example.collectb.adc.service.VaultQueryService;
import com.example.collectb.brand.service.BrandService;
import com.example.collectb.catalog.service.TemplateSummary;
import com.example.collectb.catalog.service.TemplateSummaryService;
import com.example.collectb.collector.service.CollectorActor;
import com.example.collectb.collector.service.CollectorNotFoundException;
import com.example.collectb.collector.service.CollectorService;

/** The collector's Vault (R-01), composed from the Collector, ADC, Catalog and Brand contexts. */
@RestController
public class VaultController {

	static final int MAX_PAGE_SIZE = 100;

	private final CollectorService collectorService;
	private final VaultQueryService vaultQueryService;
	private final TemplateSummaryService templateSummaryService;
	private final CardTransferService cardTransferService;
	private final BrandService brandService;

	public VaultController(CollectorService collectorService, VaultQueryService vaultQueryService,
			TemplateSummaryService templateSummaryService, CardTransferService cardTransferService,
			BrandService brandService) {
		this.collectorService = collectorService;
		this.vaultQueryService = vaultQueryService;
		this.templateSummaryService = templateSummaryService;
		this.cardTransferService = cardTransferService;
		this.brandService = brandService;
	}

	/** The ADCs the authenticated collector holds. No collector id is accepted, so no other Vault is reachable. */
	@GetMapping("/api/v1/collectors/me/adcs")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:READ')")
	public ResponseEntity<?> myAdcs(Authentication authentication, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size) {
		if (size < 1 || size > MAX_PAGE_SIZE || page < 0 || (long) page * size > Integer.MAX_VALUE) {
			return ResponseEntity.badRequest()
					.body("page must be 0 or more and size between 1 and " + MAX_PAGE_SIZE);
		}
		UUID collectorId = collectorService.getByUserId(CollectorActor.userId(authentication)).getCollectorId();
		Page<VaultItem> holdings = vaultQueryService.holdings(collectorId, page, size);
		Map<UUID, TemplateSummary> templates = templateSummaryService
				.findByIds(holdings.stream().map(VaultItem::templateId).distinct().toList());
		Map<UUID, String> brandNames = brandService
				.namesOf(holdings.stream().map(VaultItem::brandId).distinct().toList());
		return ResponseEntity.ok(VaultPageResponse.from(holdings, templates,
				cardTransferService.standingOf(holdings.stream().map(VaultItem::adcId).toList()), brandNames));
	}

	@ExceptionHandler(CollectorNotFoundException.class)
	public ResponseEntity<String> handleNotFound(CollectorNotFoundException ex) {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ex.getMessage());
	}
}
