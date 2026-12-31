package com.example.collectb.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.audit.model.AuditAction;
import com.example.collectb.audit.model.AuditActor;
import com.example.collectb.audit.model.AuditEvent;
import com.example.collectb.audit.model.AuditOutcome;
import com.example.collectb.audit.model.AuditState;
import com.example.collectb.audit.service.AuditWriter;
import com.example.collectb.identity.model.AccountStatus;
import com.example.collectb.identity.model.ActorType;
import com.example.collectb.identity.security.BrandScopeAuthorizationService;
import com.example.collectb.identity.security.PlatformUserPrincipal;
import com.jayway.jsonpath.JsonPath;

/** E-05: who may read the audit log, what they see of it, and that reading it is recorded. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class AuditEventControllerIT {

	private static final String URL = "/api/v1/audit-events";

	@Autowired
	private MockMvc mvc;
	@Autowired
	private AuditWriter audit;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private BrandScopeAuthorizationService scopes;

	private final UUID reader = UUID.randomUUID();
	private final UUID actor = UUID.randomUUID();
	private final UUID object = UUID.randomUUID();

	private UUID entry(AuditAction action, UUID on) {
		return audit.recordAlone(AuditEvent.of(action, AuditOutcome.SUCCESS, AuditActor.user(actor)).on("USER", on)
				.changed(null, AuditState.of("role", "BRAND_EDITOR")));
	}

	@Test
	void onlyThePermissionTogetherWithAPlatformRoleOpensTheLog() throws Exception {
		UUID id = entry(AuditAction.ROLE_ASSIGNED, object);
		for (String url : List.of(URL, URL + "/" + id)) {
			assertThat(call(url, platformAdmin()).getStatus()).isEqualTo(200);
			assertThat(call(url, as("PLATFORM", "PLATFORM_IDENTITY:MANAGE", "COMPLIANCE_AUDIT:VIEW")).getStatus())
					.as("a platform role without the permission").isEqualTo(403);
			MockHttpServletResponse brand = call(url, as("BRAND", "AUDIT_EVENT:READ"));
			assertThat(brand.getStatus()).as("the permission on a brand role").isEqualTo(403);
			assertThat(brand.getContentAsString()).doesNotContain(object.toString());
			assertThat(mvc.perform(get(url)).andReturn().getResponse().getStatus()).isEqualTo(401);
		}
	}

	@Test
	void theSeededAdministratorMayReadAndNoOtherRoleMay() {
		assertThat(jdbc.queryForList("SELECT r.role_name FROM role r JOIN role_permission rp USING (role_id) "
				+ "JOIN permission p USING (permission_id) WHERE p.permission_key = 'AUDIT_EVENT:READ'", String.class))
				.containsExactly("PLATFORM_ADMIN");
	}

	@Test
	void theListLeavesOutWhereItCameFromAndOneEntryShowsIt() throws Exception {
		UUID id = entry(AuditAction.ROLE_ASSIGNED, object);

		String list = body(URL + "?actorId=" + actor);
		assertThat(JsonPath.<String>read(list, "$.items[0].id")).isEqualTo(id.toString());
		assertThat(JsonPath.<String>read(list, "$.items[0].after.role[0]")).isEqualTo("BRAND_EDITOR");
		assertThat(list).doesNotContain("sourceIp").doesNotContain("userAgent").doesNotContain("127.0.0.1");

		String one = body(URL + "/" + id);
		assertThat(JsonPath.<String>read(one, "$.sourceIp")).isEqualTo("127.0.0.1");
		assertThat(JsonPath.<String>read(one, "$.event.objectId")).isEqualTo(object.toString());
		assertThat(call(URL + "/" + UUID.randomUUID(), platformAdmin()).getStatus()).isEqualTo(404);
	}

	@Test
	void filtersNarrowTheListTogether() throws Exception {
		UUID other = UUID.randomUUID();
		UUID first = entry(AuditAction.ROLE_ASSIGNED, object);
		UUID second = entry(AuditAction.ROLE_REVOKED, object);
		UUID third = entry(AuditAction.ROLE_ASSIGNED, other);
		String from = jdbc.queryForObject("SELECT occurred_at FROM audit_event WHERE audit_event_id = ?",
				java.time.OffsetDateTime.class, second).toInstant().toString();

		String mine = URL + "?actorId=" + actor;
		assertThat(ids(body(mine))).containsExactly(third, second, first);
		assertThat(ids(body(mine + "&objectType=USER&objectId=" + object))).containsExactly(second, first);
		assertThat(ids(body(mine + "&action=ROLE_ASSIGNED"))).containsExactly(third, first);
		assertThat(ids(body(mine + "&from=" + from))).containsExactly(third, second);
		assertThat(ids(body(mine + "&to=" + from))).containsExactly(first);
		assertThat(ids(body(mine + "&objectType=ROLE"))).isEmpty();
	}

	@Test
	void pagesFollowEachOtherWhileEntriesAreAdded() throws Exception {
		List<UUID> written = new ArrayList<>();
		for (int i = 0; i < 5; i++) {
			written.addFirst(entry(AuditAction.ROLE_ASSIGNED, object));
		}
		List<UUID> read = new ArrayList<>();
		String cursor = null;
		int pages = 0;
		do {
			String page = body(URL + "?size=2&actorId=" + actor + (cursor == null ? "" : "&cursor=" + cursor));
			read.addAll(ids(page));
			cursor = JsonPath.read(page, "$.nextCursor");
			entry(AuditAction.ROLE_REVOKED, object); // newer than everything on the next page
			pages++;
		}
		while (cursor != null);

		assertThat(read).containsExactlyElementsOf(written);
		assertThat(pages).isEqualTo(3);
	}

	@Test
	void entriesOfTheSameMomentAreNeitherSkippedNorRepeated() throws Exception {
		String who = UUID.randomUUID().toString();
		for (int i = 0; i < 3; i++) {
			jdbc.update("INSERT INTO audit_event (audit_event_id, occurred_at, action, outcome, actor_type, actor_id, "
					+ "correlation_id) VALUES (gen_random_uuid(), '2026-01-01T00:00:00Z', 'LOGOUT', 'SUCCESS', 'USER', ?, "
					+ "gen_random_uuid())", who);
		}
		String first = body(URL + "?size=2&actorId=" + who);
		String second = body(URL + "?size=2&actorId=" + who + "&cursor=" + JsonPath.read(first, "$.nextCursor"));

		List<UUID> all = new ArrayList<>(ids(first));
		all.addAll(ids(second));
		assertThat(all).hasSize(3).doesNotHaveDuplicates();
	}

	@Test
	void whatCannotBeLookedForIsRefused() throws Exception {
		for (String query : List.of("size=0", "size=101", "cursor=x", "cursor=2026-01-01T00:00:00Z", "actorId=a b",
				"actorId=%00", "objectId=" + object, "action=NOTHING", "from=yesterday", "from=-1000000-01-01T00:00:00Z",
				"cursor=%2B1000000-01-01T00:00:00Z_" + object)) {
			assertThat(mvc.perform(get(java.net.URI.create(URL + "?" + query.replace(" ", "%20"))).with(platformAdmin()))
					.andReturn().getResponse().getStatus()).as(query).isEqualTo(400);
		}
	}

	@Test
	void aRefusedValueIsNeverRepeatedNorSentAsHtml() throws Exception {
		String markup = "%3Cimg%20src%3Dx%20onerror%3Dalert(1)%3E";
		List<String> urls = new ArrayList<>(List.of(URL + "/" + markup));
		for (String name : List.of("action", "from", "to", "size", "cursor", "actorId", "objectType")) {
			urls.add(URL + "?" + name + "=" + markup);
		}
		for (String url : urls) {
			MockHttpServletResponse response = mvc.perform(get(java.net.URI.create(url)).accept("text/html")
					.with(platformAdmin())).andReturn().getResponse();
			assertThat(response.getStatus()).as(url).isEqualTo(400);
			assertThat(response.getContentAsString()).as(url).doesNotContain("img").doesNotContain("com.example");
			assertThat(response.getContentType()).as(url).startsWith("text/plain");
		}
	}

	@Test
	void aBrowserSessionNeedsAPlatformRoleToo() {
		for (String scope : List.of("PLATFORM", "BRAND")) {
			var user = new PlatformUserPrincipal(reader, "x@example.test", "-", ActorType.PLATFORM_ADMIN,
					AccountStatus.ACTIVE, Set.of("ANY"), Set.of("AUDIT_EVENT:READ"),
					List.of(new PlatformUserPrincipal.ScopeGrant("ANY", scope, null)), false);
			assertThat(scopes.hasPlatformScope(new TestingAuthenticationToken(user, null)))
					.isEqualTo(scope.equals("PLATFORM"));
		}
	}

	@Test
	void readingTheLogIsRecordedWithWhatWasLookedFor() throws Exception {
		UUID id = entry(AuditAction.ROLE_ASSIGNED, object);
		body(URL + "?objectType=USER&objectId=" + object + "&from=2026-01-01T00:00:00Z");
		body(URL + "/" + id);

		List<Map<String, Object>> reads = jdbc.queryForList("SELECT action, object_type, object_id, "
				+ "state_after ->> 'objectId' AS searched FROM audit_event WHERE actor_id = ? ORDER BY occurred_at",
				reader.toString());
		assertThat(reads).hasSize(2).allSatisfy(row -> assertThat(row).containsEntry("action", "PRIVILEGED_READ")
				.containsEntry("object_type", "AUDIT_EVENT"));
		assertThat(reads.get(0)).containsEntry("object_id", null).containsEntry("searched", "[\"" + object + "\"]");
		assertThat(reads.get(1)).containsEntry("object_id", id.toString());
	}

	private String body(String url) throws Exception {
		MockHttpServletResponse response = call(url, platformAdmin());
		assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
		return response.getContentAsString();
	}

	private MockHttpServletResponse call(String url, RequestPostProcessor who) throws Exception {
		return mvc.perform(get(url).with(who)).andReturn().getResponse();
	}

	private static List<UUID> ids(String page) {
		return JsonPath.<List<String>>read(page, "$.items[*].id").stream().map(UUID::fromString).toList();
	}

	private RequestPostProcessor platformAdmin() {
		return as("PLATFORM", "AUDIT_EVENT:READ");
	}

	private RequestPostProcessor as(String scope, String... authorities) {
		return jwt().jwt(token -> token.subject(reader.toString()).claim("user_id", reader.toString())
				.claim("scopes", List.of(Map.of("role", "ANY", "scope_type", scope, "scope_id",
						"BRAND".equals(scope) ? UUID.randomUUID().toString() : ""))).issuedAt(Instant.now()))
				.authorities(Arrays.stream(authorities).map(SimpleGrantedAuthority::new)
						.toArray(SimpleGrantedAuthority[]::new));
	}
}
