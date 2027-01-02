-- 音乐自动生成任务接口协议支持多选项（多个协议 ID 用「、」连接，与主题/情绪/风格/AI 模型字段同约定；
-- 触发时从所选随机挑一个；「__random__」= 从全部协议随机；NULL=默认协议）：
-- protocol_id BIGINT → VARCHAR(512)（协议 ID 以字符串存储，存量数值由 MySQL 自动转换）。

ALTER TABLE ai_music_auto_gen_task
    MODIFY COLUMN protocol_id VARCHAR(512) NULL COMMENT '协议档案 ID（可多选「、」连接，触发时从所选随机挑一个；__random__=全部协议随机；NULL=默认协议）';
