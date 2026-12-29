package com.wesley.web_scraper;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class FlywaySetupTests {

	@Autowired
	private JdbcTemplate jdbc;

	@Test
	void flywaySchemaHistoryTableExists() {
		Integer count = jdbc.queryForObject(
				"select count(*) from information_schema.tables where table_name = 'flyway_schema_history'",
				Integer.class);
		assertThat(count).isEqualTo(1);
	}

}
