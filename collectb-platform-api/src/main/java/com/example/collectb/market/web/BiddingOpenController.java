package com.example.collectb.market.web;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Tells a visitor who is not signed in that cards can be bid for: 204 here, 404 where bidding is switched off. */
@RestController
@ConditionalOnProperty(name = "collectb.market.enabled", havingValue = "true")
public class BiddingOpenController {

	@GetMapping("/api/v1/catalog/bidding")
	public ResponseEntity<Void> open() {
		return ResponseEntity.noContent().build();
	}
}
