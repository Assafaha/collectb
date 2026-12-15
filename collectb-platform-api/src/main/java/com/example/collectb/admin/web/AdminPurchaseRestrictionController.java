package com.example.collectb.admin.web;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.catalog.service.CatalogActor;
import com.example.collectb.commerce.service.PurchaseBlockRuleNotFoundException;
import com.example.collectb.commerce.service.PurchaseBlockRuleView;
import com.example.collectb.commerce.service.PurchaseRestrictionService;

/** The places where packs are not sold (PK-63). Who may use it is decided on {@link PurchaseRestrictionService}. */
@RestController
public class AdminPurchaseRestrictionController {

	public record BlockRequest(String country, String region, String note) {
	}

	public record Restrictions(int minimumAge, List<PurchaseBlockRuleView> blocked) {
	}

	private final PurchaseRestrictionService restrictions;

	public AdminPurchaseRestrictionController(PurchaseRestrictionService restrictions) {
		this.restrictions = restrictions;
	}

	@GetMapping("/api/v1/admin/purchase-restrictions")
	public Restrictions get() {
		return new Restrictions(restrictions.minimumAge(), restrictions.list());
	}

	@PostMapping("/api/v1/admin/purchase-restrictions/blocked")
	public ResponseEntity<PurchaseBlockRuleView> block(@RequestBody BlockRequest request,
			Authentication authentication) {
		return ResponseEntity.status(HttpStatus.CREATED).body(restrictions.block(request.country(),
				request.region(), request.note(), CatalogActor.userId(authentication)));
	}

	@DeleteMapping("/api/v1/admin/purchase-restrictions/blocked/{ruleId}")
	public ResponseEntity<Void> unblock(@PathVariable UUID ruleId, Authentication authentication) {
		restrictions.unblock(ruleId, CatalogActor.userId(authentication));
		return ResponseEntity.noContent().build();
	}

	@ExceptionHandler(PurchaseBlockRuleNotFoundException.class)
	public ResponseEntity<String> handleNotFound(PurchaseBlockRuleNotFoundException ex) {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ex.getMessage());
	}

	@ExceptionHandler(IllegalArgumentException.class)
	public ResponseEntity<String> handleBadRequest(IllegalArgumentException ex) {
		return ResponseEntity.badRequest().body(ex.getMessage());
	}
}
