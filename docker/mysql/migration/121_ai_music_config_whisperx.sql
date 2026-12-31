-- 音乐生成接口配置（单行）新增 whisperX 歌词对齐服务配置列：
-- NULL 表示沿用 application.yml/环境变量默认（app.ai.whisperx）；保存后非 NULL 值生效（保存即生效）。
-- 服务地址空字符串表示停用歌词对齐功能；whisperX API Key 仍在 yml/环境变量配置（app.ai.whisperx.api-key），不入本表。

ALTER TABLE ai_music_config
    ADD COLUMN whisperx_base_url VARCHAR(512) NULL COMMENT 'whisperX 对齐服务基础地址（NULL 沿用默认；空字符串表示停用歌词对齐）',
    ADD COLUMN whisperx_language VARCHAR(32) NULL COMMENT '默认语言代码（NULL 沿用默认；空=服务端自动检测）',
    ADD COLUMN whisperx_timeout_seconds INT NULL COMMENT '对齐请求超时秒数（NULL 沿用默认 600）';