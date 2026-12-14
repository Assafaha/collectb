package com.example.collectb.brandportal.web;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.commerce.model.PayoutLedger;
import com.example.collectb.commerce.service.PayoutLedgerService;

/** A brand's read-only view of what it is owed (PK-41). Who may see it is decided on the service. */
@RestController
public class BrandPayoutLedgerController {

	private static final int MAX_PAGE_SIZE = 100;
	private static final int MAX_PAGE = 100_000;

	private final PayoutLedgerService payouts;

	public BrandPayoutLedgerController(PayoutLedgerService payouts) {
		this.payouts = payouts;
	}

	@GetMapping("/api/v1/brands/{brandId}/payout-ledger")
	public PayoutLedger ledger(@PathVariable UUID brandId, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size) {
		return payouts.ledger(brandId, Math.clamp(page, 0, MAX_PAGE), Math.clamp(size, 1, MAX_PAGE_SIZE));
	}
}
