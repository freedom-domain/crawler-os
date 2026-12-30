-- 音乐生成模型的生成参数（每模型配置，随模型管理页「音乐生成」标签维护）：
-- ai_music_protocol 增加 时长默认/时长上限/推理步数/采样器模式/循环深度/语言 六列（均可空，
-- NULL 按 application.yml/内置默认值 200/600/15/ab3/2/auto 生效）；生成请求未指定的参数
-- 按所选模型的这些默认值生效，时长上限与模型单次生成能力一致（ACE Music 模型 0.08–600 秒），
-- 超出时在提交阶段明确报错。
-- 同时清理此前误加在 ai_music_config（接口配置，全局单行）上的同名列：生成参数按模型维护，
-- 接口配置仅保留 AI 辅助 Token 预算（列不存在时跳过，可重复执行）。
SET @ai_music_protocol_gen_cols_sql = IF(
    (SELECT COUNT(*) FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'ai_music_protocol'
       AND column_name = 'default_duration_sec') = 0,
    'ALTER TABLE ai_music_protocol
        ADD COLUMN default_duration_sec INT NULL COMMENT ''生成参数默认：时长（秒），NULL 按默认 200'',
        ADD COLUMN max_duration_sec INT NULL COMMENT ''生成参数：时长上限（秒），与模型单次生成上限一致，NULL 按默认 600'',
        ADD COLUMN default_steps INT NULL COMMENT ''生成参数默认：推理步数，NULL 按默认 15'',
        ADD COLUMN default_sampler_mode VARCHAR(32) NULL COMMENT ''生成参数默认：采样器模式（ace 旧版协议），NULL 按默认 ab3'',
        ADD COLUMN default_loop_depth INT NULL COMMENT ''生成参数默认：循环深度（ace 旧版协议），NULL 按默认 2'',
        ADD COLUMN default_language VARCHAR(16) NULL COMMENT ''生成参数默认：歌词语言，NULL 按默认 auto''',
    'SELECT 1'
);
PREPARE ai_music_protocol_gen_cols_stmt FROM @ai_music_protocol_gen_cols_sql;
EXECUTE ai_music_protocol_gen_cols_stmt;
DEALLOCATE PREPARE ai_music_protocol_gen_cols_stmt;

SET @ai_music_config_drop_cols_sql = IF(
    (SELECT COUNT(*) FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'ai_music_config'
       AND column_name = 'default_duration_sec') > 0,
    'ALTER TABLE ai_music_config
        DROP COLUMN default_duration_sec,
        DROP COLUMN max_duration_sec,
        DROP COLUMN default_steps,
        DROP COLUMN default_sampler_mode,
        DROP COLUMN default_loop_depth,
        DROP COLUMN default_language,
        COMMENT = ''音乐生成接口配置（AI 辅助 Token 预算；服务地址/模型/API Key 见 ai_music_protocol，生成参数默认值见 ai_music_protocol）''',
    'SELECT 1'
);
PREPARE ai_music_config_drop_cols_stmt FROM @ai_music_config_drop_cols_sql;
EXECUTE ai_music_config_drop_cols_stmt;
DEALLOCATE PREPARE ai_music_config_drop_cols_stmt;