CREATE TABLE app_user (
    id BIGINT NOT NULL AUTO_INCREMENT,
    username VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    enabled TINYINT NOT NULL DEFAULT 1,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_app_user_username (username)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Reserve legacy owner IDs. Registering a new account must not claim old resources.
SET @next_app_user_id = (
    SELECT COALESCE(MAX(owner_id), 0) + 1
    FROM (
        SELECT user_id AS owner_id FROM knowledge_base
        UNION ALL
        SELECT user_id AS owner_id FROM document
        UNION ALL
        SELECT user_id AS owner_id FROM chat_session
    ) AS legacy_owners
);
SET @app_user_sequence_sql = CONCAT('ALTER TABLE app_user AUTO_INCREMENT = ', @next_app_user_id);
PREPARE app_user_sequence_statement FROM @app_user_sequence_sql;
EXECUTE app_user_sequence_statement;
DEALLOCATE PREPARE app_user_sequence_statement;
