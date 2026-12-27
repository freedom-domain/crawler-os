-- 语音合成功能：生成历史记录表 + 语音合成菜单（ai:tts）
-- 已有数据库执行本迁移；新建数据库由 init.sql / init-local.sql 覆盖。

CREATE TABLE IF NOT EXISTS ai_tts_generation (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL COMMENT '生成用户',
    tts_model_id BIGINT NULL COMMENT 'TTS 模型 ID（模型删除后保留记录）',
    model_name VARCHAR(128) NOT NULL DEFAULT '' COMMENT '生成时模型名称（快照）',
    voice VARCHAR(64) NOT NULL DEFAULT '' COMMENT '音色参数（空表示使用服务默认）',
    content MEDIUMTEXT NOT NULL COMMENT '合成文本',
    audio_bucket VARCHAR(128) NOT NULL COMMENT '音频对象存储桶',
    audio_object VARCHAR(512) NOT NULL COMMENT '音频对象键',
    audio_format VARCHAR(16) NOT NULL DEFAULT 'mp3' COMMENT '音频格式',
    audio_size BIGINT NOT NULL DEFAULT 0 COMMENT '音频字节数',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_ai_tts_generation_user (user_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO sys_permission (name, code, parent_id, type, path, icon, sort)
SELECT '语音合成', 'ai:tts', 0, 1, '/ai-tts', 'Microphone', 11
WHERE NOT EXISTS (
    SELECT 1 FROM sys_permission existing WHERE existing.code = 'ai:tts'
);

UPDATE sys_permission
SET name = '语音合成',
    parent_id = 0,
    type = 1,
    path = '/ai-tts',
    icon = 'Microphone',
    sort = 11,
    deleted = 0
WHERE code = 'ai:tts';

INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT role.id, permission.id
FROM sys_role role
JOIN sys_permission permission ON permission.code = 'ai:tts'
WHERE role.code = 'admin';