-- 历史行情同步增加 chunk_days 配置：每次向数据源拉取的时间跨度（天）。
-- 此前场内基金/股票日 K 与场外净值固定按一年一段请求，现可在“历史行情同步设置”中调整（30-366 天，默认 365 保持原行为）。
SET @history_sync_chunk_days_column_sql = IF(
    (SELECT COUNT(*) FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'history_sync_setting'
       AND column_name = 'chunk_days') = 0,
    'ALTER TABLE history_sync_setting ADD COLUMN chunk_days INT NOT NULL DEFAULT 365',
    'SELECT 1'
);
PREPARE history_sync_chunk_days_stmt FROM @history_sync_chunk_days_column_sql;
EXECUTE history_sync_chunk_days_stmt;
DEALLOCATE PREPARE history_sync_chunk_days_stmt;
