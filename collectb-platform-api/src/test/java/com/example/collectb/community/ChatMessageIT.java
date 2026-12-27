package com.example.collectb.community;

import static com.example.collectb.community.ChatTestSupport.ROOMS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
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
import com.example.collectb.community.service.ChatRefusedException;

/** CM-03: writing, reading and deleting in a room: the conditions, the limits, the numbering and what must not leak. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class ChatMessageIT {

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private ChatMessageService messages;
	private ChatTestSupport chat;
	private UUID brand;

	@BeforeEach
	void support() {
		chat = new ChatTestSupport(mockMvc, jdbc);
		brand = chat.brand("ACTIVE");
	}

	private String path() {
		return ROOMS + "/" + brand + "/messages";
	}

	private ResultActions say(Account account, UUID clientId, String text) throws Exception {
		return mockMvc.perform(post(path()).header("Authorization", account.bearer())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"clientMessageId\":\"" + clientId + "\",\"text\":\"" + text + "\"}"));
	}

	private ResultActions say(Account account, String text) throws Exception {
		return say(account, UUID.randomUUID(), text);
	}

	private ResultActions read(Account account, String query) throws Exception {
		return mockMvc.perform(get(path() + query).header("Authorization", account.bearer()));
	}

	private void refusalIs(Account account, String reason) throws Exception {
		mockMvc.perform(get(ROOMS + "/" + brand).header("Authorization", account.bearer()))
				.andExpect(jsonPath("$.refusal").value(reason));
		say(account, "hello").andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value(reason));
	}

	@Test
	void aNewcomerIsToldStepByStepWhatIsMissing() throws Exception {
		Account ada = chat.newcomer();
		refusalIs(ada, "BIRTH_DATE_MISSING");
		chat.age(ada, 13);
		refusalIs(ada, "NICKNAME_MISSING");
		mockMvc.perform(put("/api/v1/collectors/me/nickname").header("Authorization", ada.bearer())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"nickname\":\"n_" + ChatTestSupport.letters() + "\"}"))
				.andExpect(status().isOk());
		refusalIs(ada, "RULES_NOT_ACCEPTED");
		for (int version : new int[] { 2, 1 }) {
			mockMvc.perform(post("/api/v1/community/me/rules").header("Authorization", ada.bearer())
					.contentType(MediaType.APPLICATION_JSON).content("{\"version\":" + version + "}"))
					.andExpect(version == 1 ? status().isNoContent() : status().isConflict());
		}
		mockMvc.perform(get(ROOMS + "/" + brand).header("Authorization", ada.bearer()))
				.andExpect(jsonPath("$.refusal").doesNotExist());
		say(ada, "hello").andExpect(status().isCreated());

		jdbc.update("UPDATE brand SET license_status = 'SUSPENDED' WHERE brand_id = ?", brand);
		refusalIs(ada, "ROOM_READ_ONLY");
		read(ada, "").andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1));
	}

	@Test
	void theFactsAreReadWhenPostingNotFromTheToken() throws Exception {
		Account ada = chat.writer();
		say(ada, "hello").andExpect(status().isCreated());
		chat.forgetLimits(ada);
		chat.setStatus(ada, "SUSPENDED");
		say(ada, "again").andExpect(status().isForbidden());
		read(ada, "").andExpect(status().isForbidden());
		chat.setStatus(ada, "ACTIVE");
		chat.age(ada, 12);
		say(ada, "again").andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("TOO_YOUNG"));
	}

	@Test
	void othersSeeTheNicknameAndNothingElseAboutTheAuthor() throws Exception {
		Account ada = chat.writer();
		Account bob = chat.newcomer();
		say(ada, "hello").andExpect(status().isCreated()).andExpect(jsonPath("$.mine").value(true));

		for (String query : new String[] { "", "?since=0" }) {
			String seen = read(bob, query).andExpect(status().isOk())
					.andExpect(jsonPath("$.items[0].nickname").value(ada.nickname()))
					.andExpect(jsonPath("$.items[0].text").value("hello"))
					.andExpect(jsonPath("$.items[0].mine").value(false)).andReturn().getResponse()
					.getContentAsString();
			assertThat(seen).doesNotContain(ada.collectorId().toString(), ada.userId().toString(), "Secret Realname",
					"@example.com", "birth", "uthorCollector");
		}
		chat.setStatus(ada, "CLOSED");
		String after = read(bob, "").andExpect(jsonPath("$.items[0].formerCollector").value(true)).andReturn()
				.getResponse().getContentAsString();
		assertThat(after).doesNotContain(ada.nickname());
	}

	@Test
	void aRepeatedSendIsOneMessageAndSkipsTheLimits() throws Exception {
		Account ada = chat.writer();
		UUID id = UUID.randomUUID();
		String first = say(ada, id, "hello").andExpect(status().isCreated()).andReturn().getResponse()
				.getContentAsString();
		assertThat(say(ada, id, " hello ").andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
				.isEqualTo(first);
		say(ada, id, "other").andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("ID_REUSED"));
		// the id is the author's own: somebody else may use the same one
		say(chat.writer(), id, "mine").andExpect(status().isCreated());
	}

	@Test
	void thereIsALimitPerPersonAcrossRooms() throws Exception {
		Account ada = chat.writer();
		say(ada, "one").andExpect(status().isCreated());
		brand = chat.brand("ACTIVE");
		say(ada, "two").andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.reason").value("TOO_FAST"));
		for (int i = 0; i < 19; i++) {
			jdbc.update("UPDATE chat_message SET created_at = now() - interval '1 minute' WHERE author_collector_id = ?",
					ada.collectorId());
			say(ada, "more " + i).andExpect(status().isCreated());
		}
		jdbc.update("UPDATE chat_message SET created_at = now() - interval '1 minute' WHERE author_collector_id = ?",
				ada.collectorId());
		say(ada, "too many").andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.reason").value("TOO_MANY"));
		chat.forgetLimits(ada);
		say(ada, "later").andExpect(status().isCreated());
	}

	@Test
	void onlyTheAuthorCanDeleteAndReadersLearnOfIt() throws Exception {
		Account ada = chat.writer();
		Account bob = chat.writer();
		say(ada, "oops").andExpect(status().isCreated());
		Page seen = messages.history(bob.userId(), brand, null);
		UUID messageId = seen.items().getFirst().messageId();

		mockMvc.perform(delete(path() + "/" + messageId).header("Authorization", bob.bearer()))
				.andExpect(status().isNotFound());
		mockMvc.perform(delete(ROOMS + "/" + chat.brand("ACTIVE") + "/messages/" + messageId)
				.header("Authorization", ada.bearer())).andExpect(status().isNotFound());
		for (int i = 0; i < 2; i++) {
			mockMvc.perform(delete(path() + "/" + messageId).header("Authorization", ada.bearer()))
					.andExpect(status().isNoContent());
		}
		assertThat(messages.history(bob.userId(), brand, null).cursor()).as("one change").isEqualTo(seen.cursor() + 1);
		String change = read(bob, "?since=" + seen.cursor()).andExpect(jsonPath("$.items.length()").value(1))
				.andExpect(jsonPath("$.items[0].messageId").value(messageId.toString()))
				.andExpect(jsonPath("$.items[0].deleted").value(true)).andReturn().getResponse().getContentAsString();
		assertThat(change).doesNotContain("oops", ada.nickname());
		read(bob, "").andExpect(jsonPath("$.items.length()").value(0));
		say(ada, "right away").andExpect(status().isTooManyRequests());
	}

	@Test
	void refusedMessagesAreLimitedToo() throws Exception {
		Account ada = chat.writer();
		for (int i = 0; i < 60; i++) {
			say(ada, "www.x.example").andExpect(status().isBadRequest());
		}
		say(ada, "www.x.example").andExpect(status().isTooManyRequests());
	}

	@Test
	void historyComesInPagesOldestFirst() throws Exception {
		Account ada = chat.writer();
		for (int i = 1; i <= 60; i++) {
			messages.post(ada.userId(), brand, UUID.randomUUID(), "number " + i);
			chat.forgetLimits(ada);
		}
		Page newest = messages.history(ada.userId(), brand, null);
		assertThat(newest.items()).hasSize(50).first().extracting(m -> m.body()).isEqualTo("number 11");
		assertThat(newest.more()).isTrue();
		Page older = messages.history(ada.userId(), brand, newest.items().getFirst().position());
		assertThat(older.items()).hasSize(10).last().extracting(m -> m.body()).isEqualTo("number 10");
		assertThat(older.more()).isFalse();

		Page changes = messages.changes(ada.userId(), brand, 0);
		assertThat(changes.more()).isTrue();
		assertThat(messages.changes(ada.userId(), brand, changes.cursor()).items()).hasSize(10);
		assertThat(messages.changes(ada.userId(), brand, newest.cursor()).items()).isEmpty();
	}

	@Test
	void aReaderMissesNothingWhileManyWriteAtOnce() throws Exception {
		List<Account> writers = new ArrayList<>();
		for (int i = 0; i < 8; i++) {
			writers.add(chat.writer());
		}
		Account reader = chat.newcomer();
		int each = 10;
		Set<String> seen = new HashSet<>();
		try (var pool = Executors.newFixedThreadPool(writers.size())) {
			List<Future<?>> writing = new ArrayList<>();
			for (Account writer : writers) {
				writing.add(pool.submit(() -> {
					for (int i = 0; i < each; i++) {
						messages.post(writer.userId(), brand, UUID.randomUUID(), writer.nickname() + " says " + i);
						chat.forgetLimits(writer);
					}
				}));
			}
			long cursor = 0;
			boolean last = false;
			while (true) {
				Page page = messages.changes(reader.userId(), brand, cursor);
				page.items().forEach(message -> assertThat(seen.add(message.body())).isTrue());
				cursor = page.cursor();
				if (last && !page.more()) {
					break;
				}
				last = writing.stream().allMatch(Future::isDone);
			}
			for (Future<?> writer : writing) {
				writer.get();
			}
		}
		assertThat(seen).hasSize(writers.size() * each);
	}

	@Test
	void onePersonSendingAtOnceGetsOneMessageThrough() throws Exception {
		Account ada = chat.writer();
		assertThat(together(6, () -> messages.post(ada.userId(), brand, UUID.randomUUID(), "spam"))).isOne();
		chat.forgetLimits(ada);
		UUID id = UUID.randomUUID();
		assertThat(together(6, () -> messages.post(ada.userId(), brand, id, "once"))).isEqualTo(6);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_message WHERE brand_id = ?", Integer.class, brand))
				.isEqualTo(2);
	}

	private static int together(int times, Callable<?> action) throws Exception {
		CountDownLatch start = new CountDownLatch(1);
		int passed = 0;
		try (var pool = Executors.newFixedThreadPool(times)) {
			List<Future<Boolean>> results = new ArrayList<>();
			for (int i = 0; i < times; i++) {
				results.add(pool.submit(() -> {
					start.await();
					try {
						action.call();
						return true;
					}
					catch (ChatRefusedException refused) {
						return false;
					}
				}));
			}
			start.countDown();
			for (Future<Boolean> result : results) {
				passed += result.get() ? 1 : 0;
			}
		}
		return passed;
	}
}
