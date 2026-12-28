-- 音乐生成：歌词随音频一同保存到 MinIO（同 UUID 的 .txt 文件），记录歌词对象键
-- 已有数据库执行本迁移；新建数据库由 init.sql / init-local.sql 覆盖。

ALTER TABLE ai_music_generation
    ADD COLUMN lyrics_object VARCHAR(512) NULL COMMENT '歌词文本对象键（与音频同 UUID 的 .txt，无歌词时为 NULL）' AFTER audio_object;