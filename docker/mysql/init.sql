CREATE DATABASE IF NOT EXISTS crawler_platform DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE crawler_platform;

-- 角色
CREATE TABLE IF NOT EXISTS sys_role (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    name VARCHAR(64) NOT NULL,
    code VARCHAR(64) NOT NULL,
    description VARCHAR(255),
    status TINYINT DEFAULT 1,
    deleted TINYINT DEFAULT 0,
    create_time DATETIME,
    update_time DATETIME
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 用户
CREATE TABLE IF NOT EXISTS sys_user (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    username VARCHAR(64) NOT NULL UNIQUE,
    password VARCHAR(128) NOT NULL,
    nickname VARCHAR(64),
    email VARCHAR(128),
    phone VARCHAR(32),
    status TINYINT DEFAULT 1,
    role_id BIGINT,
    deleted TINYINT DEFAULT 0,
    create_time DATETIME,
    update_time DATETIME,
    KEY idx_user_query (deleted, create_time, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 权限
CREATE TABLE IF NOT EXISTS sys_permission (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    name VARCHAR(64) NOT NULL,
    code VARCHAR(128) NOT NULL,
    parent_id BIGINT DEFAULT 0,
    type TINYINT DEFAULT 1 COMMENT '类型: 0=目录, 1=菜单, 2=按钮',
    path VARCHAR(255),
    icon VARCHAR(64),
    sort INT DEFAULT 0,
    show_in_menu TINYINT NOT NULL DEFAULT 1 COMMENT '是否显示在侧边菜单',
    deleted TINYINT DEFAULT 0,
    create_time DATETIME,
    update_time DATETIME,
    KEY idx_permission_tree (deleted, parent_id, type, sort, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 角色-权限
CREATE TABLE IF NOT EXISTS sys_role_permission (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    role_id BIGINT NOT NULL,
    permission_id BIGINT NOT NULL,
    UNIQUE KEY uk_role_permission (role_id, permission_id),
    KEY idx_role_permission_permission (permission_id, role_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 爬虫
CREATE TABLE IF NOT EXISTS spider (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    name VARCHAR(128) NOT NULL,
    description VARCHAR(512),
    type VARCHAR(32) DEFAULT 'http',
    start_urls TEXT,
    content_selector VARCHAR(512),
    image_selector VARCHAR(512),
    image_xpath VARCHAR(512),
    vip_selector VARCHAR(512),
    vip_selector_content VARCHAR(512),
    overwrite_html TINYINT DEFAULT 0,
    force_overwrite_html TINYINT NOT NULL DEFAULT 0,
    overwrite_image TINYINT DEFAULT 0,
    read_cache TINYINT NOT NULL DEFAULT 0,
    read_cache_miss_online TINYINT NOT NULL DEFAULT 0,
    is_public TINYINT NOT NULL DEFAULT 0,
    group VARCHAR(64),
    schedule VARCHAR(64),
    max_depth INT DEFAULT 2,
    timeout INT DEFAULT 15000,
    headers TEXT,
    image_headers TEXT,
    excluded_urls TEXT,
    follow_robots TINYINT DEFAULT 0,
    skip_tls_verify TINYINT NOT NULL DEFAULT 0,
    enabled TINYINT DEFAULT 1,
    creator_id BIGINT,
    status TINYINT DEFAULT 0,
    deleted TINYINT DEFAULT 0,
    active_name VARCHAR(128) GENERATED ALWAYS AS (IF(COALESCE(deleted, 0) = 0, name, NULL)) STORED,
    create_time DATETIME,
    update_time DATETIME,
    UNIQUE KEY uk_spider_active_name (active_name),
    KEY idx_spider_query (deleted, `group`, create_time, id),
    KEY idx_spider_schedule (deleted, enabled, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 爬虫任务
CREATE TABLE IF NOT EXISTS spider_task_creation_guard (
    id TINYINT PRIMARY KEY,
    max_concurrency INT NOT NULL DEFAULT 1,
    url_concurrency INT NOT NULL DEFAULT 8,
    retention_days INT NOT NULL DEFAULT 30,
    cleanup_time TIME NOT NULL DEFAULT '03:00:00',
    cleanup_last_run_date DATE NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT IGNORE INTO spider_task_creation_guard (id) VALUES (1);

CREATE TABLE IF NOT EXISTS ai_rag_config (
    environment VARCHAR(32) NOT NULL,
    source_index VARCHAR(255) NOT NULL,
    embedding_provider VARCHAR(32) NOT NULL DEFAULT 'ollama',
    embedding_base_url VARCHAR(512) NOT NULL,
    embedding_model VARCHAR(128) NOT NULL,
    dimensions INT NOT NULL DEFAULT 1024,
    vector_model_id BIGINT NULL,
    chat_model_id BIGINT NULL,
    chat_provider VARCHAR(32) NOT NULL DEFAULT 'openai',
    chat_base_url VARCHAR(512) NOT NULL,
    chat_model VARCHAR(128) NOT NULL,
    context_length INT NOT NULL DEFAULT 8192,
    api_key VARCHAR(1024) NOT NULL DEFAULT '',
    top_k INT NOT NULL DEFAULT 5,
    chunk_size INT NOT NULL DEFAULT 1500,
    chunk_overlap INT NOT NULL DEFAULT 200,
    vector_index VARCHAR(255) NULL,
    vector_index_prefix VARCHAR(255) NOT NULL,
    vector_field_prefix VARCHAR(128) NOT NULL DEFAULT 'embedding',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (environment)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS ai_rag_excluded_document (
    id BIGINT NOT NULL AUTO_INCREMENT,
    source_index VARCHAR(255) NOT NULL,
    document_id VARCHAR(512) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ai_rag_excluded_source_document (source_index, document_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT IGNORE INTO ai_rag_config (
    environment, source_index, embedding_provider, embedding_base_url,
    embedding_model, dimensions, chat_provider, chat_base_url, chat_model,
    api_key, top_k, chunk_size, chunk_overlap, vector_index, vector_index_prefix, vector_field_prefix
) VALUES
    ('default', 'spider_content', 'ollama', 'http://192.168.31.2:11434',
     'bge-m3', 1024, 'openai', 'http://192.168.31.2:8900/v1', 'Qwen3.8-27B',
     '', 5, 1500, 200, 'spider_content_vector_bge_m3', 'spider_content_vector', 'embedding'),
    ('local', 'spider_content_local', 'ollama', 'http://192.168.31.2:11434',
     'bge-m3', 1024, 'openai', 'http://192.168.31.2:8900/v1', 'Qwen3.8-27B',
     '', 5, 1500, 200, 'spider_content_vector_local_bge_m3', 'spider_content_vector_local', 'embedding');

CREATE TABLE IF NOT EXISTS ai_rag_chunk_strategy (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(128) NOT NULL,
    strategy_type VARCHAR(32) NOT NULL,
    chunk_size INT NOT NULL,
    chunk_overlap INT NOT NULL DEFAULT 0,
    similarity_threshold DECIMAL(4,3) NOT NULL DEFAULT 0.700,
    priority INT NOT NULL DEFAULT 0,
    min_document_length INT NOT NULL DEFAULT 0,
    max_document_length INT NULL,
    document_types VARCHAR(512) NOT NULL DEFAULT '',
    default_strategy TINYINT(1) NOT NULL DEFAULT 0,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ai_rag_chunk_strategy_name (name),
    KEY idx_ai_rag_chunk_strategy_default (default_strategy),
    KEY idx_ai_rag_chunk_strategy_priority (priority)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT IGNORE INTO ai_rag_chunk_strategy (
    name, strategy_type, chunk_size, chunk_overlap, similarity_threshold, priority,
    min_document_length, document_types, default_strategy
) VALUES ('默认固定字符', 'FIXED_CHARACTER', 1500, 200, 0.700, 0, 0, '', 1);

-- 代码结构分块：按声明边界切分代码文件，package/import 前言作为上下文头
INSERT IGNORE INTO ai_rag_chunk_strategy (
    name, strategy_type, chunk_size, chunk_overlap, similarity_threshold, priority,
    min_document_length, max_document_length, document_types, default_strategy
) VALUES ('代码分块', 'AST', 1500, 150, 0.700, 10, 0, NULL,
    'java,py,ts,tsx,js,jsx,go,rs,c,cpp,h,cs,sql,xml,yml,yaml,json,sh,properties,cfg', 0);

CREATE TABLE IF NOT EXISTS ai_rag_vector_model (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(128) NOT NULL,
    provider_id BIGINT NULL,
    embedding_provider VARCHAR(32) NOT NULL,
    embedding_base_url VARCHAR(512) NOT NULL,
    embedding_model VARCHAR(128) NOT NULL,
    api_key VARCHAR(1024) NOT NULL DEFAULT '',
    dimensions INT NOT NULL,
    top_k INT NOT NULL,
    max_tokens INT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ai_rag_vector_model_name (name),
    KEY idx_ai_rag_vector_model_provider (provider_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT IGNORE INTO ai_rag_vector_model (
    name, embedding_provider, embedding_base_url, embedding_model,
    dimensions, top_k
)
SELECT CONCAT('默认向量模型-', environment), embedding_provider, embedding_base_url,
       embedding_model, dimensions, top_k
FROM ai_rag_config;

UPDATE ai_rag_config config
JOIN ai_rag_vector_model model
    ON model.name = CONCAT('默认向量模型-', config.environment)
SET config.vector_model_id = model.id;

CREATE TABLE IF NOT EXISTS ai_rag_chat_model (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(128) NOT NULL,
    provider_id BIGINT NULL,
    chat_provider VARCHAR(32) NOT NULL,
    chat_base_url VARCHAR(512) NOT NULL,
    chat_model VARCHAR(128) NOT NULL,
    api_key VARCHAR(1024) NOT NULL DEFAULT '',
    is_default TINYINT(1) NOT NULL DEFAULT 0,
    default_model_guard TINYINT GENERATED ALWAYS AS (
        CASE WHEN is_default = 1 THEN 1 ELSE NULL END
    ) STORED,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ai_rag_chat_model_name (name),
    UNIQUE KEY uk_ai_rag_chat_model_default (default_model_guard),
    KEY idx_ai_rag_chat_model_provider (provider_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT IGNORE INTO ai_rag_chat_model (
    name, chat_provider, chat_base_url, chat_model, api_key
)
SELECT CONCAT('默认聊天模型-', environment), chat_provider, chat_base_url, chat_model, api_key
FROM ai_rag_config;

SELECT COALESCE(MAX(CASE WHEN is_default = 1 THEN id END), MIN(id))
INTO @default_chat_model_id
FROM ai_rag_chat_model;

UPDATE ai_rag_chat_model
SET is_default = 1
WHERE id = @default_chat_model_id;

UPDATE ai_rag_config config
JOIN ai_rag_chat_model model
    ON model.name = CONCAT('默认聊天模型-', config.environment)
SET config.chat_model_id = model.id;

CREATE TABLE IF NOT EXISTS ai_rag_rerank_model (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(128) NOT NULL,
    provider_id BIGINT NULL,
    rerank_provider VARCHAR(32) NOT NULL,
    rerank_base_url VARCHAR(512) NOT NULL,
    rerank_model VARCHAR(128) NOT NULL,
    api_key VARCHAR(1024) NOT NULL DEFAULT '',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ai_rag_rerank_model_name (name),
    KEY idx_ai_rag_rerank_model_provider (provider_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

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

CREATE TABLE IF NOT EXISTS ai_tts_generation (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL COMMENT '生成用户',
    tts_model_id BIGINT NULL COMMENT 'TTS 模型 ID（模型删除后保留记录）',
    model_name VARCHAR(128) NOT NULL DEFAULT '' COMMENT '生成时模型名称（快照）',
    voice VARCHAR(64) NOT NULL DEFAULT '' COMMENT '音色参数（空表示使用服务默认）',
    content MEDIUMTEXT NOT NULL COMMENT '合成文本',
    audio_bucket VARCHAR(128) NOT NULL COMMENT '音频对象存储桶',
    audio_object VARCHAR(512) NOT NULL COMMENT '音频对象键',
    audio_format VARCHAR(16) NOT NULL DEFAULT 'mp3' COMMENT '音频格式',
    audio_size BIGINT NOT NULL DEFAULT 0 COMMENT '音频字节数',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_ai_tts_generation_user (user_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS ai_music_generation (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL COMMENT '生成用户',
    name VARCHAR(128) NOT NULL DEFAULT '' COMMENT '记录名称（可重命名）',
    model_name VARCHAR(128) NOT NULL DEFAULT '' COMMENT '生成时模型名称（快照）',
    style VARCHAR(128) NOT NULL DEFAULT '' COMMENT '音乐风格（生成时选择，空字符串表示未选择）',
    theme VARCHAR(128) NOT NULL DEFAULT '' COMMENT '歌曲主题（生成配置/自动生成任务选定，空字符串表示未选择）',
    mood VARCHAR(128) NOT NULL DEFAULT '' COMMENT '歌曲情绪（生成配置/自动生成任务选定，空字符串表示未选择）',
    prompt MEDIUMTEXT NOT NULL COMMENT '音乐风格描述',
    lyrics MEDIUMTEXT NOT NULL COMMENT '歌词（空字符串表示纯音乐）',
    duration_sec INT NOT NULL DEFAULT 30 COMMENT '请求时长（秒）',
    seed INT NOT NULL DEFAULT 42 COMMENT '随机种子',
    num_inference_steps INT NOT NULL DEFAULT 15 COMMENT '推理步数',
    sampler_mode VARCHAR(32) NOT NULL DEFAULT 'ab3' COMMENT '采样器模式',
    loop_depth INT NOT NULL DEFAULT 2 COMMENT '循环深度',
    language VARCHAR(16) NOT NULL DEFAULT 'auto' COMMENT '歌词语言',
    status VARCHAR(16) NOT NULL DEFAULT 'COMPLETED' COMMENT '生成状态: GENERATING=生成中, COMPLETED=已完成',
    gen_source VARCHAR(16) NOT NULL DEFAULT 'MANUAL' COMMENT '生成方式：MANUAL=手动生成，TASK=自动生成任务',
    audio_bucket VARCHAR(128) NULL COMMENT '音频对象存储桶（生成中为 NULL）',
    audio_object VARCHAR(512) NULL COMMENT '音频对象键（生成中为 NULL）',
    lyrics_object VARCHAR(512) NULL COMMENT '歌词文本对象键（与音频同 UUID 的 .txt，无歌词时为 NULL）',
    audio_format VARCHAR(16) NOT NULL DEFAULT 'wav' COMMENT '音频格式',
    audio_size BIGINT NOT NULL DEFAULT 0 COMMENT '音频字节数',
    sample_rate INT NULL COMMENT '服务返回的采样率（Hz）',
    channels INT NULL COMMENT '服务返回的声道数',
    elapsed_ms BIGINT NOT NULL DEFAULT 0 COMMENT '生成耗时（毫秒）',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_ai_music_generation_user (user_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS ai_music_config (
    id VARCHAR(64) NOT NULL COMMENT '配置标识：固定 default（单行）',
    music_assist_name_tokens INT NOT NULL DEFAULT 1000 COMMENT 'AI 辅助 Token 预算：名称',
    music_assist_description_tokens INT NOT NULL DEFAULT 1500 COMMENT 'AI 辅助 Token 预算：描述',
    music_assist_lyrics_tokens INT NOT NULL DEFAULT 3000 COMMENT 'AI 辅助 Token 预算：歌词',
    music_assist_all_tokens INT NOT NULL DEFAULT 8000 COMMENT 'AI 辅助 Token 预算：一键生成',
    music_assist_duration_tokens INT NOT NULL DEFAULT 1000 COMMENT 'AI 辅助 Token 预算：时长推荐',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='音乐生成接口配置（AI 辅助 Token 预算；服务地址/模型/API Key 见 ai_music_protocol，生成参数默认值见 ai_music_protocol）';

CREATE TABLE IF NOT EXISTS ai_music_protocol (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(64) NOT NULL COMMENT '协议名称（生成表单下拉显示）',
    api_style VARCHAR(32) NOT NULL COMMENT '接口风格：acestep15=ACE-Step 1.5 异步任务 API，ace=旧版 /v1/tasks/run 同步 API',
    provider_id BIGINT NULL COMMENT '供应商 ID（关联后服务地址与 API Key 跟随供应商；为空表示档案直接配置）',
    base_url VARCHAR(512) NOT NULL DEFAULT '' COMMENT '服务基础地址（关联供应商时同步供应商地址）',
    model VARCHAR(128) NOT NULL DEFAULT '' COMMENT '模型名称',
    api_key VARCHAR(1024) NOT NULL DEFAULT '' COMMENT 'API Key（服务未鉴权时留空）',
    sort_order INT NOT NULL DEFAULT 0 COMMENT '排序（生成表单下拉升序）',
    enabled TINYINT NOT NULL DEFAULT 1 COMMENT '启用：1=启用 0=停用',
    is_default TINYINT NOT NULL DEFAULT 0 COMMENT '默认模型：1=默认（生成表单默认选中，全局唯一）',
    default_duration_sec INT NULL COMMENT '生成参数默认：时长（秒），NULL 按默认 200',
    max_duration_sec INT NULL COMMENT '生成参数：时长上限（秒），与模型单次生成上限一致，NULL 按默认 600',
    min_duration_sec INT NULL COMMENT '生成参数：时长下限（秒），NULL 按默认 1',
    default_steps INT NULL COMMENT '生成参数默认：推理步数，NULL 按默认 15',
    default_sampler_mode VARCHAR(32) NULL COMMENT '生成参数默认：采样器模式（ace 旧版协议），NULL 按默认 ab3',
    default_loop_depth INT NULL COMMENT '生成参数默认：循环深度（ace 旧版协议），NULL 按默认 2',
    default_language VARCHAR(16) NULL COMMENT '生成参数默认：歌词语言，NULL 按默认 auto',
    audio_format VARCHAR(16) NULL COMMENT '音频格式：mp3/wav，仅 ACE-Step 1.5 协议生效，NULL 按默认 mp3',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='音乐生成协议档案';

CREATE TABLE IF NOT EXISTS ai_music_auto_gen_task (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL COMMENT '创建者用户 ID（自动生成的记录归属该用户）',
    name VARCHAR(128) NOT NULL DEFAULT '' COMMENT '任务名称（可选，列表展示用）',
    title VARCHAR(128) NULL COMMENT '歌曲标题（空=AI 生成）',
    chat_model_id BIGINT NULL COMMENT 'AI 聊天模型 ID（一键生成创作歌词/描述用），NULL 用系统默认模型',
    theme VARCHAR(512) NULL COMMENT '歌曲主题（AI 创作输入，可多选「、」连接，__random__=选项池随机，可空）',
    mood VARCHAR(512) NULL COMMENT '歌曲情绪（AI 创作输入，可多选「、」连接，__random__=选项池随机，可空）',
    style VARCHAR(512) NOT NULL DEFAULT '' COMMENT '音乐风格（AI 创作输入，可多选「、」连接，__random__=选项池随机，也随生成保存进记录）',
    instrument VARCHAR(512) NULL COMMENT '主导乐器（可多选，用「、」连接，AI 创作输入，可空）',
    prompt VARCHAR(2000) NULL COMMENT '音乐风格描述（可选补充细节，AI 创作输入，可空）',
    lyrics LONGTEXT NULL COMMENT '任务预置歌词内容（空=触发时由 AI 创作）',
    lyrics_mode VARCHAR(16) NOT NULL DEFAULT 'ARRANGE' COMMENT '歌词模式（预置歌词时生效）：ARRANGE=文字不变、AI 仅改编排；REWRITE=文字作参考、AI 生成新内容并编排',
    duration_sec INT NULL COMMENT '时长（秒），NULL 用 AI 推荐时长',
    language VARCHAR(16) NULL COMMENT '歌词语言代码，NULL 按所选模型默认',
    protocol_id VARCHAR(512) NULL COMMENT '协议档案 ID（可多选「、」连接，触发时从所选随机挑一个；__random__=全部协议随机；NULL=默认协议）',
    interval_min INT NOT NULL DEFAULT 60 COMMENT '生成间隔（分钟）：距上次触发达到该间隔即再次触发',
    enabled TINYINT NOT NULL DEFAULT 1 COMMENT '是否启用：1=启用（周期性自动生成）0=停用',
    last_run_time DATETIME NULL COMMENT '上次触发时间（NULL 表示尚未触发，到期即触发）',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_ai_music_auto_gen_task_enabled (enabled, last_run_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='音乐自动生成任务（定时版 AI 一键生成）';

CREATE TABLE IF NOT EXISTS ai_music_auto_gen_task_run (
    id BIGINT NOT NULL AUTO_INCREMENT,
    task_id BIGINT NOT NULL COMMENT '自动生成任务 ID',
    user_id BIGINT NOT NULL COMMENT '任务创建者用户 ID',
    trigger_type VARCHAR(16) NOT NULL COMMENT '触发方式：SCHEDULED=定时触发，MANUAL=立即运行',
    status VARCHAR(16) NOT NULL COMMENT '运行结果：SUCCESS=成功，FAILED=失败',
    theme VARCHAR(128) NULL COMMENT '歌曲主题（「随机」已解析为实际值）',
    mood VARCHAR(128) NULL COMMENT '歌曲情绪（「随机」已解析为实际值）',
    style VARCHAR(128) NULL COMMENT '音乐风格（「随机」已解析为实际值）',
    instrument VARCHAR(512) NULL COMMENT '主导乐器（「、」连接）',
    prompt VARCHAR(2000) NULL COMMENT '音乐风格描述（任务输入）',
    chat_model_id BIGINT NULL COMMENT 'AI 聊天模型 ID',
    duration_sec INT NULL COMMENT '任务配置时长（秒），NULL 用 AI 推荐',
    language VARCHAR(16) NULL COMMENT '歌词语言代码',
    protocol_id BIGINT NULL COMMENT '协议档案 ID',
    ai_name VARCHAR(128) NULL COMMENT 'AI 创作的歌曲名称',
    ai_description MEDIUMTEXT NULL COMMENT 'AI 创作的风格描述（作为生成的 prompt）',
    ai_lyrics MEDIUMTEXT NULL COMMENT 'AI 创作的歌词',
    ai_duration_sec INT NULL COMMENT 'AI 推荐时长（秒）',
    seed INT NULL COMMENT '本次生成随机种子',
    generation_id BIGINT NULL COMMENT '生成的音乐记录 ID（成功时）',
    error_message VARCHAR(1024) NULL COMMENT '失败原因',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '运行时间',
    PRIMARY KEY (id),
    KEY idx_ai_music_auto_gen_run_task (task_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='音乐自动生成任务运行记录';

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

-- 由已生成的默认模型配置创建供应商，并把模型绑定到对应供应商。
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

CREATE TABLE IF NOT EXISTS ai_knowledge_base (
   id BIGINT PRIMARY KEY AUTO_INCREMENT,
   name VARCHAR(64) NOT NULL,
   welcome_message VARCHAR(256) NOT NULL DEFAULT '',
   description VARCHAR(512) NOT NULL DEFAULT '',
   enabled TINYINT(1) NOT NULL DEFAULT 1,
   vector_model_id BIGINT NULL,
   rerank_model_id BIGINT NULL,
   source_index VARCHAR(255) NOT NULL,
   vector_index VARCHAR(255) NOT NULL,
   vector_field VARCHAR(255) NOT NULL,
   source_type VARCHAR(16) NOT NULL DEFAULT 'ES_INDEX',
   upload_bucket VARCHAR(128) NOT NULL DEFAULT 'crawler-knowledge',
   spider_ids JSON NULL,
   sort INT NOT NULL DEFAULT 0,
   create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
   update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
   UNIQUE KEY uk_ai_knowledge_base_name (name),
   KEY idx_ai_knowledge_base_enabled_sort (enabled, sort, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT IGNORE INTO ai_knowledge_base (
   name, description, enabled, vector_model_id, source_index, vector_index, vector_field, sort
)
SELECT '默认知识库', '系统现有爬虫内容知识库。', 1, config.vector_model_id,
      config.source_index,
      COALESCE(config.vector_index, CONCAT(config.vector_index_prefix, '_', LOWER(REPLACE(config.embedding_model, '-', '_')))),
      CONCAT(config.vector_field_prefix, '_', LOWER(REPLACE(config.embedding_model, '-', '_'))),
      0
FROM ai_rag_config config
WHERE NOT EXISTS (SELECT 1 FROM ai_knowledge_base);

CREATE TABLE IF NOT EXISTS ai_knowledge_document (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    knowledge_base_id BIGINT NOT NULL,
    title VARCHAR(512) NOT NULL DEFAULT '',
    original_name VARCHAR(512) NOT NULL,
    content_type VARCHAR(128) NOT NULL DEFAULT '',
    file_size BIGINT NOT NULL DEFAULT 0,
    minio_bucket VARCHAR(128) NOT NULL,
    object_name VARCHAR(1024) NOT NULL,
    source_document_id VARCHAR(512) NOT NULL,
    vectorized TINYINT(1) NOT NULL DEFAULT 0,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_ai_knowledge_document_object (minio_bucket, object_name(512)),
    KEY idx_ai_knowledge_document_base (knowledge_base_id, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS ai_assistant (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    name VARCHAR(64) NOT NULL,
    description VARCHAR(512) NOT NULL DEFAULT '',
    avatar VARCHAR(32) NOT NULL DEFAULT '',
    system_prompt LONGTEXT NOT NULL,
    enabled TINYINT(1) NOT NULL DEFAULT 1,
    sort INT NOT NULL DEFAULT 0,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    KEY idx_ai_assistant_enabled_sort (enabled, sort, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS ai_assistant_knowledge_base (
    assistant_id BIGINT NOT NULL,
    knowledge_base_id BIGINT NOT NULL,
    PRIMARY KEY (assistant_id, knowledge_base_id),
    KEY idx_ai_assistant_knowledge_base_assistant (assistant_id),
    KEY idx_ai_assistant_knowledge_base_base (knowledge_base_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO ai_assistant (
    name, description, avatar, system_prompt, enabled, sort
)
SELECT '知识库助手', '基于爬虫知识库回答问题，并附带资料来源。',
       'knowledge', '你是一个专业的中文知识库助手。请只依据提供的资料回答问题；资料不足时明确说明，不要编造。',
       1, 0
WHERE NOT EXISTS (SELECT 1 FROM ai_assistant WHERE name = '知识库助手');

INSERT IGNORE INTO ai_assistant_knowledge_base (assistant_id, knowledge_base_id)
SELECT assistant.id, base.id
FROM ai_assistant assistant
JOIN ai_knowledge_base base ON base.name = '默认知识库'
WHERE NOT EXISTS (
    SELECT 1 FROM ai_assistant_knowledge_base relation
    WHERE relation.assistant_id = assistant.id
);

CREATE TABLE IF NOT EXISTS ai_chat_conversation (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    assistant_id BIGINT NULL,
    title VARCHAR(160) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    KEY idx_ai_chat_conversation_user_updated (user_id, updated_at, id),
    KEY idx_ai_chat_conversation_assistant (assistant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS ai_chat_message (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    conversation_id BIGINT NOT NULL,
    role VARCHAR(16) NOT NULL,
    content LONGTEXT NOT NULL,
    reasoning_content LONGTEXT NULL,
    duration_ms BIGINT NULL,
    wait_duration_ms BIGINT NULL,
    thinking_duration_ms BIGINT NULL,
    generation_duration_ms BIGINT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'SUCCESS',
    sources_json LONGTEXT NOT NULL,
    retrieval_json LONGTEXT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_ai_chat_message_conversation (conversation_id, id),
    CONSTRAINT fk_ai_chat_message_conversation
        FOREIGN KEY (conversation_id) REFERENCES ai_chat_conversation (id)
        ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS spider_task (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    spider_id BIGINT NOT NULL,
    spider_name VARCHAR(128),
    task_id VARCHAR(64),
    task_message LONGTEXT,
    status VARCHAR(32) DEFAULT 'PENDING',
    start_time DATETIME(3),
    end_time DATETIME(3),
    total_cost_ms BIGINT DEFAULT 0,
    success_count INT DEFAULT 0,
    fail_count INT DEFAULT 0,
    error_message TEXT,
    paused_at DATETIME NULL,
    deleted TINYINT DEFAULT 0,
    create_time DATETIME,
    update_time DATETIME,
    KEY idx_spider_task_query (deleted, spider_id, status, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 任务日志
CREATE TABLE IF NOT EXISTS spider_task_log (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    task_id BIGINT NOT NULL,
    spider_id BIGINT,
    url VARCHAR(1024),
    status TINYINT,
    level VARCHAR(16),
    type VARCHAR(16) DEFAULT 'html',
    message VARCHAR(1024),
    cost_ms INT,
    deleted TINYINT DEFAULT 0,
    create_time DATETIME,
    update_time DATETIME,
    KEY idx_spider_task_log_stats (task_id, deleted, type, status),
    KEY idx_spider_task_log_page (task_id, deleted, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 字典（标签，支持父子项）
CREATE TABLE IF NOT EXISTS sys_dict (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    parent_id BIGINT DEFAULT 0,
    label VARCHAR(128) NOT NULL,
    value VARCHAR(128),
    sort INT DEFAULT 0,
    status TINYINT DEFAULT 1,
    deleted TINYINT DEFAULT 0,
    create_time DATETIME,
    update_time DATETIME,
    KEY idx_dict_tree (deleted, status, parent_id, sort, id),
    KEY idx_dict_value (deleted, status, value)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 文件元数据
CREATE TABLE IF NOT EXISTS file_metadata (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    bucket VARCHAR(64),
    object_name VARCHAR(512),
    file_name VARCHAR(255),
    title VARCHAR(512),
    content_type VARCHAR(128),
    file_size BIGINT,
    category VARCHAR(32),
    spider_id BIGINT,
    source VARCHAR(1024),
    referrer VARCHAR(1024),
    deleted TINYINT DEFAULT 0,
    create_time DATETIME,
    update_time DATETIME,
    KEY idx_file_query (deleted, category, spider_id, create_time, id),
    KEY idx_file_page (deleted, create_time, id),
    KEY idx_file_category_page (deleted, category, create_time, id),
    KEY idx_file_spider_page (deleted, spider_id, create_time, id),
    FULLTEXT KEY idx_file_title_ngram (title) WITH PARSER ngram,
    KEY idx_file_object (deleted, object_name(191)),
    UNIQUE KEY uk_file_source (source(768))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 用户收藏及标签
CREATE TABLE IF NOT EXISTS user_favorite (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    content_id VARCHAR(128) NOT NULL,
    tags TEXT,
    deleted TINYINT DEFAULT 0,
    create_time DATETIME,
    update_time DATETIME,
    UNIQUE KEY uk_user_content (user_id, content_id),
    KEY idx_user_id (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 用户搜索历史
CREATE TABLE IF NOT EXISTS search_history (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    keyword VARCHAR(512) NOT NULL,
    deleted TINYINT DEFAULT 0,
    create_time DATETIME,
    update_time DATETIME,
    KEY idx_search_history_user_time (user_id, deleted, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 用户图片预览记录
CREATE TABLE IF NOT EXISTS image_preview_history (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    content_id VARCHAR(128) NOT NULL,
    title TEXT,
    url TEXT,
    spider_name VARCHAR(255),
    image_count INT NOT NULL DEFAULT 0,
    deleted TINYINT DEFAULT 0,
    create_time DATETIME,
    update_time DATETIME,
    KEY idx_image_preview_user_time (user_id, deleted, create_time, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS paper_investment_account (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    initial_cash DECIMAL(18,2) NOT NULL,
    cash_balance DECIMAL(18,2) NOT NULL,
    deleted TINYINT NOT NULL DEFAULT 0,
    create_time DATETIME,
    update_time DATETIME,
    UNIQUE KEY uk_paper_investment_user (user_id),
    KEY idx_paper_investment_account_deleted (deleted, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS paper_investment_holding (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    code CHAR(6) NOT NULL,
    name VARCHAR(128) NOT NULL,
    market VARCHAR(16) NOT NULL,
    instrument_type VARCHAR(16) NOT NULL,
    quantity INT NOT NULL DEFAULT 0,
    available_quantity INT NOT NULL DEFAULT 0,
    average_cost DECIMAL(18,6) NOT NULL DEFAULT 0,
    settled_date DATE,
    deleted TINYINT NOT NULL DEFAULT 0,
    create_time DATETIME,
    update_time DATETIME,
    UNIQUE KEY uk_paper_investment_holding (user_id, code),
    KEY idx_paper_investment_holding_user (user_id, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS paper_investment_trade (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    code CHAR(6) NOT NULL,
    name VARCHAR(128) NOT NULL,
    market VARCHAR(16) NOT NULL,
    instrument_type VARCHAR(16) NOT NULL,
    side VARCHAR(4) NOT NULL,
    quantity INT NOT NULL,
    price DECIMAL(18,4) NOT NULL,
    amount DECIMAL(18,2) NOT NULL,
    commission DECIMAL(18,2) NOT NULL,
    stamp_tax DECIMAL(18,2) NOT NULL DEFAULT 0,
    deleted TINYINT NOT NULL DEFAULT 0,
    create_time DATETIME,
    update_time DATETIME,
    KEY idx_paper_investment_trade_user_time (user_id, deleted, create_time, id),
    KEY idx_paper_investment_trade_code (user_id, code, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS fund_history_cache (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    fund_type VARCHAR(16) NOT NULL,
    code CHAR(6) NOT NULL,
    frequency VARCHAR(8) NOT NULL,
    trade_date DATE NOT NULL,
    name VARCHAR(128) NOT NULL,
    open DECIMAL(20,8),
    close DECIMAL(20,8),
    high DECIMAL(20,8),
    low DECIMAL(20,8),
    volume DECIMAL(28,6),
    change_percent DECIMAL(12,6),
    unit_nav DECIMAL(20,8),
    cumulative_nav DECIMAL(20,8),
    UNIQUE KEY uk_fund_history_cache (fund_type, code, frequency, trade_date),
    KEY idx_fund_history_cache_date (code, fund_type, frequency, trade_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS stock_history_cache (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    code CHAR(6) NOT NULL,
    trade_date DATE NOT NULL,
    name VARCHAR(128) NOT NULL,
    open DECIMAL(20,8),
    close DECIMAL(20,8),
    high DECIMAL(20,8),
    low DECIMAL(20,8),
    volume DECIMAL(28,6),
    change_percent DECIMAL(12,6),
    UNIQUE KEY uk_stock_history_cache (code, trade_date),
    KEY idx_stock_history_cache_date (code, trade_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS stock_watchlist (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    code CHAR(6) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_stock_watchlist_code (code),
    KEY idx_stock_watchlist_create_time (create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS stock_refresh_setting (
    id TINYINT UNSIGNED PRIMARY KEY,
    frequency VARCHAR(16) NOT NULL DEFAULT 'DAILY',
    trigger_time VARCHAR(5) NOT NULL DEFAULT '18:35',
    last_run_slot VARCHAR(32),
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT IGNORE INTO stock_refresh_setting (id, frequency) VALUES (1, 'DAILY');

CREATE TABLE IF NOT EXISTS cf_ip_candidate (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    ip_address VARCHAR(45) NOT NULL,
    region VARCHAR(64) NOT NULL DEFAULT '全球任播',
    colo VARCHAR(3),
    colo_updated_at DATETIME,
    source_range_id BIGINT,
    latency_ms INT,
    ping_ms DECIMAL(9,3),
    tls_ms DECIMAL(9,3),
    speed_mbps DECIMAL(10,3),
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    error_message VARCHAR(255),
    last_tested_at DATETIME,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_cf_ip_candidate_address (ip_address),
    KEY idx_cf_ip_candidate_latency (status, latency_ms)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS cf_ip_range (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    cidr VARCHAR(64) NOT NULL,
    ip_version TINYINT NOT NULL,
    region VARCHAR(64) NOT NULL DEFAULT '全球任播',
    colo VARCHAR(3),
    active TINYINT NOT NULL DEFAULT 1,
    enabled TINYINT NOT NULL DEFAULT 1,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_cf_ip_range_cidr (cidr),
    KEY idx_cf_ip_range_active_version (active, ip_version, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS history_sync_setting (
    id TINYINT PRIMARY KEY,
    max_concurrent_requests INT NOT NULL DEFAULT 1,
    enabled_apis VARCHAR(128) NOT NULL DEFAULT 'TENCENT',
    request_interval_millis INT NOT NULL DEFAULT 1000,
    chunk_days INT NOT NULL DEFAULT 365,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT IGNORE INTO history_sync_setting (id, max_concurrent_requests, enabled_apis, request_interval_millis, chunk_days)
VALUES (1, 1, 'TENCENT', 1000, 365);

CREATE TABLE IF NOT EXISTS history_sync_task (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    instrument_type VARCHAR(16) NOT NULL,
    status VARCHAR(16) NOT NULL,
    total_count INT NOT NULL DEFAULT 0,
    finished_count INT NOT NULL DEFAULT 0,
    success_count INT NOT NULL DEFAULT 0,
    failed_count INT NOT NULL DEFAULT 0,
    message VARCHAR(2000),
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    started_at DATETIME,
    completed_at DATETIME,
    KEY idx_history_sync_task_type_created (instrument_type, created_at),
    KEY idx_history_sync_task_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS history_sync_task_item (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    task_id BIGINT NOT NULL,
    instrument_type VARCHAR(16) NOT NULL,
    fund_type VARCHAR(16),
    code CHAR(6) NOT NULL,
    name VARCHAR(128) NOT NULL,
    status VARCHAR(16) NOT NULL,
    message VARCHAR(2000),
    point_count INT,
    started_at DATETIME,
    finished_at DATETIME,
    KEY idx_history_sync_item_task_status (task_id, status),
    KEY idx_history_sync_item_instrument (instrument_type, fund_type, code),
    CONSTRAINT fk_history_sync_item_task
        FOREIGN KEY (task_id) REFERENCES history_sync_task (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS fund_watchlist (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    fund_type VARCHAR(16) NOT NULL,
    code CHAR(6) NOT NULL,
    frequency VARCHAR(8) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_fund_watchlist (fund_type, code, frequency),
    KEY idx_fund_watchlist_code (code, fund_type, frequency)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS fund_refresh_setting (
    id TINYINT UNSIGNED PRIMARY KEY,
    frequency VARCHAR(16) NOT NULL DEFAULT 'DAILY',
    trigger_time VARCHAR(5) NOT NULL DEFAULT '18:30',
    last_run_slot VARCHAR(32),
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT IGNORE INTO fund_refresh_setting (id, frequency) VALUES (1, 'DAILY');

CREATE TABLE IF NOT EXISTS fund_catalog (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    fund_type VARCHAR(16) NOT NULL,
    code CHAR(6) NOT NULL,
    name VARCHAR(128) NOT NULL,
    category VARCHAR(64),
    pinyin VARCHAR(128),
    synced_at DATETIME NOT NULL,
    UNIQUE KEY uk_fund_catalog (fund_type, code),
    KEY idx_fund_catalog_name (name, code),
    KEY idx_fund_catalog_type_code (fund_type, code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS fund_profile (
    fund_type VARCHAR(16) NOT NULL,
    code CHAR(6) NOT NULL,
    fund_full_name VARCHAR(255),
    issue_date VARCHAR(64),
    established_date VARCHAR(64),
    listing_date VARCHAR(64),
    establishment_scale VARCHAR(128),
    net_asset_scale VARCHAR(128),
    net_asset_scale_as_of VARCHAR(64),
    share_scale VARCHAR(128),
    share_scale_as_of VARCHAR(64),
    management_company VARCHAR(255),
    custodian VARCHAR(255),
    manager_names TEXT,
    distribution_since_launch VARCHAR(255),
    management_fee_rate VARCHAR(128),
    custodian_fee_rate VARCHAR(128),
    service_fee_rate VARCHAR(128),
    max_subscription_fee_rate VARCHAR(128),
    max_purchase_fee_rate VARCHAR(128),
    max_redemption_fee_rate VARCHAR(128),
    benchmark TEXT,
    tracking_target VARCHAR(255),
    investment_objective MEDIUMTEXT,
    investment_philosophy MEDIUMTEXT,
    investment_scope MEDIUMTEXT,
    investment_strategy MEDIUMTEXT,
    dividend_policy MEDIUMTEXT,
    risk_return_feature MEDIUMTEXT,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (fund_type, code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS stock_catalog (
    code CHAR(6) PRIMARY KEY,
    name VARCHAR(128) NOT NULL,
    market VARCHAR(16) NOT NULL,
    industry VARCHAR(128),
    synced_at DATETIME NOT NULL,
    KEY idx_stock_catalog_name (name),
    KEY idx_stock_catalog_market_code (market, code),
    KEY idx_stock_catalog_industry (industry)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS stock_profile (
    code CHAR(6) PRIMARY KEY,
    company_name VARCHAR(255),
    former_names TEXT,
    legal_representative VARCHAR(128),
    registered_capital VARCHAR(128),
    established_date VARCHAR(64),
    province VARCHAR(64),
    employee_count VARCHAR(64),
    main_business MEDIUMTEXT,
    business_scope MEDIUMTEXT,
    company_profile MEDIUMTEXT,
    registered_address VARCHAR(512),
    website VARCHAR(255),
    email VARCHAR(255),
    phone VARCHAR(128),
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 初始化角色
INSERT INTO sys_role (id, name, code, description, status) VALUES
(1, '管理员', 'admin', '系统管理员', 1),
(2, '普通用户', 'user', '普通用户', 1);

-- 初始化权限
INSERT INTO sys_permission (id, name, code, parent_id, type, path, icon, sort) VALUES
(1, '用户管理', 'user', 0, 1, '/user', 'User', 1),
(2, '爬虫管理', 'spider', 0, 1, '/spider', 'Connection', 2),
(3, '任务管理', 'task', 0, 1, '/task', 'List', 3),
(4, '数据搜索', 'search', 0, 1, '/search', 'Search', 4),
(5, '文件管理', 'file', 0, 1, '/file', 'Folder', 5),
(6, '查看用户', 'user:list', 1, 2, NULL, 1),
(7, '创建用户', 'user:create', 1, 2, NULL, 2),
(8, '查看爬虫', 'spider:list', 2, 2, NULL, 1),
(9, '创建爬虫', 'spider:create', 2, 2, NULL, 2),
(10, '执行爬虫', 'spider:run', 2, 2, NULL, 3),
(11, '搜索数据', 'search:query', 4, 2, NULL, 1),
(12, '系统管理', 'system', 0, 0, NULL, 'Setting', 6),
(13, '角色管理', 'role', 12, 1, '/role', 'Avatar', 1),
(14, '权限管理', 'permission', 12, 1, '/permission', 'Lock', 2),
(15, '字典管理', 'dict', 12, 1, '/dict', 'PriceTag', 3),
(16, '我的收藏', 'favorite', 0, 1, '/favorite', 'Folder', 6),
(17, '图片预览记录', 'image-history', 0, 1, '/image-history', 'Picture', 7),
(18, '模拟投资', 'investment', 0, 0, NULL, 'TrendCharts', 8),
(23, '基金管理', 'investment:fund-management', 18, 1, '/investment/fund-management', 'Coin', 3),
(24, '股票管理', 'investment:stock-management', 18, 1, '/investment/stock-management', 'TrendCharts', 2),
(25, 'CF IP 优选', 'cf-ip:manage', 12, 1, '/cf-ip-management', 'Connection', 4),
(26, '管理 RAG 配置', 'ai:config', 30, 2, NULL, 1),
(33, '模型管理', 'ai:models', 12, 1, '/ai-models', 'Cpu', 6),
(30, '知识库管理', 'ai:knowledge', 12, 1, '/ai-knowledge', 'DataLine', 8),
(32, '知识库文档管理', 'ai:knowledge-documents', 12, 1, '/ai-knowledge-documents', 'Document', 9),
(27, 'AI 助手', 'ai:chat', 0, 1, '/ai-chat', 'ChatDotRound', 9),
(31, 'AI 助手管理', 'ai:assistant', 0, 1, '/ai-assistants', 'Service', 10),
(34, '语音合成', 'ai:tts', 0, 1, '/ai-tts', 'Microphone', 11),
(35, '音乐生成', 'ai:music', 0, 1, '/ai-music', 'Headset', 12);

-- 角色权限绑定（管理员拥有全部权限）
INSERT INTO sys_role_permission (role_id, permission_id) VALUES
(1, 1),(1, 2),(1, 3),(1, 4),(1, 5),
(1, 6),(1, 7),(1, 8),(1, 9),(1, 10),(1, 11),
(1, 12),(1, 13),(1, 14),(1, 15),(1, 16),(1, 17),(1, 18),(1, 23),(1, 24),
(1, 25),(1, 26),(1, 27),(1, 30),(1, 31),(1, 32),(1, 33),(1, 34),(1, 35),
(2, 18),(2, 23),(2, 24);

-- 默认管理员 (密码: admin123, MD5)
INSERT INTO sys_user (id, username, password, nickname, status, role_id) VALUES
(1, 'admin', 'e10adc3949ba59abbe56e057f20f883e', '管理员', 1, 1),
(2, 'user', 'e10adc3949ba59abbe56e057f20f883e', '普通用户', 1, 2);
