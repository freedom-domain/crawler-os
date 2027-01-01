-- 音乐生成接口配置（单行）新增歌词对齐引擎选择与 STARS 歌声对齐服务配置列：
-- align_engine 选择歌词对齐引擎：whisperx=转写匹配（默认）/ stars=歌声强制对齐；NULL 沿用 application.yml 默认。
-- STARS 列 NULL 沿用 application.yml/环境变量默认（app.ai.stars）；
-- stars_music_dir 为后端写音频的目录（须与 STARS 容器 bind-mount 共享，见 docker-compose crawler-ai-service volumes），
-- stars_remote_music_dir 为 STARS 容器内可见的对应目录路径（STARS 服务只接受容器内 /mnt 或 /data 下的音频路径）。

ALTER TABLE ai_music_config
    ADD COLUMN align_engine VARCHAR(16) NULL COMMENT '歌词对齐引擎：whisperx=转写匹配、stars=歌声强制对齐（NULL 沿用默认 whisperx）',
    ADD COLUMN stars_base_url VARCHAR(512) NULL COMMENT 'STARS 对齐服务基础地址（NULL 沿用默认；空字符串表示停用 STARS 对齐）',
    ADD COLUMN stars_model VARCHAR(32) NULL COMMENT 'STARS 模型：chinese=中文、bilingual=中英双语（NULL 沿用默认 chinese）',
    ADD COLUMN stars_timeout_seconds INT NULL COMMENT 'STARS 对齐请求超时秒数（NULL 沿用默认 1200）',
    ADD COLUMN stars_music_dir VARCHAR(512) NULL COMMENT '后端写对齐音频的目录（与 STARS 容器共享挂载；NULL 沿用默认）',
    ADD COLUMN stars_remote_music_dir VARCHAR(512) NULL COMMENT 'STARS 容器内可见的音频目录路径（对应 stars_music_dir；NULL 沿用默认）';
