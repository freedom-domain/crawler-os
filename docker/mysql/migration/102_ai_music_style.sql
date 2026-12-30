-- 音乐生成记录新增风格字段：记录生成时选择的音乐风格（生成表单/一键生成选定后随生成保存）
-- 已有数据库执行本迁移；新建数据库由 init.sql / init-local.sql 覆盖。
-- 存量记录无风格来源，保持默认空字符串（表示未选择）。

ALTER TABLE ai_music_generation
    ADD COLUMN style VARCHAR(128) NOT NULL DEFAULT '' COMMENT '音乐风格（生成时选择，空字符串表示未选择）' AFTER model_name;