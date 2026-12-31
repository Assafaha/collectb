package com.example.collectb.community;

import static com.example.collectb.community.ChatTestSupport.ROOMS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.community.ChatTestSupport.Account;
import com.example.collectb.community.service.ChatMessageService;
import com.example.collectb.community.service.ChatMessageService.Page;
import com.example.collectb.community.service.ChatReportService;
import com.example.collectb.community.service.ReportReason;

/** CM-05: reporting and blocking: what hides a message, for whom, and what nobody may learn. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class ChatReportIT {

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private ChatMessageService messages;
	@Autowired
	private ChatReportService reports;
	private ChatTestSupport chat;
	private UUID brand;
	private Account author;

	@BeforeEach
	void support() throws Exception {
		chat = new ChatTestSupport(mockMvc, jdbc);
		brand = chat.brand("ACTIVE");
		author = chat.writer();
	}

	private UUID say(Account account, String text) {
		chat.forgetLimits(account);
		return messages.post(account.userId(), brand, UUID.randomUUID(), text).message().messageId();
	}

	private ResultActions act(Account account, UUID message, String action, String body) throws Exception {
		return mockMvc.perform(post(ROOMS + "/" + brand + "/messages/" + message + "/" + action)
				.header("Authorization", account.bearer()).contentType(MediaType.APPLICATION_JSON).content(body));
	}

	private void report(Account account, UUID message, String reason) throws Exception {
		act(account, message, "report", "{\"reason\":\"" + reason + "\"}").andExpect(status().isNoContent())
				.andExpect(content().string(""));
	}

	private String state(UUID message) {
		return jdbc.queryForObject("SELECT state FROM chat_message WHERE message_id = ?", String.class, message);
	}

	@Test
	void theThirdPersonsReportHidesTheMessageForEverybody() throws Exception {
		Account reader = chat.newcomer();
		UUID message = say(author, "buy my stuff");
		long cursor = messages.history(reader.userId(), brand, null).cursor();
		Account first = chat.reporter();
		report(first, message, "SPAM");
		report(first, message, "OTHER");
		report(chat.reporter(), message, "SPAM");
		assertThat(state(message)).isEqualTo("VISIBLE");
		report(chat.reporter(), message, "INSULT");
		assertThat(state(message)).isEqualTo("HELD");
		report(chat.reporter(), message, "HATE");

		String seen = mockMvc.perform(get(ROOMS + "/" + brand + "/messages?since=" + cursor)
				.header("Authorization", reader.bearer())).andExpect(jsonPath("$.items.length()").value(1))
				.andExpect(jsonPath("$.items[0].deleted").value(true)).andReturn().getResponse().getContentAsString();
		assertThat(seen).doesNotContain("buy my stuff", author.nickname(), "HELD");
		for (Account account : List.of(reader, author, first)) {
			assertThat(messages.history(account.userId(), brand, null).items()).isEmpty();
		}
	}

	@Test
	void threatsAndChildSafetyHideAtOnce() throws Exception {
		for (String reason : new String[] { "THREAT", "CHILD_SAFETY" }) {
			UUID message = say(author, "something bad");
			report(chat.reporter(), message, reason);
			assertThat(state(message)).isEqualTo("HELD");
		}
	}

	@Test
	void reportsFromNewAccountsAndAboutNicknamesAreKeptButHideNothing() throws Exception {
		UUID message = say(author, "hello");
		for (int i = 0; i < 3; i++) {
			report(chat.newcomer(), message, i == 0 ? "THREAT" : "SPAM");
			report(chat.reporter(), message, "NICKNAME");
		}
		assertThat(state(message)).isEqualTo("VISIBLE");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_report WHERE message_id = ?", Integer.class, message))
				.isEqualTo(6);
	}

	@Test
	void onePersonCannotSilenceARoomWithUrgentReports() throws Exception {
		Account angry = chat.reporter();
		for (int i = 1; i <= 6; i++) {
			UUID message = say(author, "message " + i);
			report(angry, message, "THREAT");
			assertThat(state(message)).isEqualTo(i <= 5 ? "HELD" : "VISIBLE");
		}
	}

	@Test
	void waitingADayAndReportingAgainDoesNotGetAroundTheDailyLimit() throws Exception {
		Account angry = chat.reporter();
		List<UUID> said = new ArrayList<>();
		for (int i = 0; i < 7; i++) {
			UUID message = say(author, "message " + i);
			said.add(message);
			report(angry, message, "SPAM");
		}
		jdbc.update("UPDATE chat_report SET created_at = created_at - interval '2 days' WHERE reporter_collector_id = ?",
				angry.collectorId());
		for (UUID message : said) {
			report(angry, message, "THREAT");
		}
		assertThat(said).filteredOn(message -> state(message).equals("HELD")).hasSize(5);
		// beyond the limit, then sent again: the same person's old reports still count from when they were last sent
		report(angry, said.get(6), "THREAT");
		assertThat(state(said.get(6))).isEqualTo("VISIBLE");
	}

	@Test
	void theDailyLimitHoldsAcrossRoomsAtTheSameTime() throws Exception {
		Account angry = chat.reporter();
		List<UUID[]> targets = new ArrayList<>();
		for (int i = 0; i < 8; i++) {
			brand = chat.brand("ACTIVE");
			targets.add(new UUID[] { brand, say(author, "message " + i) });
		}
		CountDownLatch start = new CountDownLatch(1);
		try (var pool = Executors.newFixedThreadPool(targets.size())) {
			List<Future<?>> sent = new ArrayList<>();
			for (UUID[] target : targets) {
				sent.add(pool.submit(() -> {
					start.await();
					reports.report(angry.userId(), target[0], target[1], ReportReason.THREAT);
					return null;
				}));
			}
			start.countDown();
			for (Future<?> one : sent) {
				one.get();
			}
		}
		assertThat(targets).filteredOn(target -> state(target[1]).equals("HELD")).hasSize(5);
	}

	@Test
	void aLaterReportCorrectsTheReasonButNeverMakesAnUrgentOneOrdinary() throws Exception {
		UUID message = say(author, "hello");
		Account reporter = chat.reporter();
		for (String[] step : new String[][] { { "SPAM", "SPAM" }, { "THREAT", "THREAT" }, { "OTHER", "THREAT" } }) {
			report(reporter, message, step[0]);
			assertThat(jdbc.queryForObject("SELECT reason FROM chat_report WHERE message_id = ?", String.class, message))
					.isEqualTo(step[1]);
		}
		assertThat(state(message)).isEqualTo("HELD");
	}

	@Test
	void reportsSentTogetherAreCountedInTurn() throws Exception {
		UUID message = say(author, "hello");
		long before = messages.history(author.userId(), brand, null).cursor();
		List<Account> reporters = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			reporters.add(chat.reporter());
		}
		CountDownLatch start = new CountDownLatch(1);
		try (var pool = Executors.newFixedThreadPool(reporters.size())) {
			List<Future<?>> sent = new ArrayList<>();
			for (Account reporter : reporters) {
				sent.add(pool.submit(() -> {
					start.await();
					reports.report(reporter.userId(), brand, message, ReportReason.SPAM);
					return null;
				}));
			}
			start.countDown();
			for (Future<?> one : sent) {
				one.get();
			}
		}
		assertThat(state(message)).isEqualTo("HELD");
		assertThat(messages.history(author.userId(), brand, null).cursor()).as("hidden once").isEqualTo(before + 1);
	}

	@Test
	void onlyOthersMessagesInThisRoomCanBeReportedOrBlocked() throws Exception {
		UUID message = say(author, "hello");
		act(author, message, "report", "{\"reason\":\"SPAM\"}").andExpect(status().isNotFound());
		act(author, message, "block-author", "").andExpect(status().isNotFound());
		Account other = chat.reporter();
		for (String body : new String[] { "{}", "{\"reason\":\"NONSENSE\"}" }) {
			act(other, message, "report", body).andExpect(status().isBadRequest());
		}
		brand = chat.brand("ACTIVE");
		act(other, message, "report", "{\"reason\":\"SPAM\"}").andExpect(status().isNotFound());
		act(other, message, "block-author", "").andExpect(status().isNotFound());
		chat.setStatus(other, "SUSPENDED");
		act(other, message, "report", "{\"reason\":\"SPAM\"}").andExpect(status().isForbidden());
	}

	@Test
	void deletingAndReportingCanMeet() throws Exception {
		UUID deleted = say(author, "threat");
		messages.deleteOwn(author.userId(), brand, deleted);
		report(chat.reporter(), deleted, "THREAT");
		assertThat(state(deleted)).isEqualTo("DELETED");
		assertThat(jdbc.queryForObject("SELECT body FROM chat_message WHERE message_id = ?", String.class, deleted))
				.isEqualTo("threat");

		UUID held = say(author, "threat");
		report(chat.reporter(), held, "THREAT");
		long hidden = messages.history(author.userId(), brand, null).cursor();
		messages.deleteOwn(author.userId(), brand, held);
		assertThat(state(held)).isEqualTo("DELETED");
		assertThat(messages.history(author.userId(), brand, null).cursor()).as("nobody can tell").isEqualTo(hidden);

		// whose message is gone cannot be found out by blocking its author
		act(chat.reporter(), held, "block-author", "").andExpect(status().isNotFound());
		act(chat.reporter(), deleted, "block-author", "").andExpect(status().isNotFound());
	}

	@Test
	void aBlockedPersonIsGoneFromEveryRoomForTheBlockerOnly() throws Exception {
		Account blocker = chat.writer();
		Account other = chat.newcomer();
		UUID message = say(author, "one");
		say(blocker, "two");
		for (int i = 0; i < 2; i++) {
			act(blocker, message, "block-author", "").andExpect(status().isNoContent());
		}
		assertThat(messages.history(blocker.userId(), brand, null).items()).extracting(m -> m.body())
				.containsExactly("two");
		assertThat(messages.history(other.userId(), brand, null).items()).hasSize(2);
		long before = messages.history(blocker.userId(), brand, null).cursor();
		UUID deleted = say(author, "three");
		messages.deleteOwn(author.userId(), brand, deleted);
		assertThat(messages.changes(blocker.userId(), brand, before).items()).as("another tab may show it").singleElement()
				.matches(m -> m.deleted() && m.messageId().equals(deleted));
		assertThat(messages.history(author.userId(), brand, null).items()).as("works one way").hasSize(2);

		brand = chat.brand("ACTIVE");
		for (int i = 0; i < 55; i++) {
			say(author, "noise " + i);
		}
		say(blocker, "after the noise");
		Page first = messages.changes(blocker.userId(), brand, 0);
		assertThat(first.items()).isEmpty();
		assertThat(first.more()).isTrue();
		assertThat(messages.changes(blocker.userId(), brand, first.cursor()).items()).extracting(m -> m.body())
				.containsExactly("after the noise");
	}

	@Test
	void blocksAreListedByNameAndOnlyTheirOwnerCanLiftThem() throws Exception {
		Account blocker = chat.newcomer();
		UUID message = say(author, "hello");
		act(blocker, message, "block-author", "").andExpect(status().isNoContent());
		String list = mockMvc.perform(get("/api/v1/community/me/blocks").header("Authorization", blocker.bearer()))
				.andExpect(jsonPath("$.items.length()").value(1))
				.andExpect(jsonPath("$.items[0].nickname").value(author.nickname())).andReturn().getResponse()
				.getContentAsString();
		assertThat(list).doesNotContain(author.collectorId().toString(), author.userId().toString());
		String id = list.split("\"blockId\":\"")[1].split("\"")[0];

		for (Account account : List.of(author, blocker)) {
			mockMvc.perform(delete("/api/v1/community/me/blocks/" + id).header("Authorization", account.bearer()))
					.andExpect(status().isNoContent());
			assertThat(messages.history(blocker.userId(), brand, null).items()).hasSize(account == blocker ? 1 : 0);
		}
		mockMvc.perform(get("/api/v1/community/me/blocks").header("Authorization", author.bearer()))
				.andExpect(jsonPath("$.items.length()").value(0));
	}
}
