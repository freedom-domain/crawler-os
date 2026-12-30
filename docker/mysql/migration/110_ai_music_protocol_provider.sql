-- 音乐生成模型关联供应商：ai_music_protocol 增加 provider_id。
-- 关联后服务地址与 API Key 跟随供应商（保存时写入地址快照，供应商变更同步已绑定模型，
-- 未单独配置密钥时沿用供应商密钥）；为空表示档案直接使用自身配置（启动种子的内置档案）。
-- 模型管理页「音乐生成」标签按供应商选择维护；音乐生成页「接口配置」仅保留 AI 辅助 Token 预算。
SET @ai_music_protocol_provider_column_sql = IF(
    (SELECT COUNT(*) FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'ai_music_protocol'
       AND column_name = 'provider_id') = 0,
    'ALTER TABLE ai_music_protocol ADD COLUMN provider_id BIGINT NULL COMMENT ''供应商 ID（关联后服务地址与 API Key 跟随供应商；为空表示档案直接配置）'' AFTER api_style',
    'SELECT 1'
);
PREPARE ai_music_protocol_provider_stmt FROM @ai_music_protocol_provider_column_sql;
EXECUTE ai_music_protocol_provider_stmt;
DEALLOCATE PREPARE ai_music_protocol_provider_stmt;