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

	/** A template with {@code stock} free serials. */
	public UUID template(UUID collectionId, String status, int stock) {
		UUID id = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO collectible_template (template_id, collection_id, template_code, display_name, edition_size,
					metadata_schema_version, metadata_uri, publish_status, created_by_user_id)
				VALUES (?, ?, ?, 'Pack test', 10, '1.0', 's3://bucket/t.json', ?, ?)
				""", id, collectionId, "t-" + id, status, user());
		if (stock > 0) {
			editions.provisionEdition(id, stock);
		}
		return id;
	}

	public void cleanUp() {
		for (UUID brandId : brands) {
			jdbc.update("DELETE FROM purchase_order WHERE brand_id = ?", brandId);
			String templates = "SELECT t.template_id FROM collectible_template t JOIN collection c "
					+ "ON c.collection_id = t.collection_id WHERE c.brand_id = ?";
			jdbc.update("DELETE FROM edition_serial WHERE template_id IN (" + templates + ")", brandId);
			jdbc.update("DELETE FROM edition_counter WHERE template_id IN (" + templates + ")", brandId);
			jdbc.update("DELETE FROM pack WHERE brand_id = ?", brandId);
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
