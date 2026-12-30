-- 音乐生成协议档案表：接口风格对应的服务地址、模型名称与 API Key，可增删改查管理，生成表单按此选择。
-- 初始档案由应用启动时 MusicProtocolService 在表为空时种子（取值来自 yml 配置：ACE-Step 1.5 / ACE music 旧版）。

CREATE TABLE IF NOT EXISTS ai_music_protocol (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(64) NOT NULL COMMENT '协议名称（生成表单下拉显示）',
    api_style VARCHAR(32) NOT NULL COMMENT '接口风格：acestep15=ACE-Step 1.5 异步任务 API，ace=旧版 /v1/tasks/run 同步 API',
    base_url VARCHAR(512) NOT NULL DEFAULT '' COMMENT '服务基础地址',
    model VARCHAR(128) NOT NULL DEFAULT '' COMMENT '模型名称',
    api_key VARCHAR(1024) NOT NULL DEFAULT '' COMMENT 'API Key（服务未鉴权时留空）',
    sort_order INT NOT NULL DEFAULT 0 COMMENT '排序（生成表单下拉升序）',
    enabled TINYINT NOT NULL DEFAULT 1 COMMENT '启用：1=启用 0=停用',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='音乐生成协议档案';