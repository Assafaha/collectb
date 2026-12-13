package com.example.collectb.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import com.example.collectb.PostgresTestcontainerConfiguration;

/** E-01: the filter is part of the application and runs before security. */
@SpringBootTest(properties = "collectb.commerce.hold.sweep-enabled=false")
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class CorrelationIdFilterIT {

	@Autowired
	private MockMvc mvc;

	@Test
	void aRequestThatSecurityRefusesStillCarriesAServerMadeId() throws Exception {
		String chosen = UUID.randomUUID().toString();

		String returned = mvc.perform(get("/api/v1/users").header(CorrelationIdFilter.HEADER, chosen))
				.andExpect(status().isUnauthorized()).andReturn().getResponse()
				.getHeader(CorrelationIdFilter.HEADER);

		assertThat(returned).isNotNull().isNotEqualTo(chosen);
	}
}
