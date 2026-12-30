-- 音乐生成模型默认选项：ai_music_protocol 增加 is_default（全局唯一）。
-- 生成表单默认选中默认模型；创建首个模型（当前无默认）时自动成为默认，
-- 编辑勾选「设为默认」会替换其他模型；删除默认模型时按排序自动顺延下一个。
SET @ai_music_protocol_default_column_sql = IF(
    (SELECT COUNT(*) FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'ai_music_protocol'
       AND column_name = 'is_default') = 0,
    'ALTER TABLE ai_music_protocol ADD COLUMN is_default TINYINT NOT NULL DEFAULT 0 COMMENT ''默认模型：1=默认（生成表单默认选中，全局唯一）'' AFTER enabled',
    'SELECT 1'
);
PREPARE ai_music_protocol_default_stmt FROM @ai_music_protocol_default_column_sql;
EXECUTE ai_music_protocol_default_stmt;
DEALLOCATE PREPARE ai_music_protocol_default_stmt;

-- 存量数据回填：表内已有档案且尚无默认模型时，把排序最前的档案设为默认
-- （与启动种子逻辑一致：第一个内置档案 ACE-Step 1.5 为默认）。
SET @ai_music_first_protocol_id = (
    SELECT id FROM (
        SELECT id FROM ai_music_protocol ORDER BY sort_order ASC, id ASC LIMIT 1
    ) t
);
SET @ai_music_has_default = (SELECT COUNT(*) FROM ai_music_protocol WHERE is_default = 1);
SET @ai_music_backfill_sql = IF(
    @ai_music_first_protocol_id IS NOT NULL AND @ai_music_has_default = 0,
    CONCAT('UPDATE ai_music_protocol SET is_default = 1 WHERE id = ', @ai_music_first_protocol_id),
    'SELECT 1'
);
PREPARE ai_music_default_backfill_stmt FROM @ai_music_backfill_sql;
EXECUTE ai_music_default_backfill_stmt;
DEALLOCATE PREPARE ai_music_default_backfill_stmt;