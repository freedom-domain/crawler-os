-- audio.cpp 模型备份表：记录服务端模型定义（经平台「新增模型」注册的模型 + 「同步/恢复」补录的全部模型，含 server.json 配置的）。
-- audio.cpp 服务端的动态注册只存于内存、不写盘，服务重启即丢失；server.json 配置的模型由 audio.cpp 自行持久化。
-- 本表保存模型定义，供 audio.cpp 重启后通过「同步/恢复」重新注册，使数据库成为服务端模型列表的完整镜像。

CREATE TABLE IF NOT EXISTS ai_audio_cpp_model (
    id BIGINT NOT NULL AUTO_INCREMENT,
    provider_id BIGINT NOT NULL COMMENT 'audio.cpp 供应商 ID',
    model_id VARCHAR(256) NOT NULL COMMENT 'audio.cpp 服务端模型 ID',
    path VARCHAR(1024) NOT NULL DEFAULT '' COMMENT '服务端本地模型路径（GGUF 文件或模型包目录）',
    family VARCHAR(128) NOT NULL DEFAULT '' COMMENT '模型家族实现名',
    task VARCHAR(32) NOT NULL DEFAULT 'tts' COMMENT '任务路由',
    mode VARCHAR(32) NOT NULL DEFAULT 'offline' COMMENT '运行模式 offline/streaming',
    device INT NULL COMMENT '后端设备索引（NULL 用服务端默认）',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_audio_cpp_model (provider_id, model_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='audio.cpp 模型备份（服务重启后恢复用）';

-- 若已按旧版执行过本迁移（表注释为「动态模型备份」），可手动修正注释（不影响功能）：
-- ALTER TABLE ai_audio_cpp_model COMMENT='audio.cpp 模型备份（服务重启后恢复用）';
