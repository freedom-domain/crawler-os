CREATE TABLE IF NOT EXISTS ai_tts_model (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(128) NOT NULL,
    provider_id BIGINT NULL,
    tts_provider VARCHAR(32) NOT NULL,
    tts_base_url VARCHAR(512) NOT NULL,
    tts_model VARCHAR(128) NOT NULL,
    api_key VARCHAR(1024) NOT NULL DEFAULT '',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ai_tts_model_name (name),
    KEY idx_ai_tts_model_provider (provider_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS ai_asr_model (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(128) NOT NULL,
    provider_id BIGINT NULL,
    asr_provider VARCHAR(32) NOT NULL,
    asr_base_url VARCHAR(512) NOT NULL,
    asr_model VARCHAR(128) NOT NULL,
    api_key VARCHAR(1024) NOT NULL DEFAULT '',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ai_asr_model_name (name),
    KEY idx_ai_asr_model_provider (provider_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
