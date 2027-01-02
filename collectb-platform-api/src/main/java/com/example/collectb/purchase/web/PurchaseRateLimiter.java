package com.example.collectb.purchase.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.example.collectb.web.RequestRateLimiter;

/** How often one account may start or pay for a checkout, which failed attempts would otherwise do without limit. */
@Component
class PurchaseRateLimiter extends RequestRateLimiter {

	PurchaseRateLimiter(@Value("${collectb.commerce.api.requests-per-minute:20}") int limit) {
		super(limit);
	}
}
