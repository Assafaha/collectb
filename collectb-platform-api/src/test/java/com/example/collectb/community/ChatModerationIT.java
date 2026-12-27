package com.example.collectb.community;

import static com.example.collectb.community.ChatTestSupport.ROOMS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.community.ChatTestSupport.Account;
import com.example.collectb.community.service.ChatAccessDeniedException;
import com.example.collectb.community.service.ChatMessageService;
import com.example.collectb.community.service.ChatMessageService.Page;
import com.example.collectb.community.service.ChatModerationService;
import com.example.collectb.community.service.ChatRefusedException;
import com.example.collectb.community.service.ChatReportService;
import com.example.collectb.community.service.ModerationRefusedException;
import com.example.collectb.community.service.Moderator;
import com.example.collectb.community.service.ReportReason;
import com.example.collectb.community.service.RestrictionKind;

/** CM-06: who may decide what, what the decision does, and what a brand must not learn. */
@SpringBootTest(properties = "collectb.catalog.allow-development-mfa-bypass=false")
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class ChatModerationIT {

	private static final String ADMIN = "/api/v1/admin/community";
	private static final String DECISIONS = "/api/v1/community/me/decisions";
	private static final String REASON = "{\"reason\":\"INSULT\",\"note\":\"a secret note\"}";
	private static final String MUTE = "{\"reason\":\"INSULT\",\"note\":\"a secret note\",\"hours\":24}";

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private ChatMessageService messages;
	@Autowired
	private ChatReportService reports;
	@Autowired
	private ChatModerationService moderation;
	@Autowired
	private PlatformTransactionManager transactions;
	private ChatTestSupport chat;
	private UUID brand;
	private UUID staff;
	private Account author;

	@BeforeEach
	void support() throws Exception {
		chat = new ChatTestSupport(mockMvc, jdbc);
		brand = chat.brand("ACTIVE");
		author = chat.writer();
		staff = jdbc.queryForObject("SELECT user_id FROM platform_user LIMIT 1", UUID.class);
	}

	private static RequestPostProcessor brandRole(UUID userId, UUID brandId, String role, String... permissions) {
		return jwt().jwt(token -> token.claim("user_id", userId.toString()).claim("scopes",
				List.of(Map.of("role", role, "scope_type", "BRAND", "scope_id", brandId.toString()))))
				.authorities(java.util.Arrays.stream(permissions).map(SimpleGrantedAuthority::new)
						.toArray(SimpleGrantedAuthority[]::new));
	}

	private RequestPostProcessor brandAdmin() {
		return brandRole(staff, brand, "BRAND_ADMIN", "CHAT_ROOM:MODERATE");
	}

	private RequestPostProcessor platform(boolean steppedUp) {
		return jwt().jwt(token -> {
			token.claim("user_id", staff.toString());
			if (steppedUp) {
				token.claim("auth_strength", "mfa_pwd").claim("mfa_at", Instant.now().getEpochSecond());
			}
		}).authorities(new SimpleGrantedAuthority("PLATFORM_IDENTITY:MANAGE"),
				new SimpleGrantedAuthority("CHAT:MODERATE_ANY"));
	}

	private ResultActions send(MockHttpServletRequestBuilder request, String body, RequestPostProcessor who)
			throws Exception {
		return mockMvc.perform(request.contentType(MediaType.APPLICATION_JSON).content(body).with(who));
	}

	/** A step by the brand's admin on a message or restriction, for example "messages/{id}/remove". */
	private ResultActions brandDoes(String path, String body) throws Exception {
		return send(post(ROOMS + "/" + brand + "/moderation/" + path), body, brandAdmin());
	}

	private ResultActions platformDoes(String path, String body) throws Exception {
		return send(post(ADMIN + "/" + path), body, platform(false));
	}

	private String brandSees(String what) throws Exception {
		return mockMvc.perform(get(ROOMS + "/" + brand + "/moderation/" + what).with(brandAdmin()))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
	}

	private String platformSees(String what) throws Exception {
		return mockMvc.perform(get(ADMIN + "/" + what).with(platform(false))).andExpect(status().isOk()).andReturn()
				.getResponse().getContentAsString();
	}

	private ResultActions as(Account account, MockHttpServletRequestBuilder request) throws Exception {
		return mockMvc.perform(request.header("Authorization", account.bearer()));
	}

	private UUID say(Account account, String text) {
		chat.forgetLimits(account);
		return messages.post(account.userId(), brand, UUID.randomUUID(), text).message().messageId();
	}

	private void report(UUID message, ReportReason reason, int people) throws Exception {
		for (int i = 0; i < people; i++) {
			reports.report(chat.reporter().userId(), brand, message, reason);
		}
	}

	private String state(UUID message) {
		return jdbc.queryForObject("SELECT state FROM chat_message WHERE message_id = ?", String.class, message);
	}

	private UUID restriction(Account account) {
		return jdbc.queryForObject("SELECT restriction_id FROM chat_restriction WHERE collector_id = ? "
				+ "AND lifted_at IS NULL", UUID.class, account.collectorId());
	}

	private UUID decision(Account account, String action) {
		return jdbc.queryForObject("SELECT action_id FROM chat_moderation_action WHERE collector_id = ? AND action = ? "
				+ "ORDER BY action_no DESC LIMIT 1", UUID.class, account.collectorId(), action);
	}

	private UUID appeal(Account account, String action) throws Exception {
		UUID decision = decision(account, action);
		as(account, post(DECISIONS + "/" + decision + "/appeal").contentType(MediaType.APPLICATION_JSON)
				.content("{\"text\":\"It was a joke\"}")).andExpect(status().isNoContent());
		return jdbc.queryForObject("SELECT appeal_id FROM chat_appeal WHERE action_id = ?", UUID.class, decision);
	}

	@Test
	void onlyTheBrandsOwnAdminsModerateItsRoom() throws Exception {
		UUID message = say(author, "hello");
		UUID other = chat.brand("ACTIVE");
		String base = ROOMS + "/" + brand + "/moderation";
		List<RequestPostProcessor> strangers = List.of(brandRole(staff, other, "BRAND_ADMIN", "CHAT_ROOM:MODERATE"),
				brandRole(staff, brand, "BRAND_EDITOR", "CHAT_ROOM:MODERATE"),
				brandRole(staff, brand, "BRAND_ADMIN", "CHAT:PARTICIPATE"),
				request -> {
					request.addHeader("Authorization", author.bearer());
					return request;
				});
		String restriction = UUID.randomUUID().toString();
		for (RequestPostProcessor stranger : strangers) {
			for (String path : new String[] { "/reports", "/restrictions", "/log" }) {
				mockMvc.perform(get(base + path).with(stranger)).andExpect(status().isForbidden());
			}
			for (String path : new String[] { "remove", "release", "close-reports", "mute-author", "ban-author" }) {
				send(post(base + "/messages/" + message + "/" + path), MUTE, stranger).andExpect(status().isForbidden());
			}
			send(post(base + "/restrictions/" + restriction + "/lift"), "{}", stranger)
					.andExpect(status().isForbidden());
			send(put(base + "/slow-mode"), "{\"on\":true}", stranger).andExpect(status().isForbidden());
			mockMvc.perform(get(ADMIN + "/reports").with(stranger)).andExpect(status().isForbidden());
		}
		mockMvc.perform(get(base + "/reports")).andExpect(result -> assertThat(result.getResponse().getStatus())
				.isIn(302, 401, 403));
		// a message of another room is not there
		send(post(ROOMS + "/" + other + "/moderation/messages/" + message + "/remove"), REASON,
				brandRole(staff, other, "BRAND_ADMIN", "CHAT_ROOM:MODERATE")).andExpect(status().isNotFound());
		// reaching the admin API is not enough
		mockMvc.perform(get(ADMIN + "/reports")
				.with(jwt().authorities(new SimpleGrantedAuthority("PLATFORM_IDENTITY:MANAGE"))))
				.andExpect(status().isForbidden());
		assertThat(state(message)).isEqualTo("VISIBLE");
		assertThat(jdbc.queryForList("SELECT r.role_name || ' ' || p.permission_key FROM role_permission "
				+ "JOIN role r USING (role_id) JOIN permission p USING (permission_id) "
				+ "WHERE p.permission_key IN ('CHAT_ROOM:MODERATE', 'CHAT:MODERATE_ANY')", String.class))
				.containsExactlyInAnyOrder("BRAND_ADMIN CHAT_ROOM:MODERATE", "PLATFORM_ADMIN CHAT:MODERATE_ANY");
	}

	@Test
	void aRemovedMessageIsGoneForEverybodyAndItsAuthorIsToldWhy() throws Exception {
		UUID message = say(author, "you fool");
		Account reader = chat.newcomer();
		long cursor = messages.history(reader.userId(), brand, null).cursor();
		brandDoes("messages/" + message + "/remove", "{\"note\":\"x\"}").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.reason").value("REASON_MISSING"));
		brandDoes("messages/" + message + "/remove", "{\"reason\":\"NICKNAME\"}").andExpect(status().isBadRequest());
		brandDoes("messages/" + message + "/remove", REASON).andExpect(status().isNoContent());

		Page changes = messages.changes(reader.userId(), brand, cursor);
		assertThat(changes.items()).singleElement().matches(ChatMessageService.Message::deleted);
		assertThat(messages.history(author.userId(), brand, null).items()).isEmpty();
		brandDoes("messages/" + message + "/remove", REASON).andExpect(status().isConflict())
				.andExpect(jsonPath("$.reason").value("ALREADY_DECIDED"));
		send(post(ADMIN + "/messages/" + message + "/remove"), REASON, platform(false)).andExpect(status().isConflict());

		String told = as(author, get(DECISIONS)).andExpect(jsonPath("$.items.length()").value(1))
				.andExpect(jsonPath("$.items[0].action").value("REMOVE"))
				.andExpect(jsonPath("$.items[0].reason").value("INSULT"))
				.andExpect(jsonPath("$.items[0].text").value("you fool"))
				.andExpect(jsonPath("$.items[0].canAppeal").value(true)).andReturn().getResponse().getContentAsString();
		assertThat(told).doesNotContain("a secret note", staff.toString());
		as(reader, get(DECISIONS)).andExpect(jsonPath("$.items.length()").value(0));
	}

	@Test
	void aReleasedMessageIsShownAgainAndOnlyNewReportsCanHideIt() throws Exception {
		UUID message = say(author, "hello");
		Account first = chat.reporter();
		reports.report(first.userId(), brand, message, ReportReason.SPAM);
		report(message, ReportReason.SPAM, 2);
		assertThat(state(message)).isEqualTo("HELD");
		assertThat(brandSees("reports")).contains(message.toString(), author.nickname(), "\"SPAM\":3", "HELD");
		long hidden = messages.history(author.userId(), brand, null).cursor();
		brandDoes("messages/" + message + "/close-reports", "{}").andExpect(jsonPath("$.reason").value("HIDDEN"));
		brandDoes("messages/" + message + "/release", "{}").andExpect(status().isNoContent());

		assertThat(messages.changes(author.userId(), brand, hidden).items()).singleElement()
				.matches(shown -> !shown.deleted() && shown.body().equals("hello"));
		assertThat(brandSees("reports")).doesNotContain(message.toString());
		// the same person again, and two new ones: not three new reports
		reports.report(first.userId(), brand, message, ReportReason.INSULT);
		report(message, ReportReason.SPAM, 2);
		assertThat(state(message)).isEqualTo("VISIBLE");
		report(message, ReportReason.SPAM, 1);
		assertThat(state(message)).isEqualTo("HELD");
		brandDoes("messages/" + message + "/release", "{}").andExpect(status().isNoContent());
		brandDoes("messages/" + message + "/release", "{}").andExpect(status().isConflict());

		// making an old report urgent opens it again, once
		reports.report(first.userId(), brand, message, ReportReason.THREAT);
		assertThat(state(message)).isEqualTo("HELD");
		platformDoes("messages/" + message + "/release", "{}").andExpect(status().isNoContent());
		reports.report(first.userId(), brand, message, ReportReason.CHILD_SAFETY);
		assertThat(state(message)).isEqualTo("VISIBLE");
	}

	@Test
	void theBrandNeverLearnsOfThreatsOrChildSafetyAndCannotDecideThem() throws Exception {
		UUID message = say(author, "watch out");
		report(message, ReportReason.SPAM, 1);
		report(message, ReportReason.CHILD_SAFETY, 1);
		report(message, ReportReason.NICKNAME, 1);
		assertThat(state(message)).isEqualTo("HELD");
		assertThat(brandSees("reports")).doesNotContain(message.toString());
		for (String step : new String[] { "release", "remove", "close-reports" }) {
			// as for a message that is removed already
			brandDoes("messages/" + message + "/" + step, REASON).andExpect(status().isConflict())
					.andExpect(jsonPath("$.reason").value("ALREADY_DECIDED"));
		}
		assertThat(state(message)).isEqualTo("HELD");
		assertThat(platformSees("reports")).contains(message.toString(), "\"CHILD_SAFETY\":1", "\"urgent\":true");

		send(post(ADMIN + "/messages/" + message + "/remove"), "{\"reason\":\"CHILD_SAFETY\",\"note\":\"sent to police\"}",
				platform(false)).andExpect(status().isNoContent());
		assertThat(platformSees("reports")).doesNotContain(message.toString());
		assertThat(brandSees("log")).contains("REMOVE", "\"byPlatform\":true").doesNotContain("CHILD_SAFETY",
				"sent to police", "watch out", staff.toString());

		// one that was not hidden, as the reporter's account is new: the brand decides the rest of it, the platform this
		UUID second = say(author, "second");
		reports.report(chat.newcomer().userId(), brand, second, ReportReason.THREAT);
		report(second, ReportReason.SPAM, 1);
		assertThat(brandSees("reports")).contains(second.toString(), "SPAM").doesNotContain("THREAT");
		brandDoes("messages/" + second + "/remove", REASON).andExpect(status().isNoContent());
		assertThat(platformSees("reports")).contains(second.toString(), "THREAT");
		platformDoes("messages/" + second + "/close-reports", "{}").andExpect(status().isNoContent());
		assertThat(platformSees("reports")).doesNotContain(second.toString());
		assertThat(brandSees("log")).doesNotContain("CLOSE_REPORTS");
	}

	@Test
	void nobodyIsNamedToTheBrandBeyondTheNickname() throws Exception {
		UUID message = say(author, "hello");
		report(message, ReportReason.SPAM, 1);
		brandDoes("messages/" + message + "/mute-author", MUTE).andExpect(status().isNoContent());
		for (String what : new String[] { "reports", "restrictions", "log" }) {
			assertThat(brandSees(what)).contains(author.nickname()).doesNotContain(author.collectorId().toString(),
					author.userId().toString(), "Realname", "@example.com", staff.toString());
			assertThat(platformSees(what)).contains(author.nickname()).doesNotContain(author.collectorId().toString(),
					author.userId().toString(), "Realname", "@example.com");
		}
	}

	@Test
	void aMutedPersonReadsButDoesNotWriteUntilItEndsOrIsLifted() throws Exception {
		UUID message = say(author, "hello");
		for (String hours : new String[] { "null", "0", "721" }) {
			brandDoes("messages/" + message + "/mute-author", "{\"reason\":\"SPAM\",\"hours\":" + hours + "}")
					.andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("BAD_DURATION"));
		}
		brandDoes("messages/" + message + "/mute-author", MUTE).andExpect(status().isNoContent());
		brandDoes("messages/" + message + "/mute-author", MUTE).andExpect(status().isConflict())
				.andExpect(jsonPath("$.reason").value("ALREADY_RESTRICTED"));
		assertThatThrownBy(() -> say(author, "again")).isInstanceOf(ChatRefusedException.class).hasMessage("MUTED");
		as(author, get(ROOMS + "/" + brand)).andExpect(jsonPath("$.refusal").value("MUTED"));
		assertThat(messages.history(author.userId(), brand, null).items()).hasSize(1);
		UUID here = brand;
		brand = chat.brand("ACTIVE");
		say(author, "another room is not affected");
		brand = here;

		brandDoes("restrictions/" + restriction(author) + "/lift", "{}").andExpect(status().isNoContent());
		say(author, "again");
		brandDoes("messages/" + message + "/mute-author", MUTE).andExpect(status().isNoContent());
		jdbc.update("UPDATE chat_restriction SET until = now() - interval '1 second' WHERE collector_id = ?",
				author.collectorId());
		say(author, "it is over");
	}

	@Test
	void aBannedPersonIsOutOfTheRoomButSeesTheDecisionAndCanAskAgain() throws Exception {
		UUID message = say(author, "hello");
		UUID retry = UUID.randomUUID();
		brandDoes("messages/" + message + "/ban-author", REASON).andExpect(status().isNoContent());
		String room = ROOMS + "/" + brand;
		for (MockHttpServletRequestBuilder request : List.of(get(room), get(room + "/messages"),
				get(room + "/messages?since=0"),
				post(room + "/messages").contentType(MediaType.APPLICATION_JSON)
						.content("{\"clientMessageId\":\"" + retry + "\",\"text\":\"x\"}"),
				post(room + "/messages/" + message + "/report").contentType(MediaType.APPLICATION_JSON)
						.content("{\"reason\":\"SPAM\"}"))) {
			as(author, request).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("BANNED"));
		}
		as(author, get(ROOMS)).andExpect(status().isOk());
		as(author, get(DECISIONS)).andExpect(jsonPath("$.items[0].action").value("BAN"))
				.andExpect(jsonPath("$.items[0].inForce").value(true));

		UUID appeal = appeal(author, "BAN");
		as(author, post(DECISIONS + "/" + decision(author, "BAN") + "/appeal").contentType(MediaType.APPLICATION_JSON)
				.content("{\"text\":\"please\"}")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.reason").value("ALREADY_APPEALED"));
		assertThat(platformSees("appeals")).contains(appeal.toString(), "It was a joke", author.nickname());
		platformDoes("appeals/" + appeal + "/reverse", "{}").andExpect(status().isNoContent());
		say(author, "back again");
		as(author, get(DECISIONS)).andExpect(jsonPath("$.items[0].appeal").value("REVERSED"))
				.andExpect(jsonPath("$.items[0].inForce").value(false));
		brandDoes("messages/" + message + "/ban-author", REASON).andExpect(status().isConflict())
				.andExpect(jsonPath("$.reason").value("OVERRULED"));
	}

	@Test
	void onlyThePlatformRestoresAndTheBrandCannotRemoveItAgain() throws Exception {
		UUID message = say(author, "your cards are too expensive");
		brandDoes("messages/" + message + "/remove", REASON).andExpect(status().isNoContent());
		brandDoes("messages/" + message + "/restore", "{}").andExpect(status().isNotFound());
		UUID appeal = appeal(author, "REMOVE");
		platformDoes("messages/" + message + "/restore", "{\"note\":\"criticism is fine\"}")
				.andExpect(status().isNoContent());
		assertThat(state(message)).isEqualTo("VISIBLE");
		assertThat(messages.history(author.userId(), brand, null).items()).hasSize(1);
		// restoring answered the appeal
		platformDoes("appeals/" + appeal + "/uphold", "{}").andExpect(status().isConflict());
		as(author, get(DECISIONS)).andExpect(jsonPath("$.items[0].appeal").value("REVERSED"));
		brandDoes("messages/" + message + "/remove", REASON).andExpect(jsonPath("$.reason").value("OVERRULED"));
		platformDoes("messages/" + message + "/remove", REASON).andExpect(status().isNoContent());
		// a new decision, so it can be asked about; the old one is not in force again
		as(author, get(DECISIONS)).andExpect(jsonPath("$.items[0].canAppeal").value(true))
				.andExpect(jsonPath("$.items[1].inForce").value(false));
		platformDoes("appeals/" + appeal(author, "REMOVE") + "/uphold", "{}").andExpect(status().isNoContent());
		assertThat(state(message)).isEqualTo("REMOVED");
	}

	@Test
	void whatThePlatformUndidTheBrandCannotDoAgainOverTheSameMessage() throws Exception {
		UUID restored = say(author, "too expensive");
		brandDoes("messages/" + restored + "/remove", REASON).andExpect(status().isNoContent());
		platformDoes("messages/" + restored + "/restore", "{}").andExpect(status().isNoContent());
		brandDoes("messages/" + restored + "/ban-author", REASON).andExpect(jsonPath("$.reason").value("OVERRULED"));

		// lifting does not make an appeal go away, and it cannot be started afresh before the platform has answered
		UUID message = say(author, "still too expensive");
		brandDoes("messages/" + message + "/mute-author", MUTE).andExpect(status().isNoContent());
		UUID appeal = appeal(author, "MUTE");
		brandDoes("restrictions/" + restriction(author) + "/lift", "{}").andExpect(status().isNoContent());
		assertThat(platformSees("appeals")).contains(appeal.toString());
		brandDoes("messages/" + message + "/mute-author", MUTE).andExpect(jsonPath("$.reason").value("APPEAL_OPEN"));
		// it is over by now, but reversing it still counts
		platformDoes("appeals/" + appeal + "/reverse", "{}").andExpect(status().isNoContent());
		brandDoes("messages/" + message + "/mute-author", MUTE).andExpect(jsonPath("$.reason").value("OVERRULED"));
		assertThat(brandSees("log")).contains("APPEAL_REVERSED");
	}

	@Test
	void theBrandsLogDoesNotGiveBackATextThePlatformTookAway() throws Exception {
		UUID message = say(author, "watch out");
		report(message, ReportReason.THREAT, 1);
		brandDoes("messages/" + message + "/mute-author", MUTE).andExpect(status().isNoContent());
		assertThat(brandSees("log")).contains("MUTE").doesNotContain("watch out");
		platformDoes("messages/" + message + "/remove", REASON).andExpect(status().isNoContent());
		brandDoes("messages/" + message + "/ban-author", REASON).andExpect(status().isNoContent());
		assertThat(brandSees("log")).contains("BAN").doesNotContain("watch out");
		assertThat(platformSees("log")).contains("watch out");
	}

	@Test
	void winningAnAppealLeavesAnUrgentReportNobodyLookedAtOpen() throws Exception {
		UUID message = say(author, "hello");
		reports.report(chat.newcomer().userId(), brand, message, ReportReason.CHILD_SAFETY);
		report(message, ReportReason.SPAM, 1);
		brandDoes("messages/" + message + "/remove", REASON).andExpect(status().isNoContent());
		platformDoes("appeals/" + appeal(author, "REMOVE") + "/reverse", "{}").andExpect(status().isNoContent());
		assertThat(state(message)).isEqualTo("VISIBLE");
		assertThat(platformSees("reports")).contains(message.toString(), "CHILD_SAFETY");
	}

	@Test
	void anAppealIsAnsweredOnce() throws Exception {
		UUID message = say(author, "hello");
		brandDoes("messages/" + message + "/remove", REASON).andExpect(status().isNoContent());
		UUID appeal = appeal(author, "REMOVE");
		CountDownLatch start = new CountDownLatch(1);
		List<Integer> answers = new java.util.ArrayList<>();
		try (var pool = Executors.newFixedThreadPool(2)) {
			List<Future<Integer>> all = new java.util.ArrayList<>();
			for (String answer : new String[] { "uphold", "reverse" }) {
				all.add(pool.submit(() -> {
					start.await();
					return platformDoes("appeals/" + appeal + "/" + answer, "{}").andReturn().getResponse().getStatus();
				}));
			}
			start.countDown();
			for (Future<Integer> one : all) {
				answers.add(one.get());
			}
		}
		assertThat(answers).containsExactlyInAnyOrder(204, 409);
		assertThat(jdbc.queryForObject("SELECT state FROM chat_appeal WHERE appeal_id = ?", String.class, appeal))
				.isEqualTo(state(message).equals("VISIBLE") ? "REVERSED" : "UPHELD");
	}

	@Test
	void everyRestrictionCanBeReachedHoweverManyThereAre() throws Exception {
		jdbc.update("""
				WITH a AS (INSERT INTO chat_moderation_action (action, brand_id, collector_id, actor_user_id, by_platform,
					reason, created_at) SELECT 'BAN', ?, ?, ?, false, 'SPAM', now() FROM generate_series(1, 101)
					RETURNING action_id, brand_id, collector_id)
				INSERT INTO chat_restriction (action_id, collector_id, brand_id, kind, by_platform)
				SELECT action_id, collector_id, brand_id, 'BAN', false FROM a
				""", brand, author.collectorId(), staff);
		long last = jdbc.queryForObject("SELECT min(action_no) FROM chat_moderation_action WHERE brand_id = ?",
				Long.class, brand) + 1;
		mockMvc.perform(get(ROOMS + "/" + brand + "/moderation/restrictions").with(brandAdmin()))
				.andExpect(jsonPath("$.items.length()").value(100)).andExpect(jsonPath("$.more").value(true))
				.andExpect(jsonPath("$.items[99].no").value(last));
		mockMvc.perform(get(ROOMS + "/" + brand + "/moderation/restrictions?before=" + last).with(brandAdmin()))
				.andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.more").value(false));
	}

	@Test
	void onlyOnesOwnDecisionsCanBeAppealedAndOnlyWhileInForce() throws Exception {
		UUID message = say(author, "hello");
		brandDoes("messages/" + message + "/mute-author", MUTE).andExpect(status().isNoContent());
		UUID decision = decision(author, "MUTE");
		String path = DECISIONS + "/" + decision + "/appeal";
		as(chat.newcomer(), post(path).contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"x\"}"))
				.andExpect(status().isNotFound());
		for (String text : new String[] { "null", "\"  \"", "\"" + "x".repeat(1001) + "\"", "\"a\\u0000b\"" }) {
			as(author, post(path).contentType(MediaType.APPLICATION_JSON).content("{\"text\":" + text + "}"))
					.andExpect(status().isBadRequest());
		}
		brandDoes("restrictions/" + restriction(author) + "/lift", "{}").andExpect(status().isNoContent());
		as(author, post(path).contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"x\"}"))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("NOT_IN_FORCE"));
	}

	@Test
	void aBanFromAllRoomsNeedsASecondFactorAndTheBrandCannotLiftIt() throws Exception {
		UUID message = say(author, "hello");
		String everywhere = "{\"reason\":\"HATE\",\"everywhere\":true}";
		String path = ADMIN + "/messages/" + message + "/ban-author";
		send(post(path), everywhere, platform(false)).andExpect(status().isForbidden())
				.andExpect(jsonPath("$.reason").value("STEP_UP_REQUIRED"));
		send(post(path), everywhere, platform(true)).andExpect(status().isNoContent());
		as(author, get(ROOMS)).andExpect(status().isForbidden());
		as(author, get(ROOMS + "/" + chat.brand("ACTIVE"))).andExpect(status().isForbidden());

		UUID restriction = restriction(author);
		assertThat(brandSees("restrictions")).doesNotContain(restriction.toString());
		brandDoes("restrictions/" + restriction + "/lift", "{}").andExpect(status().isNotFound());
		UUID appeal = appeal(author, "BAN");
		send(post(ADMIN + "/appeals/" + appeal + "/reverse"), "{}", platform(false)).andExpect(status().isForbidden());
		send(post(ADMIN + "/appeals/" + appeal + "/reverse"), "{}", platform(true)).andExpect(status().isNoContent());
		as(author, get(ROOMS)).andExpect(status().isOk());
	}

	@Test
	void theBrandCannotLiftWhatThePlatformOrAnotherBrandImposed() throws Exception {
		UUID message = say(author, "hello");
		platformDoes("messages/" + message + "/mute-author", MUTE).andExpect(status().isNoContent());
		UUID restriction = restriction(author);
		brandDoes("restrictions/" + restriction + "/lift", "{}").andExpect(status().isNotFound());
		brandDoes("messages/" + message + "/mute-author", MUTE).andExpect(status().isNoContent());
		UUID own = jdbc.queryForObject("SELECT restriction_id FROM chat_restriction WHERE collector_id = ? "
				+ "AND NOT by_platform", UUID.class, author.collectorId());
		UUID other = chat.brand("ACTIVE");
		send(post(ROOMS + "/" + other + "/moderation/restrictions/" + own + "/lift"), "{}",
				brandRole(staff, other, "BRAND_ADMIN", "CHAT_ROOM:MODERATE")).andExpect(status().isNotFound());
		brandDoes("restrictions/" + own + "/lift", "{}").andExpect(status().isNoContent());
		assertThatThrownBy(() -> say(author, "still muted")).hasMessage("MUTED");
	}

	@Test
	void nothingIsPostedOnceABanIsThere() throws Exception {
		for (boolean everywhere : new boolean[] { false, true }) {
			Account person = chat.writer();
			UUID message = say(person, "hello");
			chat.forgetLimits(person);
			Moderator moderator = new Moderator(staff, true, true);
			CountDownLatch banned = new CountDownLatch(1);
			CountDownLatch commit = new CountDownLatch(1);
			try (var pool = Executors.newFixedThreadPool(2)) {
				Future<?> ban = pool.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
					moderation.restrict(moderator, null, message, RestrictionKind.BAN, ReportReason.HATE, null, null,
							everywhere);
					banned.countDown();
					try {
						commit.await(10, TimeUnit.SECONDS);
					}
					catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
					}
				}));
				assertThat(banned.await(10, TimeUnit.SECONDS)).isTrue();
				Future<?> post = pool
						.submit(() -> messages.post(person.userId(), brand, UUID.randomUUID(), "one more"));
				// the ban is not committed, so the post must wait for it and not slip through
				assertThatThrownBy(() -> post.get(500, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
				commit.countDown();
				ban.get();
				assertThatThrownBy(post::get).isInstanceOf(ExecutionException.class)
						.hasCauseInstanceOf(ChatAccessDeniedException.class);
			}
		}
	}

	@Test
	void ofTwoModeratorsOnOneMessageOnlyOneDecides() throws Exception {
		UUID message = say(author, "hello");
		Moderator moderator = new Moderator(staff, true, false);
		CountDownLatch start = new CountDownLatch(1);
		int refused = 0;
		try (var pool = Executors.newFixedThreadPool(4)) {
			List<Future<?>> all = new java.util.ArrayList<>();
			for (int i = 0; i < 4; i++) {
				all.add(pool.submit(() -> {
					start.await();
					moderation.remove(moderator, null, message, ReportReason.SPAM, null);
					return null;
				}));
			}
			start.countDown();
			for (Future<?> one : all) {
				try {
					one.get();
				}
				catch (ExecutionException ex) {
					assertThat(ex).hasCauseInstanceOf(ModerationRefusedException.class);
					refused++;
				}
			}
		}
		assertThat(refused).isEqualTo(3);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_moderation_action WHERE message_id = ?",
				Integer.class, message)).isEqualTo(1);
	}

	@Test
	void whatItsAuthorDeletedNobodyBringsBack() throws Exception {
		UUID message = say(author, "hello");
		report(message, ReportReason.SPAM, 1);
		messages.deleteOwn(author.userId(), brand, message);
		assertThat(brandSees("reports")).contains(message.toString(), "DELETED");
		brandDoes("messages/" + message + "/remove", REASON).andExpect(status().isConflict());
		platformDoes("messages/" + message + "/restore", "{}").andExpect(status().isConflict());
		brandDoes("messages/" + message + "/close-reports", "{}").andExpect(status().isNoContent());
		brandDoes("messages/" + message + "/close-reports", "{}").andExpect(status().isConflict());
		assertThat(state(message)).isEqualTo("DELETED");
	}

	@Test
	void slowModeMakesPeopleWaitInThatRoomOnly() throws Exception {
		say(author, "one");
		jdbc.update("UPDATE chat_message SET created_at = now() - interval '10 seconds' WHERE author_collector_id = ?",
				author.collectorId());
		String path = ROOMS + "/" + brand + "/moderation/slow-mode";
		for (int i = 0; i < 2; i++) {
			send(put(path), "{\"on\":true}", brandAdmin()).andExpect(status().isNoContent());
		}
		assertThatThrownBy(() -> messages.post(author.userId(), brand, UUID.randomUUID(), "two"))
				.hasMessage("SLOW_MODE");
		messages.post(author.userId(), chat.brand("ACTIVE"), UUID.randomUUID(), "elsewhere");
		send(put(path), "{\"on\":false}", brandAdmin()).andExpect(status().isNoContent());
		say(author, "two");
		assertThat(jdbc.queryForList("SELECT action FROM chat_moderation_action WHERE brand_id = ? ORDER BY action_no",
				String.class, brand)).containsExactly("SLOW_MODE_ON", "SLOW_MODE_OFF");
	}

	@Test
	void theLogIsWrittenOnce() throws Exception {
		UUID message = say(author, "hello");
		brandDoes("messages/" + message + "/remove", REASON).andExpect(status().isNoContent());
		assertThatThrownBy(() -> jdbc.update("UPDATE chat_moderation_action SET reason = 'SPAM' WHERE message_id = ?",
				message)).isInstanceOf(DataAccessException.class).hasMessageContaining("written once");
	}
}
