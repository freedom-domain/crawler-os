-- 音乐生成接口配置增加 AI 辅助 token 预算字段：AI 名称/描述/歌词/一键生成/时长推荐
-- 各自的生成 token 上限（含推理模型思考 token，实际生效值再按聊天模型上下文长度钳制）。
-- 已有数据库执行本迁移；新建数据库由 init.sql / init-local.sql 覆盖。

SET @ai_music_config_assist_tokens_column_sql = IF(
    (SELECT COUNT(*) FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'ai_music_config'
       AND column_name = 'music_assist_name_tokens') = 0,
    'ALTER TABLE ai_music_config
        ADD COLUMN music_assist_name_tokens INT NOT NULL DEFAULT 1000 COMMENT ''AI 辅助 Token 预算：名称'' AFTER api_key,
        ADD COLUMN music_assist_description_tokens INT NOT NULL DEFAULT 1500 COMMENT ''AI 辅助 Token 预算：描述'' AFTER music_assist_name_tokens,
        ADD COLUMN music_assist_lyrics_tokens INT NOT NULL DEFAULT 3000 COMMENT ''AI 辅助 Token 预算：歌词'' AFTER music_assist_description_tokens,
        ADD COLUMN music_assist_all_tokens INT NOT NULL DEFAULT 8000 COMMENT ''AI 辅助 Token 预算：一键生成'' AFTER music_assist_lyrics_tokens,
        ADD COLUMN music_assist_duration_tokens INT NOT NULL DEFAULT 1000 COMMENT ''AI 辅助 Token 预算：时长推荐'' AFTER music_assist_all_tokens',
    'SELECT 1'
);
PREPARE ai_music_config_assist_tokens_stmt
    FROM @ai_music_config_assist_tokens_column_sql;
EXECUTE ai_music_config_assist_tokens_stmt;
DEALLOCATE PREPARE ai_music_config_assist_tokens_stmt;