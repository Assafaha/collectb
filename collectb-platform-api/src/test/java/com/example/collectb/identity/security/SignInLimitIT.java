package com.example.collectb.identity.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.example.collectb.PostgresTestcontainerConfiguration;

/** SEC-03 through the real login page and login API. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class SignInLimitIT {

	private static final String RIGHT = "Abc12345!";

	@Autowired
	private MockMvc mvc;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private SignInLimit limit;
	@MockitoSpyBean
	private PlatformUserDetailsService users;

	@Test
	void thePageAndTheApiShareOneLimitAndTheRightPasswordWaitsToo() throws Exception {
		String email = register();
		assertThat(page(email, "wrong").getRedirectedUrl()).isEqualTo("/login?error");
		assertThat(page(email, RIGHT).getRedirectedUrl()).isEqualTo("/");
		for (int i = 0; i < SignInLimit.TRIES; i++) {
			assertThat((i % 2 == 0 ? page(email, "wrong") : api(email, "wrong")).getStatus()).isIn(302, 401);
		}
		assertThat(page(email, RIGHT).getRedirectedUrl()).isEqualTo("/login?error");
		assertThat(api(email, RIGHT).getStatus()).isEqualTo(401);
	}

	@Test
	void theAnswerIsTheSameForAKnownAnUnknownAClosedAndALimitedAccount() throws Exception {
		String known = register();
		String closed = register();
		jdbc.update("UPDATE platform_user SET account_status = 'DISABLED' WHERE email = ?", closed);
		String unknown = UUID.randomUUID() + "@example.com";
		MockHttpServletResponse wrong = api(known, "wrong");
		assertThat(wrong.getStatus()).isEqualTo(401);
		for (int i = 0; i < SignInLimit.TRIES + 2; i++) {
			for (String email : List.of(known, unknown, closed)) {
				MockHttpServletResponse answer = api(email, "wrong");
				assertThat(answer.getStatus()).isEqualTo(401);
				assertThat(answer.getContentAsString()).isEqualTo(wrong.getContentAsString());
				assertThat(answer.getHeaderNames()).isEqualTo(wrong.getHeaderNames());
			}
		}
	}

	@Test
	void triesBeforeSomebodyRegistersDoNotStopTheirFirstSignIn() throws Exception {
		String email = "early-" + UUID.randomUUID() + "@example.com";
		for (int i = 0; i < SignInLimit.TRIES; i++) {
			api(email, "wrong");
		}
		register(email);
		assertThat(api(email, RIGHT).getStatus()).isEqualTo(200);
	}

	@Test
	void aSpellingOnlyTheDatabaseTakesForTheSameAccountGivesNoFurtherTries() throws Exception {
		String email = register();
		String dotted = email.replaceFirst("i", "\u0130");
		assertThat(jdbc.queryForObject("SELECT lower(?) = ?", Boolean.class, dotted, email)).isTrue();
		assertThat(api(dotted, RIGHT).getStatus()).isEqualTo(401);
		assertThat(page(dotted, RIGHT).getRedirectedUrl()).isEqualTo("/login?error");
	}

	@Test
	void whatCannotBeAnAccountIsRefusedLikeAWrongPassword() throws Exception {
		String email = register();
		String wrong = api(email, "wrong").getContentAsString();
		for (String name : List.of("", "x".repeat(400) + "@example.com", "a\\u0000b@example.com")) {
			MockHttpServletResponse answer = api(name, RIGHT);
			assertThat(answer.getStatus()).as(name).isEqualTo(401);
			assertThat(answer.getContentAsString()).isEqualTo(wrong);
		}
		for (int i = 0; i < SignInLimit.TRIES; i++) {
			assertThat(api(email, "").getStatus()).isEqualTo(401);
		}
		assertThat(api(email, RIGHT).getStatus()).isEqualTo(200);
	}

	@Test
	void registeringWorksFromAnAddressThatIsOverItsLimit() throws Exception {
		String network = "203.0.113.99";
		for (int i = 0; i < SignInLimit.PER_ADDRESS; i++) {
			limit.attempt("somebody" + i, network);
		}
		String email = "over-" + UUID.randomUUID() + "@example.com";
		assertThat(mvc.perform(post("/api/v1/auth/register").with(from(network)).contentType("application/json")
				.content("""
						{"email": "%s", "displayName": "Limit", "password": "%s"}
						""".formatted(email, RIGHT))).andReturn().getResponse().getStatus()).isEqualTo(201);
		assertThat(mvc.perform(post("/api/v1/auth/login").with(from(network)).contentType("application/json")
				.content("""
						{"email": "%s", "password": "%s"}
						""".formatted(email, RIGHT))).andReturn().getResponse().getStatus()).isEqualTo(401);
	}

	@Test
	void anAddressPastedWithATabOrLineBreakWorks() throws Exception {
		String email = register();
		assertThat(api(email + "\\t", RIGHT).getStatus()).isEqualTo(200);
		assertThat(page(" " + email + "\r\n", RIGHT).getRedirectedUrl()).isEqualTo("/");
	}

	@Test
	void anOutageIsNotCalledAWrongPassword() throws Exception {
		String email = register();
		doThrow(new DataAccessResourceFailureException("down")).when(users).loadUserByUsername(email);
		assertThat(page(email, RIGHT).getRedirectedUrl()).isEqualTo("/login?unavailable");
		assertThat(api(email, RIGHT).getStatus()).isEqualTo(503);
		assertThat(mvc.perform(get("/login").param("unavailable", "")).andReturn().getResponse().getContentAsString())
				.contains("not working right now", "id=\"unavailable\"").doesNotContain("Invalid email");
		assertThat(mvc.perform(get("/login").param("error", "")).andReturn().getResponse().getContentAsString())
				.contains("Invalid email or password", "id=\"error\"").doesNotContain("not working");
	}

	private static RequestPostProcessor from(String address) {
		return request -> {
			request.setRemoteAddr(address);
			return request;
		};
	}

	@Test
	void ofTheRefusedAttemptsOnlyTheFirstIsRecorded() throws Exception {
		String email = register();
		for (int i = 0; i < SignInLimit.TRIES + 10; i++) {
			api(email, "wrong");
		}
		List<String> states = jdbc.queryForList("""
				SELECT coalesce(state_after::text, '') FROM audit_event
				WHERE action = 'LOGIN_FAILED' AND object_id = (SELECT user_id::text FROM platform_user WHERE email = ?)
				ORDER BY occurred_at
				""", String.class, email);
		assertThat(states).hasSize(SignInLimit.TRIES + 1);
		assertThat(states.getLast()).contains("LIMITED");
		assertThat(states.subList(0, SignInLimit.TRIES)).containsOnly("");
	}

	private String register() throws Exception {
		return register("limit-" + UUID.randomUUID() + "@example.com");
	}

	private String register(String email) throws Exception {
		assertThat(mvc.perform(post("/api/v1/auth/register").contentType("application/json").content("""
				{"email": "%s", "displayName": "Limit", "password": "%s"}
				""".formatted(email, RIGHT))).andReturn().getResponse().getStatus()).isEqualTo(201);
		return email;
	}

	private MockHttpServletResponse api(String email, String password) throws Exception {
		return mvc.perform(post("/api/v1/auth/login").contentType("application/json").content("""
				{"email": "%s", "password": "%s"}
				""".formatted(email, password))).andReturn().getResponse();
	}

	private MockHttpServletResponse page(String email, String password) throws Exception {
		return mvc.perform(post("/login").with(csrf()).param("username", email).param("password", password)).andReturn()
				.getResponse();
	}
}
