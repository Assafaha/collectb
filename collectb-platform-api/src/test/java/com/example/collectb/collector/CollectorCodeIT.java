package com.example.collectb.collector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.collector.service.CollectorCodeService;

/** TR-05: a random code of one's own, the same until it is replaced. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class CollectorCodeIT {

	private static final String CODE = "/api/v1/collectors/me/code";

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private CollectorCodeService codes;

	@Test
	void aCollectorHasOneCodeUntilTheyReplaceIt() throws Exception {
		String token = register();
		String first = code(token, get(CODE));

		assertThat(first).matches("([A-HJKMNP-Z2-9]{4}-){2}[A-HJKMNP-Z2-9]{4}");
		assertThat(code(token, get(CODE))).isEqualTo(first);
		assertThat(code(register(), get(CODE))).isNotEqualTo(first);
		assertThat(codes.findCollector(" " + first.toLowerCase() + " ")).isPresent();

		String second = code(token, post(CODE + "/renew"));
		assertThat(second).isNotEqualTo(first);
		assertThat(code(token, get(CODE))).isEqualTo(second);
		assertThat(codes.findCollector(first)).isEmpty();
		assertThat(codes.findCollector("ABCDEFGHJKM\u0000")).as("no error for what cannot be a code").isEmpty();
	}

	@Test
	void itNeedsASignedInCollector() throws Exception {
		mockMvc.perform(get(CODE)).andExpect(r -> assertThat(r.getResponse().getStatus()).isIn(302, 401));
		mockMvc.perform(post(CODE + "/renew")).andExpect(r -> assertThat(r.getResponse().getStatus()).isIn(302, 401, 403));
	}

	private String code(String token, MockHttpServletRequestBuilder request) throws Exception {
		return mockMvc.perform(request.header("Authorization", "Bearer " + token)).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString().split("\"")[3];
	}

	private String register() throws Exception {
		return mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
				{"email": "code-%s@example.com", "displayName": "Coded", "password": "Abc12345!"}
				""".formatted(UUID.randomUUID()))).andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString().split("\"accessToken\":\"")[1].split("\"")[0];
	}
}
