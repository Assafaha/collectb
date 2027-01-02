package com.example.collectb.identity.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.example.collectb.PostgresTestcontainerConfiguration;

import jakarta.servlet.http.Cookie;

/** SEC-05 through the real login page: a guesser cannot keep the owner out of a browser they used before. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class RememberedBrowsersIT {

	private static final String RIGHT = "Abc12345!";
	private static final String MADE_UP = "A".repeat(43);

	@Autowired
	private MockMvc mvc;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private SignInLimit limit;

	@Test
	void whileOthersGuessTheOwnerSignsInFromTheirBrowserOnly() throws Exception {
		String email = register();
		String mine = signIn(email, null);
		guess(email, null, SignInLimit.TRIES);

		assertThat(signedIn(page(email, RIGHT, null))).isFalse();
		assertThat(signedIn(page(email, RIGHT, mine))).isTrue();
		// and that gave the guesser no new tries
		assertThat(signedIn(page(email, RIGHT, null))).isFalse();
	}

	@Test
	void aStolenCookieGivesNoMoreTriesThanTheLimitAndLeavesTheOwnersOtherBrowsersAlone() throws Exception {
		String email = register();
		String stolen = signIn(email, null);
		String other = signIn(email, null);
		assertThat(other).isNotEqualTo(stolen);
		guess(email, stolen, SignInLimit.TRIES);

		assertThat(signedIn(page(email, RIGHT, stolen))).isFalse();
		assertThat(signedIn(page(email, RIGHT, stolen + "." + MADE_UP))).isFalse();
		assertThat(signedIn(page(email, RIGHT, other))).isTrue();
	}

	@Test
	void aMadeUpAnExpiredOrSomebodyElsesCookieCountsLikeNone() throws Exception {
		String email = register();
		String somebodyElses = signIn(register(), null);
		String expired = signIn(email, null);
		jdbc.update("UPDATE remembered_browser SET expires_at = now() - INTERVAL '1 second' WHERE user_id = ?", id(email));
		List<String> cookies = List.of(MADE_UP, somebodyElses, expired, "", "x.y..z", "'; --");
		for (int i = 0; i < SignInLimit.TRIES; i++) {
			page(email, "wrong", cookies.get(i));
		}
		for (String cookie : cookies) {
			assertThat(signedIn(page(email, RIGHT, cookie))).as(cookie).isFalse();
		}
	}

	@Test
	void theCookieAloneSignsNobodyInAndSaysNothing() throws Exception {
		String email = register();
		MockHttpServletResponse answer = page(email, RIGHT, null);
		String header = answer.getHeaders("Set-Cookie").stream()
				.filter(value -> value.startsWith(RememberedBrowsers.COOKIE)).findFirst().orElseThrow();
		assertThat(header).contains("Path=/login", "Secure", "HttpOnly", "SameSite=Strict", "Max-Age=7776000");
		String token = answer.getCookie(RememberedBrowsers.COOKIE).getValue();
		assertThat(token).matches("[A-Za-z0-9_-]{43}");
		assertThat(jdbc.queryForObject("SELECT row_to_json(b)::text FROM remembered_browser b WHERE user_id = ?",
				String.class, id(email))).doesNotContain(token);

		assertThat(signedIn(page(email, "wrong", token))).isFalse();
		assertThat(mvc.perform(get("/api/v1/me").cookie(new Cookie(RememberedBrowsers.COOKIE, token))).andReturn()
				.getResponse().getStatus()).isNotEqualTo(200);
		// the page looks the same with it, and a failed sign-in hands out none
		assertThat(page(email, "wrong", token).getHeaders("Set-Cookie")).noneMatch(v -> v.contains(RememberedBrowsers.COOKIE));
	}

	@Test
	void severalAccountsShareABrowserAndATokenSentIsNeverTakenOver() throws Exception {
		String first = register();
		String second = register();
		String one = signIn(first, null);
		String both = signIn(second, one);
		assertThat(both.split("\\.")).hasSize(2).endsWith(one);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM remembered_browser WHERE user_id = ?", Integer.class,
				id(second))).isOne();
		guess(first, null, SignInLimit.TRIES);
		guess(second, null, SignInLimit.TRIES);
		assertThat(signedIn(page(first, RIGHT, both))).isTrue();
		assertThat(signedIn(page(second, RIGHT, both))).isTrue();
		// planted before the first sign-in of an account, it is worth nothing for that account
		String planted = register();
		signIn(planted, one);
		guess(planted, null, SignInLimit.TRIES);
		assertThat(signedIn(page(planted, RIGHT, one))).isFalse();
	}

	@Test
	void aBrowserIsRememberedOnceAndOnlySoManyPerAccountAndPerBrowser() throws Exception {
		String email = register();
		String first = signIn(email, null);
		String next = signIn(email, first);
		assertThat(next).isNotEqualTo(first);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM remembered_browser WHERE user_id = ?", Integer.class,
				id(email))).isOne();
		for (int i = 0; i < RememberedBrowsers.PER_ACCOUNT; i++) {
			signIn(email, null);
		}
		assertThat(jdbc.queryForObject("SELECT count(*) FROM remembered_browser WHERE user_id = ?", Integer.class,
				id(email))).isEqualTo(RememberedBrowsers.PER_ACCOUNT);
		guess(email, null, SignInLimit.TRIES);
		assertThat(signedIn(page(email, RIGHT, next))).isFalse(); // the oldest was forgotten

		String shared = null;
		for (int i = 0; i <= RememberedBrowsers.PER_BROWSER; i++) {
			shared = signIn(register(), shared);
		}
		assertThat(shared.split("\\.")).hasSize(RememberedBrowsers.PER_BROWSER);
	}

	@Test
	void aStolenCookieEndsWhenTheOwnerSignsInAgainAndEachSignInKeepsTheBrowserLonger() throws Exception {
		String email = register();
		String stolen = signIn(email, null);
		jdbc.update("UPDATE remembered_browser SET expires_at = now() + INTERVAL '1 day' WHERE user_id = ?", id(email));
		String mine = signIn(email, stolen);
		assertThat(jdbc.queryForObject("SELECT expires_at > now() + INTERVAL '89 days' FROM remembered_browser "
				+ "WHERE user_id = ?", Boolean.class, id(email))).isTrue();
		guess(email, stolen, SignInLimit.TRIES);
		assertThat(signedIn(page(email, RIGHT, stolen))).isFalse();
		assertThat(signedIn(page(email, RIGHT, mine))).isTrue();
	}

	@Test
	void junkPlantedBeforeTheRealCookieDoesNotHideIt() throws Exception {
		String email = register();
		String mine = signIn(email, null);
		String junk = "BCDEFGHIJ".chars().mapToObj(c -> Character.toString(c).repeat(43)).collect(Collectors.joining("."));
		guess(email, null, SignInLimit.TRIES);
		MockHttpServletResponse answer = mvc.perform(post("/login").with(csrf()).param("username", email)
				.param("password", RIGHT).cookie(new Cookie(RememberedBrowsers.COOKIE, junk),
						new Cookie(RememberedBrowsers.COOKIE, mine))).andReturn().getResponse();
		assertThat(signedIn(answer)).isTrue();
		assertThat(answer.getCookie(RememberedBrowsers.COOKIE).getValue()).hasSize(43); // the junk is gone
	}

	@Test
	void othersAtTheSameAddressCannotShutTheBrowserOut() throws Exception {
		String email = register();
		String mine = signIn(email, null);
		String network = "203.0.113.77";
		for (int i = 0; i < SignInLimit.PER_ADDRESS; i++) {
			limit.attempt("anybody" + i, network);
		}
		assertThat(signedIn(page(email, RIGHT, null, network))).isFalse();
		assertThat(signedIn(page(email, RIGHT, mine, network))).isTrue();
	}

	private void guess(String email, String cookie, int times) throws Exception {
		for (int i = 0; i < times; i++) {
			assertThat(signedIn(page(email, "wrong", cookie))).isFalse();
		}
	}

	private String signIn(String email, String cookie) throws Exception {
		MockHttpServletResponse answer = page(email, RIGHT, cookie);
		assertThat(signedIn(answer)).isTrue();
		return answer.getCookie(RememberedBrowsers.COOKIE).getValue();
	}

	private static boolean signedIn(MockHttpServletResponse answer) {
		assertThat(answer.getRedirectedUrl()).isIn("/", "/login?error");
		return "/".equals(answer.getRedirectedUrl());
	}

	private MockHttpServletResponse page(String email, String password, String cookie) throws Exception {
		return page(email, password, cookie, "127.0.0.1");
	}

	private MockHttpServletResponse page(String email, String password, String cookie, String address) throws Exception {
		MockHttpServletRequestBuilder request = post("/login").with(csrf()).param("username", email)
				.param("password", password).with(sent -> {
					sent.setRemoteAddr(address);
					return sent;
				});
		if (cookie != null) {
			request.cookie(new Cookie(RememberedBrowsers.COOKIE, cookie));
		}
		return mvc.perform(request).andReturn().getResponse();
	}

	private UUID id(String email) {
		return jdbc.queryForObject("SELECT user_id FROM platform_user WHERE email = ?", UUID.class, email);
	}

	private String register() throws Exception {
		String email = "browser-" + UUID.randomUUID() + "@example.com";
		assertThat(mvc.perform(post("/api/v1/auth/register").contentType("application/json").content("""
				{"email": "%s", "displayName": "Browser", "password": "%s"}
				""".formatted(email, RIGHT))).andReturn().getResponse().getStatus()).isEqualTo(201);
		return email;
	}
}
