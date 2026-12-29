-- 音乐生成接口配置：ACE music 服务地址/模型名称/API Key 数据库持久化（单行），
-- 模型管理页「音乐生成接口」标签管理，保存即生效；服务启动时若无记录则按 application.yml/环境变量初始化。
-- 已有数据库执行本迁移；新建数据库由 init.sql / init-local.sql 覆盖。

CREATE TABLE IF NOT EXISTS ai_music_config (
    id VARCHAR(64) NOT NULL COMMENT '配置标识：固定 default（单行）',
    base_url VARCHAR(512) NOT NULL DEFAULT '' COMMENT '音乐生成服务基础地址',
    model VARCHAR(128) NOT NULL DEFAULT 'ace_music' COMMENT '模型名称',
    api_key VARCHAR(1024) NOT NULL DEFAULT '' COMMENT 'API Key（服务未鉴权时留空）',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='音乐生成接口配置';