package com.example.collectb.brand.web;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.brand.service.BrandCommercialTermsService;
import com.example.collectb.brand.service.BrandNotFoundException;

/**
 * A brand admin's read-only view of their brand's commercial terms. The path sits under the public
 * {@code GET /api/v1/brands/**} matcher, so access rests on the method security of the service.
 */
@RestController
public class BrandCommercialTermsController {

	private final BrandCommercialTermsService service;

	public BrandCommercialTermsController(BrandCommercialTermsService service) {
		this.service = service;
	}

	@GetMapping("/api/v1/brands/{brandId}/commercial-terms")
	public CommercialTermsResponse terms(@PathVariable UUID brandId) {
		return new CommercialTermsResponse(service.current(brandId), service.history(brandId));
	}

	@ExceptionHandler(BrandNotFoundException.class)
	public ResponseEntity<String> handleNotFound(BrandNotFoundException ex) {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ex.getMessage());
	}
}
