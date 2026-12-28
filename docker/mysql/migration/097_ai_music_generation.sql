-- 音乐生成功能：生成历史记录表 + 音乐生成菜单（ai:music）
-- 已有数据库执行本迁移；新建数据库由 init.sql / init-local.sql 覆盖。

CREATE TABLE IF NOT EXISTS ai_music_generation (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL COMMENT '生成用户',
    model_name VARCHAR(128) NOT NULL DEFAULT '' COMMENT '生成时模型名称（快照）',
    prompt MEDIUMTEXT NOT NULL COMMENT '音乐风格描述',
    lyrics MEDIUMTEXT NOT NULL COMMENT '歌词（空字符串表示纯音乐）',
    duration_sec INT NOT NULL DEFAULT 30 COMMENT '请求时长（秒）',
    seed INT NOT NULL DEFAULT 42 COMMENT '随机种子',
    num_inference_steps INT NOT NULL DEFAULT 15 COMMENT '推理步数',
    sampler_mode VARCHAR(32) NOT NULL DEFAULT 'ab3' COMMENT '采样器模式',
    loop_depth INT NOT NULL DEFAULT 2 COMMENT '循环深度',
    language VARCHAR(16) NOT NULL DEFAULT 'auto' COMMENT '歌词语言',
    audio_bucket VARCHAR(128) NOT NULL COMMENT '音频对象存储桶',
    audio_object VARCHAR(512) NOT NULL COMMENT '音频对象键',
    audio_format VARCHAR(16) NOT NULL DEFAULT 'wav' COMMENT '音频格式',
    audio_size BIGINT NOT NULL DEFAULT 0 COMMENT '音频字节数',
    sample_rate INT NULL COMMENT '服务返回的采样率（Hz）',
    channels INT NULL COMMENT '服务返回的声道数',
    elapsed_ms BIGINT NOT NULL DEFAULT 0 COMMENT '生成耗时（毫秒）',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_ai_music_generation_user (user_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO sys_permission (name, code, parent_id, type, path, icon, sort)
SELECT '音乐生成', 'ai:music', 0, 1, '/ai-music', 'Headset', 12
WHERE NOT EXISTS (
    SELECT 1 FROM sys_permission existing WHERE existing.code = 'ai:music'
);

UPDATE sys_permission
SET name = '音乐生成',
    parent_id = 0,
    type = 1,
    path = '/ai-music',
    icon = 'Headset',
    sort = 12,
    deleted = 0
WHERE code = 'ai:music';

INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT role.id, permission.id
FROM sys_role role
JOIN sys_permission permission ON permission.code = 'ai:music'
WHERE role.code = 'admin';