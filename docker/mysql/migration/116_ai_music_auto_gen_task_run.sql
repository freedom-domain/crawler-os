-- 音乐自动生成任务运行记录：每次运行（定时触发 SCHEDULED / 立即运行 MANUAL）快照本次的全部参数与结果，
-- 含「随机」选项解析后的实际主题/情绪/风格、AI 创作的名称/描述/歌词/推荐时长、生成种子与生成的音乐记录 ID，
-- 失败时记录原因。任务后续被编辑/删除不影响历史记录。管理端任务列表「运行记录」查看。
-- 新建表用 IF NOT EXISTS，可重复执行；新建数据库由 init.sql / init-local.sql 覆盖。

CREATE TABLE IF NOT EXISTS ai_music_auto_gen_task_run (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    task_id BIGINT NOT NULL COMMENT '自动生成任务 ID',
    user_id BIGINT NOT NULL COMMENT '任务创建者用户 ID',
    trigger_type VARCHAR(16) NOT NULL COMMENT '触发方式：SCHEDULED=定时触发，MANUAL=立即运行',
    status VARCHAR(16) NOT NULL COMMENT '运行结果：SUCCESS=成功，FAILED=失败',
    theme VARCHAR(128) NULL COMMENT '歌曲主题（「随机」已解析为实际值）',
    mood VARCHAR(128) NULL COMMENT '歌曲情绪（「随机」已解析为实际值）',
    style VARCHAR(128) NULL COMMENT '音乐风格（「随机」已解析为实际值）',
    instrument VARCHAR(512) NULL COMMENT '主导乐器（「、」连接）',
    prompt VARCHAR(2000) NULL COMMENT '音乐风格描述（任务输入）',
    chat_model_id BIGINT NULL COMMENT 'AI 聊天模型 ID',
    duration_sec INT NULL COMMENT '任务配置时长（秒），NULL 用 AI 推荐',
    language VARCHAR(16) NULL COMMENT '歌词语言代码',
    protocol_id BIGINT NULL COMMENT '协议档案 ID',
    ai_name VARCHAR(128) NULL COMMENT 'AI 创作的歌曲名称',
    ai_description MEDIUMTEXT NULL COMMENT 'AI 创作的风格描述（作为生成的 prompt）',
    ai_lyrics MEDIUMTEXT NULL COMMENT 'AI 创作的歌词',
    ai_duration_sec INT NULL COMMENT 'AI 推荐时长（秒）',
    seed INT NULL COMMENT '本次生成随机种子',
    generation_id BIGINT NULL COMMENT '生成的音乐记录 ID（成功时，关联 ai_music_generation）',
    error_message VARCHAR(1024) NULL COMMENT '失败原因',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '运行时间',
    PRIMARY KEY (id),
    KEY idx_ai_music_auto_gen_run_task (task_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='音乐自动生成任务运行记录';