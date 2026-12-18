package com.example.collectb.pack;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.example.collectb.adc.service.EditionAllocationService;

/** Brands, published templates with serial stock, and tokens for the pack tests. */
public final class PackFixtures {

	private final JdbcTemplate jdbc;
	private final EditionAllocationService editions;
	private final List<UUID> brands = new ArrayList<>();
	private final List<UUID> users = new ArrayList<>();

	public PackFixtures(JdbcTemplate jdbc, EditionAllocationService editions) {
		this.jdbc = jdbc;
		this.editions = editions;
	}

	public record Actor(UUID userId, UUID brandId, String role) {

		/** The role's pack, rarity and template permissions as the seed grants them. */
		List<GrantedAuthority> authorities() {
			List<String> actions = new ArrayList<>(List.of("READ"));
			if (!role.equals("BRAND_VIEWER")) {
				actions.addAll(List.of("CREATE", "UPDATE", "DELETE", "SUBMIT_FOR_REVIEW", "WITHDRAW_FROM_REVIEW"));
			}
			if (role.equals("BRAND_ADMIN")) {
				actions.addAll(List.of("APPROVE", "PUBLISH", "RETIRE"));
			}
			List<String> permissions = new ArrayList<>(actions.stream().map(a -> "PACK:" + a).toList());
			permissions.addAll(List.of("RARITY:READ", "TEMPLATE:READ"));
			if (!role.equals("BRAND_VIEWER")) {
				permissions.addAll(List.of("TEMPLATE:CREATE", "TEMPLATE:UPDATE"));
			}
			if (role.equals("BRAND_ADMIN")) {
				permissions.addAll(List.of("RARITY:CREATE", "RARITY:UPDATE", "RARITY:DELETE"));
			}
			return permissions.stream().<GrantedAuthority>map(SimpleGrantedAuthority::new).toList();
		}

		private Map<String, Object> claims(String authStrength) {
			var claims = new java.util.HashMap<String, Object>();
			claims.put("user_id", userId.toString());
			claims.put("scopes", List.of(Map.of("role", role, "scope_type", "BRAND", "scope_id", brandId.toString())));
			if (authStrength != null) {
				claims.put("auth_strength", authStrength);
				claims.put("mfa_at", java.time.Instant.now().getEpochSecond());
			}
			return claims;
		}

		JwtAuthenticationToken authentication(String authStrength) {
			Jwt token = Jwt.withTokenValue("test").header("alg", "none").subject(userId.toString())
					.issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300))
					.claims(c -> c.putAll(claims(authStrength))).build();
			return new JwtAuthenticationToken(token, authorities());
		}

		public RequestPostProcessor http(String authStrength) {
			return jwt().jwt(builder -> builder.subject(userId.toString())
					.claims(c -> c.putAll(claims(authStrength)))).authorities(authorities());
		}
	}

	public UUID user() {
		UUID id = UUID.randomUUID();
		jdbc.update("INSERT INTO platform_user (user_id, email, display_name) VALUES (?, ?, 'Pack test')", id,
				"pack-" + id + "@example.test");
		users.add(id);
		return id;
	}

	public Actor actor(UUID brandId, String role) {
		return new Actor(user(), brandId, role);
	}

	public UUID brand() {
		UUID id = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO brand (brand_id, brand_code, name, license_status, created_by_user_id)
				VALUES (?, ?, ?, 'ACTIVE', ?)
				""", id, "pk-" + id, "pk-" + id, user());
		brands.add(id);
		return id;
	}

	public UUID collection(UUID brandId, String status) {
		UUID id = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO collection (collection_id, brand_id, collection_code, name, release_status,
					created_by_user_id)
				VALUES (?, ?, ?, 'Pack test', ?, ?)
				""", id, brandId, "c-" + id, status, user());
		return id;
	}

	/** The brand's rarity of this name, added above the others if it is new. */
	public UUID rarity(UUID brandId, String name) {
		jdbc.update("""
				INSERT INTO rarity (brand_id, name, sort_order)
				SELECT ?, ?, coalesce(max(sort_order), 0) + 1 FROM rarity WHERE brand_id = ?
				ON CONFLICT (brand_id, lower(name)) DO NOTHING
				""", brandId, name, brandId);
		return jdbc.queryForObject("SELECT rarity_id FROM rarity WHERE brand_id = ? AND name = ?", UUID.class,
				brandId, name);
	}

	/** A "Common" template of the collection's brand, with {@code stock} free serials. */
	public UUID template(UUID collectionId, String status, int stock) {
		UUID brandId = jdbc.queryForObject("SELECT brand_id FROM collection WHERE collection_id = ?", UUID.class,
				collectionId);
		return template(collectionId, status, stock, rarity(brandId, "Common"));
	}

	public UUID template(UUID collectionId, String status, int stock, UUID rarityId) {
		UUID id = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO collectible_template (template_id, collection_id, template_code, display_name, edition_size,
					metadata_schema_version, metadata_uri, publish_status, created_by_user_id, rarity_id)
				VALUES (?, ?, ?, 'Pack test', 10, '1.0', 's3://bucket/t.json', ?, ?, ?)
				""", id, collectionId, "t-" + id, status, user(), rarityId);
		if (stock > 0) {
			editions.provisionEdition(id, stock);
		}
		return id;
	}

	/** A slot of a hand-made pack: it draws {@code cards} from exactly these templates. */
	public record Slot(int cards, UUID... pool) {
	}

	/**
	 * Inserts a pack definition in the given state, with its frozen templates. Every slot gets a rarity of its own at
	 * 100%, so that its pool is exactly the templates named.
	 */
	public UUID pack(UUID brandId, UUID collectionId, String status, Instant starts, Instant ends, Slot... slots) {
		UUID packId = UUID.randomUUID();
		UUID author = user();
		boolean approved = List.of("APPROVED", "PUBLISHED", "RETIRED").contains(status);
		boolean published = List.of("PUBLISHED", "RETIRED").contains(status);
		boolean retired = "RETIRED".equals(status);
		UUID reviewer = approved ? user() : null;
		java.sql.Timestamp now = java.sql.Timestamp.from(Instant.now());
		// a caller that adds its slots by hand passes none here; they add up to one card
		int cards = slots.length == 0 ? 1 : java.util.Arrays.stream(slots).mapToInt(Slot::cards).sum();
		// the table insists that the approval, publication and retirement columns match the status
		jdbc.update("""
				INSERT INTO pack_definition (pack_definition_id, brand_id, collection_id, card_count, name, price_minor,
					currency, sale_starts_at, sale_ends_at, status, created_by_user_id, updated_by_user_id,
					approved_by_user_id, approved_at, published_by_user_id, published_at,
					retired_by_user_id, retired_at)
				VALUES (?, ?, ?, ?, 'Fixture pack', 499, 'USD', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
				""", packId, brandId, collectionId, cards,
				starts == null ? null : java.sql.Timestamp.from(starts),
				ends == null ? null : java.sql.Timestamp.from(ends), status, author, author,
				reviewer, approved ? now : null, published ? reviewer : null, published ? now : null,
				retired ? reviewer : null, retired ? now : null);
		int order = 1;
		for (Slot slot : slots) {
			UUID slotId = UUID.randomUUID();
			UUID rarityId = rarity(brandId, "r-" + slotId);
			jdbc.update("INSERT INTO pack_slot (pack_slot_id, pack_definition_id, slot_order, item_count) "
					+ "VALUES (?, ?, ?, ?)", slotId, packId, order++, slot.cards());
			jdbc.update("INSERT INTO pack_slot_rarity (pack_slot_id, rarity_id, weight_bp) VALUES (?, ?, 10000)",
					slotId, rarityId);
			for (UUID templateId : slot.pool()) {
				jdbc.update("INSERT INTO pack_template (pack_definition_id, template_id, rarity_id) VALUES (?, ?, ?)",
						packId, templateId, rarityId);
			}
		}
		return packId;
	}

	public void cleanUp() {
		for (UUID brandId : brands) {
			jdbc.update("DELETE FROM purchase_order WHERE brand_id = ?", brandId);
			String templates = "SELECT t.template_id FROM collectible_template t JOIN collection c "
					+ "ON c.collection_id = t.collection_id WHERE c.brand_id = ?";
			jdbc.update("DELETE FROM edition_serial WHERE template_id IN (" + templates + ")", brandId);
			jdbc.update("DELETE FROM edition_counter WHERE template_id IN (" + templates + ")", brandId);
			// the records are write-once, so the test removes them the way only a table owner could
			String packs = "SELECT pack_id FROM pack WHERE brand_id = '" + brandId + "'";
			PackRecordForger.run(jdbc, "DELETE FROM pack_draw WHERE pack_id IN (" + packs + ")",
					"DELETE FROM pack_slot_item WHERE pack_id IN (" + packs + ")",
					"DELETE FROM pack WHERE brand_id = '" + brandId + "'");
			jdbc.update("DELETE FROM pack_definition WHERE brand_id = ?", brandId);
			jdbc.update("DELETE FROM collectible_template WHERE template_id IN (" + templates + ")", brandId);
			jdbc.update("DELETE FROM collection WHERE brand_id = ?", brandId);
			jdbc.update("DELETE FROM brand WHERE brand_id = ?", brandId);
		}
		users.forEach(id -> jdbc.update("DELETE FROM platform_user WHERE user_id = ?", id));
		brands.clear();
		users.clear();
	}
}
