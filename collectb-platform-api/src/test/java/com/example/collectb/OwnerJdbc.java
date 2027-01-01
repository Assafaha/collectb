package com.example.collectb;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import com.zaxxer.hikari.HikariDataSource;

/** The test database as the owner of its tables, for what the application's login may not do (PK-26). Own connection. */
public final class OwnerJdbc {

	private OwnerJdbc() {
	}

	public static JdbcTemplate of(JdbcTemplate application) {
		String url = ((HikariDataSource) application.getDataSource()).getJdbcUrl();
		// the login the test container starts with
		return new JdbcTemplate(new DriverManagerDataSource(url, "test", "test"));
	}
}
