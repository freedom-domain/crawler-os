-- ai_music_protocol 增加 时长下限 列（每模型可配置，随模型管理页「音乐生成」标签维护）：
-- NULL 按全局默认 1 秒生效；与时长上限共同构成每模型的时长区间 [下限, 上限]，
-- 生成时长在提交阶段按所选模型的区间校验（ACE Music 模型支持 0.08–600 秒）。
-- 列不存在时才添加，可重复执行。
SET @ai_music_protocol_min_col_sql = IF(
    (SELECT COUNT(*) FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'ai_music_protocol'
       AND column_name = 'min_duration_sec') = 0,
    'ALTER TABLE ai_music_protocol
        ADD COLUMN min_duration_sec INT NULL COMMENT ''生成参数：时长下限（秒），NULL 按默认 1'' AFTER max_duration_sec',
    'SELECT 1'
);
PREPARE ai_music_protocol_min_col_stmt FROM @ai_music_protocol_min_col_sql;
EXECUTE ai_music_protocol_min_col_stmt;
DEALLOCATE PREPARE ai_music_protocol_min_col_stmt;