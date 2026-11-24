package com.yudong.aistudy.integration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class UserMigrationIT {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.39")
            .withDatabaseName("user_migration_test");

    @Test
    void reservesEveryLegacyOwnerIdAndEnforcesUniqueUsernames() {
        Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .target("4").load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword()));
        jdbc.update("INSERT INTO knowledge_base (user_id, name) VALUES (41, 'legacy knowledge base')");
        jdbc.update("INSERT INTO document (name, user_id) VALUES ('legacy document', 61)");
        jdbc.update("INSERT INTO chat_session (user_id) VALUES (81)");

        Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .load().migrate();
        jdbc.update("INSERT INTO app_user (username, password_hash) VALUES ('alice', '{bcrypt}test-only')");
        assertThat(jdbc.queryForObject("SELECT id FROM app_user WHERE username = 'alice'", Long.class))
                .isGreaterThan(81L);
        assertThat(jdbc.queryForObject("SELECT enabled FROM app_user WHERE username = 'alice'", Boolean.class))
                .isTrue();
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO app_user (username, password_hash) VALUES ('alice', '{bcrypt}test-only')"))
                .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
        assertThat(jdbc.queryForObject("SELECT user_id FROM knowledge_base", Long.class)).isEqualTo(41L);
        assertThat(jdbc.queryForObject("SELECT process_token FROM document", String.class)).isNull();
    }
}
