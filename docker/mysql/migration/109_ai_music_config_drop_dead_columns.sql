-- 清理音乐配置迭代产生的死列：服务地址/模型/接口协议/API Key 已全部迁移到协议档案表（ai_music_protocol），
-- ai_music_config 仅保留 AI 辅助 Token 预算。
-- 1) 旧版协议档案表（早期迁移建表、未含 api_key 列）补齐该列；
-- 2) ai_music_config 的死列存在即删（幂等；新数据库无这些列，本步为空操作）。
-- 注意：若曾在接口配置层设置过共用 API Key 且未执行过旧 108 迁移，请先记录值并在协议档案中重新填入。

-- 1. 确保 ai_music_protocol.api_key 存在
SET @protocol_api_key_sql = IF(
    (SELECT COUNT(*) FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'ai_music_protocol'
       AND column_name = 'api_key') = 0,
    'ALTER TABLE ai_music_protocol
        ADD COLUMN api_key VARCHAR(1024) NOT NULL DEFAULT '''' COMMENT ''API Key（服务未鉴权时留空）'' AFTER model',
    'SELECT 1'
);
PREPARE ai_music_protocol_api_key_stmt FROM @protocol_api_key_sql;
EXECUTE ai_music_protocol_api_key_stmt;
DEALLOCATE PREPARE ai_music_protocol_api_key_stmt;

-- 2. ai_music_config 死列：存在即删（逐列判断，全部不存在时为空操作）
SET @music_config_drop_cols = CONCAT(
    IF((SELECT COUNT(*) FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'ai_music_config' AND column_name = 'base_url') > 0,
       ', DROP COLUMN base_url', ''),
    IF((SELECT COUNT(*) FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'ai_music_config' AND column_name = 'model') > 0,
       ', DROP COLUMN model', ''),
    IF((SELECT COUNT(*) FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'ai_music_config' AND column_name = 'api_protocol') > 0,
       ', DROP COLUMN api_protocol', ''),
    IF((SELECT COUNT(*) FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'ai_music_config' AND column_name = 'ace_base_url') > 0,
       ', DROP COLUMN ace_base_url', ''),
    IF((SELECT COUNT(*) FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'ai_music_config' AND column_name = 'ace_model') > 0,
       ', DROP COLUMN ace_model', ''),
    IF((SELECT COUNT(*) FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'ai_music_config' AND column_name = 'api_key') > 0,
       ', DROP COLUMN api_key', '')
);
SET @music_config_drop_stmt = IF(@music_config_drop_cols = '',
    'SELECT 1',
    CONCAT('ALTER TABLE ai_music_config', @music_config_drop_cols));
PREPARE ai_music_config_drop_stmt FROM @music_config_drop_stmt;
EXECUTE ai_music_config_drop_stmt;
DEALLOCATE PREPARE ai_music_config_drop_stmt;