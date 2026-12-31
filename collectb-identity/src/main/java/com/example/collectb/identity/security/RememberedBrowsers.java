package com.example.collectb.identity.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Remembers in which browsers an account signed in (SEC-05), so that {@link SignInLimit} can count their wrong passwords
 * apart: somebody else who guesses cannot keep the owner out there.
 *
 * <p>The cookie holds one random token per account that signed in with the browser, and nothing about the accounts; only
 * somebody who has the cookie and guesses an address can tell from the time an answer takes whether the two belong
 * together. It replaces neither the password nor the second factor; it only decides which count a wrong password goes
 * to. A token never seen here counts for nothing. A stolen one gives as many tries as anybody else has, until the owner
 * signs in there again: each sign-in replaces the token. The table holds only hashes, and tokens are always made here,
 * never taken over from what a browser sent.
 */
@Component
public class RememberedBrowsers {

	private static final Logger log = LoggerFactory.getLogger(RememberedBrowsers.class);

	static final String COOKIE = "collectb-browser";
	static final Duration KEPT = Duration.ofDays(90);
	/** More browsers than this per account: the one not used for the longest time is forgotten. */
	static final int PER_ACCOUNT = 10;
	/** More accounts than this in one browser: the one that signed in longest ago is forgotten there. */
	static final int PER_BROWSER = 5;
	private static final String TOKEN = "[A-Za-z0-9_-]{43}";

	private final JdbcTemplate jdbc;
	private final TransactionTemplate transaction;
	private final SecureRandom random = new SecureRandom();

	public RememberedBrowsers(JdbcTemplate jdbc, TransactionTemplate transaction) {
		this.jdbc = jdbc;
		this.transaction = transaction;
	}

	/** The remembered browser this request comes from, or null when this account never signed in with it. */
	UUID find(HttpServletRequest request, String typedName) {
		List<String> tokens = tokens(request);
		if (tokens.isEmpty()) {
			return null;
		}
		try {
			return jdbc.query("""
					SELECT b.browser_id FROM remembered_browser b JOIN platform_user u ON u.user_id = b.user_id
					WHERE b.token_hash = ANY (?) AND lower(u.email) = lower(?) AND b.expires_at > now()
					ORDER BY b.last_used_at DESC LIMIT 1
					""", (row, i) -> row.getObject(1, UUID.class), hashes(tokens), SignInLimit.name(typedName))
					.stream().findFirst().orElse(null);
		}
		catch (RuntimeException ex) { // then it counts like any other browser
			log.error("Remembered browsers could not be read", ex);
			return null;
		}
	}

	/** After a sign-in: remembers the browser for this account. A sign-in does not fail because this does. */
	public void remember(HttpServletRequest request, HttpServletResponse response, UUID userId) {
		try {
			List<String> tokens = transaction.execute(status -> remember(tokens(request), userId));
			response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(COOKIE, String.join(".", tokens))
					.httpOnly(true).secure(true).sameSite("Strict").path("/login").maxAge(KEPT).build().toString());
		}
		catch (RuntimeException ex) {
			log.error("The browser could not be remembered", ex);
		}
	}

	/** What the browser's cookie holds from now on: a new token for this account, then those of other accounts. */
	private List<String> remember(List<String> sent, UUID userId) {
		String token = newToken();
		Map<String, UUID> known = new HashMap<>(); // hash to account; what is not known is dropped
		jdbc.query("SELECT token_hash, user_id FROM remembered_browser WHERE token_hash = ANY (?) AND expires_at > now()",
				row -> {
					known.put(row.getString(1), row.getObject(2, UUID.class));
				}, (Object) hashes(sent));
		String mine = known.entrySet().stream().filter(entry -> entry.getValue().equals(userId)).map(Map.Entry::getKey)
				.findFirst().orElse(null);
		// the row stays the same, and with it the count
		if (mine == null || jdbc.update("""
				UPDATE remembered_browser
				SET token_hash = ?, last_used_at = now(), expires_at = now() + ? * INTERVAL '1 second'
				WHERE token_hash = ?
				""", hash(token), KEPT.toSeconds(), mine) == 0) {
			add(token, userId);
		}
		return Stream.concat(Stream.of(token),
				sent.stream().filter(other -> !userId.equals(known.getOrDefault(hash(other), userId))))
				.limit(PER_BROWSER).toList();
	}

	private String newToken() {
		byte[] bytes = new byte[32];
		random.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	private void add(String token, UUID userId) {
		jdbc.update("""
				INSERT INTO remembered_browser (browser_id, user_id, token_hash, last_used_at, expires_at)
				VALUES (?, ?, ?, now(), now() + ? * INTERVAL '1 second')
				""", UUID.randomUUID(), userId, hash(token), KEPT.toSeconds());
		// skips what another sign-in is just deleting or using
		jdbc.update("""
				DELETE FROM remembered_browser WHERE browser_id IN (
					SELECT browser_id FROM remembered_browser WHERE expires_at <= now() FOR UPDATE SKIP LOCKED)
				""");
		jdbc.update("""
				DELETE FROM remembered_browser WHERE browser_id IN (
					SELECT browser_id FROM remembered_browser WHERE user_id = ?
					ORDER BY last_used_at DESC, browser_id OFFSET ? FOR UPDATE SKIP LOCKED)
				""", userId, PER_ACCOUNT);
	}

	/**
	 * What the browser sent, as far as it can be tokens of ours. All of it, which the size of a request limits: junk
	 * planted from another site of our domain must not hide the real ones.
	 */
	private static List<String> tokens(HttpServletRequest request) {
		if (request == null || request.getCookies() == null) {
			return List.of();
		}
		return Arrays.stream(request.getCookies()).filter(cookie -> COOKIE.equals(cookie.getName()))
				.map(Cookie::getValue).flatMap(value -> Arrays.stream(value.split("\\.")))
				.filter(token -> token.matches(TOKEN)).distinct().toList();
	}

	private static String[] hashes(List<String> tokens) {
		return tokens.stream().map(RememberedBrowsers::hash).toArray(String[]::new);
	}

	/** Without salt or stretching: the token is 32 random bytes, which nobody can guess from its hash. */
	private static String hash(String token) {
		try {
			return HexFormat.of().formatHex(
					MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}
}
