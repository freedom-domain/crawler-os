-- 音乐自动生成任务（定时版 AI 一键生成）：任务保存「AI 一键生成」的选择参数
-- （AI 模型/歌曲主题/歌曲情绪/音乐风格/乐器/风格描述），后端定时扫描「启用且到期」的任务，
-- 每次触发先由 AI 据这些参数创作歌词与风格描述，再传给音乐生成（随机种子保证多样）；
-- 生成记录归属任务创建者（user_id）。时长：任务设了用任务的，否则用 AI 推荐时长。
-- 管理端音乐生成页「自动生成」抽屉维护。
-- 新建表用 IF NOT EXISTS，可重复执行；新建数据库由 init.sql / init-local.sql 覆盖。

CREATE TABLE IF NOT EXISTS ai_music_auto_gen_task (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    user_id BIGINT NOT NULL COMMENT '创建者用户 ID（自动生成的记录归属该用户）',
    name VARCHAR(128) NOT NULL DEFAULT '' COMMENT '任务名称（可选，列表展示用）',
    chat_model_id BIGINT NULL COMMENT 'AI 聊天模型 ID（一键生成创作歌词/描述用），NULL 用系统默认模型',
    theme VARCHAR(128) NULL COMMENT '歌曲主题（AI 创作输入，可空）',
    mood VARCHAR(128) NULL COMMENT '歌曲情绪（AI 创作输入，可空）',
    style VARCHAR(128) NOT NULL DEFAULT '' COMMENT '音乐风格（AI 创作输入，也随生成保存进记录）',
    instrument VARCHAR(512) NULL COMMENT '主导乐器（可多选，用「、」连接，AI 创作输入，可空）',
    prompt VARCHAR(2000) NULL COMMENT '音乐风格描述（可选补充细节，AI 创作输入，可空）',
    duration_sec INT NULL COMMENT '时长（秒），NULL 用 AI 推荐时长',
    language VARCHAR(16) NULL COMMENT '歌词语言代码，NULL 按所选模型默认',
    protocol_id BIGINT NULL COMMENT '协议档案 ID，NULL 使用默认协议',
    interval_min INT NOT NULL DEFAULT 60 COMMENT '生成间隔（分钟）：距上次触发达到该间隔即再次触发',
    enabled TINYINT(1) NOT NULL DEFAULT 1 COMMENT '是否启用：1=启用（周期性自动生成），0=停用',
    last_run_time DATETIME NULL COMMENT '上次触发时间（NULL 表示尚未触发，到期即触发）',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_ai_music_auto_gen_task_enabled (enabled, last_run_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='音乐自动生成任务（定时版 AI 一键生成）';