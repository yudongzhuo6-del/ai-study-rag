package com.yudong.aistudy.integration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class EvalDatasetMigrationIT {
    @Container static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.39").withDatabaseName("eval_owner_migration");

    @Test
    void legacyRowsRemainUnclaimedEvenWhenLinkedToAnExistingUsersKnowledgeBase() {
        Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword()).target("6").load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword()));
        jdbc.update("INSERT INTO app_user(id,username,password_hash) VALUES(17,'legacy_owner','test-hash')");
        jdbc.update("INSERT INTO knowledge_base(id,user_id,name) VALUES(1,17,'Known KB')");
        jdbc.update("INSERT INTO eval_dataset(id,name,knowledge_base_id) VALUES(1,'Linked',1),(2,'Unbound',NULL),(3,'Dangling',999)");
        jdbc.update("INSERT INTO eval_case(id,dataset_id,question) VALUES(1,1,'Keep question')");
        jdbc.update("INSERT INTO eval_run(id,dataset_id,run_name) VALUES(1,1,'Keep run')");
        jdbc.update("INSERT INTO eval_case_result(run_id,case_id,answer) VALUES(1,1,'Keep answer')");
        Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword()).load().migrate();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM eval_dataset WHERE user_id IS NULL", Integer.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT knowledge_base_id FROM eval_dataset WHERE id=1", Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT question FROM eval_case", String.class)).isEqualTo("Keep question");
        assertThat(jdbc.queryForObject("SELECT run_name FROM eval_run", String.class)).isEqualTo("Keep run");
        assertThat(jdbc.queryForObject("SELECT user_id FROM eval_run WHERE id=1", Long.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT answer FROM eval_case_result", String.class)).isEqualTo("Keep answer");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() "
                + "AND table_name='eval_dataset' AND index_name='idx_eval_dataset_user_id'", Integer.class)).isEqualTo(1);
    }
}
