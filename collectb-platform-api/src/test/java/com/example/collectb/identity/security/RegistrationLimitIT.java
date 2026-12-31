package com.example.collectb.identity.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.example.collectb.PostgresTestcontainerConfiguration;

/** SEC-10 through the real registration API. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class RegistrationLimitIT {

	private static final String NETWORK = "203.0.113.50";

	@Autowired
	private MockMvc mvc;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private RegistrationLimit limit;

	@Test
	void overTheLimitNothingIsCreatedOrTold() throws Exception {
		String taken = UUID.randomUUID() + "@example.com";
		assertThat(register(taken, NETWORK).getStatus()).isEqualTo(201);
		assertThat(register(taken, NETWORK).getStatus()).isEqualTo(400);
		for (int i = 2; i < RegistrationLimit.PER_ADDRESS; i++) {
			assertThat(limit.allows(NETWORK)).isTrue(); // the two above counted
		}
		String free = UUID.randomUUID() + "@example.com";
		MockHttpServletResponse refused = register(free, NETWORK);
		assertThat(refused.getStatus()).isEqualTo(429);
		assertThat(refused.getContentType()).startsWith("text/plain");
		assertThat(register(taken, NETWORK).getContentAsString()).isEqualTo(refused.getContentAsString());
		assertThat(accounts(free)).isZero();
		assertThat(register(free, "203.0.113.51").getStatus()).isEqualTo(201);
	}

	@Test
	void anAddressThatCouldNotSignInIsRefused() throws Exception {
		assertThat(register("a\\u0007b@example.com", "127.0.0.1").getStatus()).isEqualTo(400);
		assertThat(register("x".repeat(320) + "@example.com", "127.0.0.1").getStatus()).isEqualTo(400);
		// one letter that lower case makes two of: 320 before, 321 after
		assertThat(register("\u0130" + "x".repeat(307) + "@example.com", "127.0.0.1").getStatus()).isEqualTo(400);
		String email = UUID.randomUUID() + "@example.com";
		assertThat(register(email + "\\t", "127.0.0.1").getStatus()).isEqualTo(201);
		assertThat(accounts(email)).isOne();
	}

	private int accounts(String email) {
		return jdbc.queryForObject("SELECT count(*) FROM platform_user WHERE email = ?", Integer.class, email);
	}

	private MockHttpServletResponse register(String email, String address) throws Exception {
		return mvc.perform(post("/api/v1/auth/register").with(request -> {
			request.setRemoteAddr(address);
			return request;
		}).contentType("application/json").content("""
				{"email": "%s", "displayName": "Limit", "password": "Abc12345!"}
				""".formatted(email))).andReturn().getResponse();
	}
}
