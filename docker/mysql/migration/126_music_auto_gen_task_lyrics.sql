-- 自动生成任务歌词列：任务可预置歌词内容；触发时歌词生成与单独歌词生成同逻辑
-- （有内容 → AI 仅改编编排、文字不变；空 → AI 创作新歌词）。

ALTER TABLE ai_music_auto_gen_task
    ADD COLUMN lyrics LONGTEXT NULL COMMENT '任务预置歌词内容（空=触发时由 AI 创作）' AFTER prompt;
