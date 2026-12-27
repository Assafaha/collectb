package com.example.collectb.market.web;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.example.collectb.adc.service.CardNotFoundException;
import com.example.collectb.adc.service.CardNotMovableException;
import com.example.collectb.collector.service.CollectorNotFoundException;
import com.example.collectb.commerce.service.BuyerNotEligibleException;
import com.example.collectb.commerce.service.BuyerRestrictedException;
import com.example.collectb.commerce.service.NoSellerPayoutException;
import com.example.collectb.commerce.service.TradeNotAllowedException;
import com.example.collectb.commerce.service.TradeNotFoundException;
import com.example.collectb.commerce.service.TradeStateException;
import com.example.collectb.market.MarketException;
import com.example.collectb.market.service.BidLimitException;

/** Fixed sentences for the collector; nothing of the cause that carries an id. */
@RestControllerAdvice(basePackageClasses = MarketErrors.class)
class MarketErrors {

	static ResponseEntity<String> tooMany() {
		return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).header(HttpHeaders.RETRY_AFTER, "60")
				.body("Too many requests. Try again in a minute.");
	}

	@ExceptionHandler(MarketException.class)
	ResponseEntity<String> market(MarketException ex) {
		return ResponseEntity.status(ex.status()).body(ex.getMessage());
	}

	@ExceptionHandler(TradeNotAllowedException.class)
	ResponseEntity<String> notSellable() {
		return ResponseEntity.status(HttpStatus.CONFLICT).body("This card cannot be bought right now.");
	}

	@ExceptionHandler({ BidLimitException.class, CardNotMovableException.class, TradeStateException.class,
			NoSellerPayoutException.class })
	ResponseEntity<String> conflict(RuntimeException ex) {
		return ResponseEntity.status(HttpStatus.CONFLICT).body(ex.getMessage());
	}

	@ExceptionHandler({ CardNotFoundException.class, CollectorNotFoundException.class, TradeNotFoundException.class })
	ResponseEntity<String> notFound(RuntimeException ex) {
		return ResponseEntity.status(HttpStatus.NOT_FOUND)
				.body(ex instanceof CardNotFoundException ? ex.getMessage() : "Not found");
	}

	@ExceptionHandler(BuyerRestrictedException.class)
	ResponseEntity<String> restricted(BuyerRestrictedException ex) {
		return ResponseEntity.status(HttpStatus.FORBIDDEN).body(switch (ex.reason()) {
			case AGE_UNCONFIRMED -> "Confirm your birth date in Account to buy and sell cards.";
			case UNDERAGE -> "Only adults can buy and sell cards.";
			case LOCATION_UNKNOWN -> "Add your country in Account to buy and sell cards.";
			case LOCATION_BLOCKED -> "Buying and selling cards is not available where you are.";
		});
	}

	@ExceptionHandler(BuyerNotEligibleException.class)
	ResponseEntity<String> notEligible() {
		return ResponseEntity.status(HttpStatus.FORBIDDEN).body("This account cannot buy or sell cards.");
	}
}
