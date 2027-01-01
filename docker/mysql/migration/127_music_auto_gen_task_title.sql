-- 自动生成任务歌曲标题列：填写后触发时直接作为歌曲标题（不再 AI 生成名称）；
-- 空则 AI 按主题/情绪/风格创作名称。与任务名称（列表展示用）相互独立。

ALTER TABLE ai_music_auto_gen_task
    ADD COLUMN title VARCHAR(128) NULL COMMENT '歌曲标题（空=AI 生成）' AFTER name;
