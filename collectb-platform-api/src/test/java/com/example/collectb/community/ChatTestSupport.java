package com.example.collectb.community;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** Collectors and brands for the chat tests. */
final class ChatTestSupport {

	static final String ROOMS = "/api/v1/community/rooms";

	record Account(String token, UUID userId, UUID collectorId, String nickname) {
		String bearer() {
			return "Bearer " + token;
		}
	}

	private final MockMvc mockMvc;
	private final JdbcTemplate jdbc;

	ChatTestSupport(MockMvc mockMvc, JdbcTemplate jdbc) {
		this.mockMvc = mockMvc;
		this.jdbc = jdbc;
	}

	/** Eight letters: a nickname with many digits is refused, as it may be a phone number. */
	static String letters() {
		return UUID.randomUUID().toString().substring(0, 8).chars()
				.mapToObj(c -> String.valueOf((char) (Character.isDigit(c) ? c - '0' + 'k' : c)))
				.collect(java.util.stream.Collectors.joining());
	}

	/** A collector who has only signed up. */
	Account newcomer() throws Exception {
		String email = "chat-" + UUID.randomUUID() + "@example.com";
		String response = mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "displayName": "Secret Realname", "password": "Abc12345!"}
						""".formatted(email))).andExpect(status().isCreated()).andReturn().getResponse()
				.getContentAsString();
		UUID userId = jdbc.queryForObject("SELECT user_id FROM platform_user WHERE email = ?", UUID.class, email);
		return new Account(response.split("\"accessToken\":\"")[1].split("\"")[0], userId,
				jdbc.queryForObject("SELECT collector_id FROM collector WHERE user_id = ?", UUID.class, userId), null);
	}

	/** Old enough, with a nickname and the rules accepted. */
	Account writer() throws Exception {
		Account account = newcomer();
		age(account, 13);
		String nickname = "w_" + UUID.randomUUID().toString().substring(0, 8);
		jdbc.update("UPDATE collector SET nickname = ?, nickname_changed_at = now() WHERE collector_id = ?", nickname,
				account.collectorId());
		acceptRules(account);
		return new Account(account.token(), account.userId(), account.collectorId(), nickname);
	}

	/** An account older than a day, so that its reports count. */
	Account reporter() throws Exception {
		Account account = newcomer();
		jdbc.update("UPDATE collector SET created_at = now() - interval '2 days' WHERE collector_id = ?",
				account.collectorId());
		return account;
	}

	void acceptRules(Account account) {
		jdbc.update("INSERT INTO chat_participant (collector_id, rules_version, rules_accepted_at) VALUES (?, 1, now())",
				account.collectorId());
	}

	/** Makes everything the account wrote old enough for the limits not to count it. */
	void forgetLimits(Account account) {
		jdbc.update("UPDATE chat_message SET created_at = created_at - interval '10 minutes' "
				+ "WHERE author_collector_id = ?", account.collectorId());
	}

	void age(Account account, int years) {
		jdbc.update("UPDATE collector SET birth_date = current_date - make_interval(years => ?), "
				+ "age_confirmed_at = now() WHERE collector_id = ?", years, account.collectorId());
	}

	void setStatus(Account account, String status) {
		jdbc.update("UPDATE collector SET account_status = ? WHERE collector_id = ?", status, account.collectorId());
	}

	UUID brand(String licence) {
		UUID brandId = UUID.randomUUID();
		String name = "Chat " + brandId;
		jdbc.update("INSERT INTO brand (brand_id, brand_code, name, license_status, created_by_user_id) "
				+ "SELECT ?, ?, ?, ?, user_id FROM platform_user LIMIT 1", brandId, name, name, licence);
		return brandId;
	}
}
