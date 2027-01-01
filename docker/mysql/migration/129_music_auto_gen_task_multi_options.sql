-- 音乐自动生成任务主题/情绪/风格支持多选项（多个选项用「、」连接，与乐器字段同约定；
-- 触发时从所选选项随机挑一个传给 AI；「__random__」哨兵仍为从完整选项池随机）：
-- 列宽 128 → 512（与 instrument 一致，多选连接后的值可能超过 128）。

ALTER TABLE ai_music_auto_gen_task
    MODIFY COLUMN theme VARCHAR(512) NULL COMMENT '歌曲主题（AI 创作输入，可多选「、」连接，__random__=选项池随机，可空）',
    MODIFY COLUMN mood VARCHAR(512) NULL COMMENT '歌曲情绪（AI 创作输入，可多选「、」连接，__random__=选项池随机，可空）',
    MODIFY COLUMN style VARCHAR(512) NOT NULL DEFAULT '' COMMENT '音乐风格（AI 创作输入，可多选「、」连接，__random__=选项池随机，也随生成保存进记录）';
