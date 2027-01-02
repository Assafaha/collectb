package com.example.collectb;

import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.liquibase.autoconfigure.LiquibaseConnectionDetails;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** As in production, Liquibase connects as the owner of the tables and the application as collectb_app (PK-26). */
@TestConfiguration(proxyBeanMethods = false)
public class PostgresTestcontainerConfiguration {

	@Bean
	@ServiceConnection(type = LiquibaseConnectionDetails.class)
	PostgreSQLContainer postgresContainer() {
		return new PostgreSQLContainer("postgres:16-alpine").withInitScript("application-login.sql");
	}

	@Bean
	JdbcConnectionDetails applicationLogin(PostgreSQLContainer container) {
		return new JdbcConnectionDetails() {

			@Override
			public String getUsername() {
				return "collectb_app";
			}

			@Override
			public String getPassword() {
				return "test";
			}

			@Override
			public String getJdbcUrl() {
				return container.getJdbcUrl();
			}
		};
	}
}
