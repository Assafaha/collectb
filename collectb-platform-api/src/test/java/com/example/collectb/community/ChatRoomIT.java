package com.example.collectb.community;

import static com.example.collectb.community.ChatTestSupport.ROOMS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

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

/** CM-02: which rooms there are, and who may enter. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class ChatRoomIT {

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private JdbcTemplate jdbc;
	private ChatTestSupport chat;

	@BeforeEach
	void support() {
		chat = new ChatTestSupport(mockMvc, jdbc);
	}

	private ResultActions read(Account account, String path) throws Exception {
		return mockMvc.perform(get(path).header("Authorization", account.bearer()));
	}

	@Test
	void aRoomFollowsItsBrandsLicence() throws Exception {
		Account ada = chat.newcomer();
		UUID active = chat.brand("ACTIVE");
		UUID suspended = chat.brand("SUSPENDED");
		UUID draft = chat.brand("DRAFT");
		UUID terminated = chat.brand("TERMINATED");

		String list = read(ada, ROOMS).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		assertThat(list).contains(active.toString(), suspended.toString()).doesNotContain(draft.toString(),
				terminated.toString());
		read(ada, ROOMS + "/" + active).andExpect(status().isOk()).andExpect(jsonPath("$.open").value(true));
		read(ada, ROOMS + "/" + suspended).andExpect(status().isOk()).andExpect(jsonPath("$.open").value(false));
		for (UUID none : new UUID[] { draft, terminated, UUID.randomUUID() }) {
			read(ada, ROOMS + "/" + none).andExpect(status().isNotFound());
		}
	}

	@Test
	void onlyActiveCollectorsWhoAreNotTooYoungMayEnter() throws Exception {
		Account ada = chat.newcomer();
		read(ada, ROOMS).andExpect(status().isOk());
		chat.age(ada, 12);
		read(ada, ROOMS).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("TOO_YOUNG"));
		chat.age(ada, 13);
		read(ada, ROOMS).andExpect(status().isOk());
		for (String status : new String[] { "SUSPENDED", "UNDER_REVIEW", "CLOSED" }) {
			chat.setStatus(ada, status);
			read(ada, ROOMS).andExpect(status().isForbidden())
					.andExpect(jsonPath("$.reason").value("ACCOUNT_NOT_ACTIVE"));
		}
	}

	@Test
	void visitorsAndStaffHaveNoWayIn() throws Exception {
		UUID brand = chat.brand("ACTIVE");
		mockMvc.perform(get(ROOMS + "/" + brand))
				.andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(401, 302));
		String admin = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "padmin@example.com", "password": "abc123"}
						""")).andReturn().getResponse().getContentAsString()
				.split("\"accessToken\":\"")[1].split("\"")[0];
		mockMvc.perform(get(ROOMS + "/" + brand).header("Authorization", "Bearer " + admin))
				.andExpect(status().isForbidden());
	}
}
