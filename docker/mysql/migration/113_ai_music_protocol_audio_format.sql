-- ACE-Step 1.5 音频格式：ai_music_protocol 增加 audio_format 列（可空，默认 mp3）。
-- 仅对 acestep15 协议模型生效（旧版 ace 协议输出固定 wav，不使用该列）；
-- 生成请求不携带该参数，由合成端从模型配置读取并作为 audio_format 请求字段发送。
SET @ai_music_protocol_audio_format_sql = IF(
    (SELECT COUNT(*) FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'ai_music_protocol'
       AND column_name = 'audio_format') = 0,
    'ALTER TABLE ai_music_protocol
        ADD COLUMN audio_format VARCHAR(16) NULL COMMENT ''音频格式：mp3/wav，仅 ACE-Step 1.5 协议生效，NULL 按默认 mp3''',
    'SELECT 1'
);
PREPARE ai_music_protocol_audio_format_stmt FROM @ai_music_protocol_audio_format_sql;
EXECUTE ai_music_protocol_audio_format_stmt;
DEALLOCATE PREPARE ai_music_protocol_audio_format_stmt;