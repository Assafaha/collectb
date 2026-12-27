package com.example.collectb.collector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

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
import com.example.collectb.collector.service.NicknameRefusedException;
import com.example.collectb.collector.service.NicknameService;

/** CM-01: the public nickname: unique, rarely changed, held after it is given up, and never a brand's name. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class CollectorNicknameIT {

	private static final String UNAVAILABLE = "That nickname is not available";

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private NicknameService nicknames;

	private record Account(String token, UUID userId) {
	}

	private Account register() throws Exception {
		String email = "nick-" + UUID.randomUUID() + "@example.com";
		String response = mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "displayName": "Real Name", "password": "Abc12345!"}
						""".formatted(email))).andExpect(status().isCreated()).andReturn().getResponse()
				.getContentAsString();
		return new Account(response.split("\"accessToken\":\"")[1].split("\"")[0],
				jdbc.queryForObject("SELECT user_id FROM platform_user WHERE email = ?", UUID.class, email));
	}

	private ResultActions choose(Account account, String nickname) throws Exception {
		return mockMvc.perform(put("/api/v1/collectors/me/nickname")
				.header("Authorization", "Bearer " + account.token()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"nickname\":\"" + nickname + "\"}"));
	}

	/** Letters only: a nickname with many digits is refused. */
	private static String unique() {
		StringBuilder name = new StringBuilder("N");
		UUID.randomUUID().toString().replace("-", "").substring(0, 12).chars()
				.map(c -> Character.isDigit(c) ? c - '0' + 'k' : c).forEach(name::appendCodePoint);
		return name.toString();
	}

	private void changedDaysAgo(Account account, int days) {
		jdbc.update("UPDATE collector SET nickname_changed_at = now() - make_interval(days => ?) WHERE user_id = ?",
				days, account.userId());
	}

	@Test
	void aNicknameIsUniqueWhateverTheCapitals() throws Exception {
		Account ada = register();
		Account bob = register();
		String name = unique();

		mockMvc.perform(get("/api/v1/collectors/me").header("Authorization", "Bearer " + ada.token()))
				.andExpect(jsonPath("$.nickname").doesNotExist());
		choose(ada, name).andExpect(status().isOk()).andExpect(jsonPath("$.nickname").value(name))
				.andExpect(jsonPath("$.nicknameChangeableFrom").exists());
		choose(ada, name).andExpect(status().isOk());
		choose(bob, name.toUpperCase()).andExpect(status().isConflict()).andExpect(content().string(UNAVAILABLE));
	}

	@Test
	void itChangesOnceEveryThirtyDays() throws Exception {
		Account ada = register();
		choose(ada, unique()).andExpect(status().isOk());
		choose(ada, unique()).andExpect(status().isConflict());
		changedDaysAgo(ada, 29);
		choose(ada, unique()).andExpect(status().isConflict());
		changedDaysAgo(ada, 31);
		choose(ada, unique()).andExpect(status().isOk());
	}

	@Test
	void aGivenUpNicknameIsHeldForItsLastOwner() throws Exception {
		Account ada = register();
		Account bob = register();
		String first = unique();
		choose(ada, first).andExpect(status().isOk());
		changedDaysAgo(ada, 31);
		choose(ada, unique()).andExpect(status().isOk());

		choose(bob, first).andExpect(status().isConflict()).andExpect(content().string(UNAVAILABLE));
		changedDaysAgo(ada, 31);
		choose(ada, first).andExpect(status().isOk());

		changedDaysAgo(ada, 31);
		choose(ada, unique()).andExpect(status().isOk());
		jdbc.update("UPDATE collector_nickname SET released_at = now() - interval '91 days' WHERE nickname_key = ?",
				first.toLowerCase());
		choose(bob, first).andExpect(status().isOk());
	}

	@Test
	void aRefusedChangeKeepsTheOldNickname() throws Exception {
		Account ada = register();
		Account bob = register();
		String hers = unique();
		String his = unique();
		choose(ada, hers).andExpect(status().isOk());
		choose(bob, his).andExpect(status().isOk());
		changedDaysAgo(bob, 31);

		choose(bob, hers).andExpect(status().isConflict());
		assertThat(jdbc.queryForObject("SELECT count(*) FROM collector_nickname WHERE nickname_key = ? "
				+ "AND released_at IS NULL", Integer.class, his.toLowerCase())).isOne();
	}

	@Test
	void brandAndPlatformNamesAndBadFormsAreRefused() throws Exception {
		Account ada = register();
		String brand = "Brand" + unique().substring(0, 8);
		jdbc.update("INSERT INTO brand (brand_id, brand_code, name, license_status, created_by_user_id) "
				+ "VALUES (gen_random_uuid(), ?, ?, 'DRAFT', ?)", brand.toUpperCase(), brand, ada.userId());
		for (String name : new String[] { brand, brand.toLowerCase(), "Br_" + brand.substring(2), "admin", "Admin_1",
				"CollectB_help", "the_official_one", brand + "_Team", "team" + brand, "Adm1n", "C0llectb", "0501234567",
				"050_123_4567" }) {
			choose(ada, name).andExpect(status().isConflict()).andExpect(content().string(UNAVAILABLE));
		}
		for (String name : new String[] { "", "ab", "a".repeat(21), "two words", "Pok\u00e9fan", "\u0430dam", "a-b-c",
				"<b>x</b>" }) {
			choose(ada, name).andExpect(status().isBadRequest());
		}
		choose(ada, brand + "_fan").andExpect(status().isOk());
	}

	@Test
	void onlyAnActiveCollectorCanChoose() throws Exception {
		Account ada = register();
		jdbc.update("UPDATE collector SET account_status = 'SUSPENDED' WHERE user_id = ?", ada.userId());
		choose(ada, unique()).andExpect(status().isConflict());
		mockMvc.perform(put("/api/v1/collectors/me/nickname").contentType(MediaType.APPLICATION_JSON)
				.content("{\"nickname\":\"someone\"}"))
				.andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(401, 403, 302));
	}

	@Test
	void twoCollectorsClaimingOneNameAtOnceGetItOnce() throws Exception {
		List<Account> accounts = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			accounts.add(register());
		}
		String name = unique();
		CountDownLatch start = new CountDownLatch(1);
		int taken = 0;
		try (var pool = Executors.newFixedThreadPool(accounts.size())) {
			List<Future<Boolean>> results = new ArrayList<>();
			for (Account account : accounts) {
				results.add(pool.submit(() -> {
					start.await();
					try {
						nicknames.choose(account.userId(), name);
						return true;
					}
					catch (NicknameRefusedException refused) {
						return false;
					}
				}));
			}
			start.countDown();
			for (Future<Boolean> result : results) {
				taken += result.get() ? 1 : 0;
			}
		}
		assertThat(taken).isOne();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM collector WHERE lower(nickname) = ?", Integer.class,
				name.toLowerCase())).isOne();
	}
}
