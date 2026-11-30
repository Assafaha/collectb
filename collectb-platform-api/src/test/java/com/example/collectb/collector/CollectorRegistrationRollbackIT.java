package com.example.collectb.collector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.identity.service.CollectorRegistrationPort;

/** Registration and collector-profile creation must commit or roll back together. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class CollectorRegistrationRollbackIT {

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbc;

	@MockitoBean
	private CollectorRegistrationPort collectorRegistrationPort;

	@Test
	void portFailureRollsBackUserCredentialAndRoleAssignment() throws Exception {
		String email = "rollback-" + UUID.randomUUID() + "@example.com";
		doThrow(new IllegalStateException("collector creation failed"))
				.when(collectorRegistrationPort).onCollectorRegistered(any(UUID.class), anyString());

		mockMvc.perform(post("/api/v1/auth/register")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"email": "%s", "displayName": "Rollback Test", "password": "Abc12345!"}
								""".formatted(email)))
				.andExpect(status().is4xxClientError());

		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM platform_user WHERE email = ?", Integer.class, email))
				.isZero();
		assertThat(jdbc.queryForObject("""
				SELECT COUNT(*) FROM role_assignment ra JOIN platform_user u ON u.user_id = ra.user_id
				WHERE u.email = ?
				""", Integer.class, email)).isZero();
		assertThat(jdbc.queryForObject("""
				SELECT COUNT(*) FROM identity_credential c JOIN platform_user u ON u.user_id = c.user_id
				WHERE u.email = ?
				""", Integer.class, email)).isZero();
	}
}
