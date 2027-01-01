-- 自动生成任务歌词模式列：预置歌词的处理方式（仅填写了预置歌词时生效）——
-- ARRANGE=歌词文字保持不变，AI 仅改编排（段落结构/行序/重复/断句）；
-- REWRITE=歌词文字作参考，AI 生成新内容并编排。
-- 默认 ARRANGE（存量任务保持「文字不变」口径）。

ALTER TABLE ai_music_auto_gen_task
    ADD COLUMN lyrics_mode VARCHAR(16) NOT NULL DEFAULT 'ARRANGE' COMMENT '歌词模式（预置歌词时生效）：ARRANGE=文字不变、AI 仅改编排；REWRITE=文字作参考、AI 生成新内容并编排' AFTER lyrics;