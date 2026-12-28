-- 音乐生成：记录名称（生成时可选填写，留空按风格描述自动生成），支持重命名
-- 已有数据库执行本迁移；新建数据库由 init.sql / init-local.sql 覆盖。

ALTER TABLE ai_music_generation
    ADD COLUMN name VARCHAR(128) NOT NULL DEFAULT '' COMMENT '记录名称（可重命名）' AFTER user_id;

-- 存量记录回填默认名称：取风格描述前 30 个字符，超长加省略号
UPDATE ai_music_generation
SET name = CONCAT(LEFT(prompt, 30), CASE WHEN CHAR_LENGTH(prompt) > 30 THEN '…' ELSE '' END)
WHERE name = '';