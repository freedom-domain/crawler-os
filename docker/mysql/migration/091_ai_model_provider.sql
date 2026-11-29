CREATE TABLE IF NOT EXISTS ai_model_provider (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(128) NOT NULL,
    provider_type VARCHAR(32) NOT NULL,
    base_url VARCHAR(512) NOT NULL,
    api_key VARCHAR(1024) NOT NULL DEFAULT '',
    remark VARCHAR(512) NOT NULL DEFAULT '',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ai_model_provider_name (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

ALTER TABLE ai_rag_chat_model
    ADD COLUMN provider_id BIGINT NULL AFTER name,
    ADD KEY idx_ai_rag_chat_model_provider (provider_id);

ALTER TABLE ai_rag_vector_model
    ADD COLUMN provider_id BIGINT NULL AFTER name,
    ADD KEY idx_ai_rag_vector_model_provider (provider_id);

ALTER TABLE ai_rag_rerank_model
    ADD COLUMN provider_id BIGINT NULL AFTER name,
    ADD KEY idx_ai_rag_rerank_model_provider (provider_id);

-- 由现有模型配置生成供应商：按（提供方类型, 服务地址）归并；不在支持列表内的提供方类型按 openai 兼容处理，
-- 重排的调用行为只对 dashscope/voyage 有特殊分支，因此归并不改变现有调用方式。
INSERT INTO ai_model_provider (name, provider_type, base_url, api_key, remark)
SELECT CONCAT(models.provider_type, '-', LEFT(models.base_url, 100)),
       models.provider_type,
       models.base_url,
       COALESCE(MIN(NULLIF(models.api_key, '')), ''),
       '由历史模型配置自动生成'
FROM (
    SELECT CASE WHEN chat_provider IN ('openai', 'vllm', 'ollama') THEN chat_provider ELSE 'openai' END AS provider_type,
           chat_base_url AS base_url, api_key
    FROM ai_rag_chat_model
    UNION ALL
    SELECT CASE WHEN embedding_provider IN ('openai', 'ollama') THEN embedding_provider ELSE 'openai' END,
           embedding_base_url, api_key
    FROM ai_rag_vector_model
    UNION ALL
    SELECT CASE WHEN rerank_provider IN ('openai', 'dashscope', 'voyage', 'jina', 'cohere', 'siliconflow')
                THEN rerank_provider ELSE 'openai' END,
           rerank_base_url, api_key
    FROM ai_rag_rerank_model
) models
GROUP BY models.provider_type, models.base_url;

UPDATE ai_rag_chat_model model
JOIN ai_model_provider provider
    ON provider.provider_type =
       CASE WHEN model.chat_provider IN ('openai', 'vllm', 'ollama') THEN model.chat_provider ELSE 'openai' END
   AND provider.base_url = model.chat_base_url
SET model.provider_id = provider.id;

UPDATE ai_rag_vector_model model
JOIN ai_model_provider provider
    ON provider.provider_type =
       CASE WHEN model.embedding_provider IN ('openai', 'ollama') THEN model.embedding_provider ELSE 'openai' END
   AND provider.base_url = model.embedding_base_url
SET model.provider_id = provider.id;

UPDATE ai_rag_rerank_model model
JOIN ai_model_provider provider
    ON provider.provider_type =
       CASE WHEN model.rerank_provider IN ('openai', 'dashscope', 'voyage', 'jina', 'cohere', 'siliconflow')
            THEN model.rerank_provider ELSE 'openai' END
   AND provider.base_url = model.rerank_base_url
SET model.provider_id = provider.id;
