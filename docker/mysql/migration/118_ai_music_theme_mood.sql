-- 音乐生成记录新增主题与情绪列：继承生成配置（一键生成选定）或自动生成任务选择（「随机」已解析为实际值）的主题/情绪，
-- 随生成保存，便于列表与曲目详情展示歌曲创作背景。

ALTER TABLE ai_music_generation
    ADD COLUMN theme VARCHAR(128) NOT NULL DEFAULT '' COMMENT '歌曲主题（生成配置/自动生成任务选定，空字符串表示未选择）' AFTER style,
    ADD COLUMN mood VARCHAR(128) NOT NULL DEFAULT '' COMMENT '歌曲情绪（生成配置/自动生成任务选定，空字符串表示未选择）' AFTER theme;
