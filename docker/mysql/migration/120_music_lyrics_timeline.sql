-- 歌词时间轴对齐列：保存 whisperX 对齐结果（行级 + 词级时间戳 JSON）。
-- 结构：{"language":"zh","duration":183.4,"lines":[{"text","section","matched","start","end","words":[{"text","start","end"}]}]}。
-- matched=true 表示该行时间来自匹配到的转写段（真实演唱时刻），false 表示按字符权重插值。
-- NULL 表示未对齐；播放器优先用该时间轴精确同步，缺失时退回按字符权重估算。歌词被编辑后清空（旧时间轴不再匹配）。

ALTER TABLE ai_music_generation
    ADD COLUMN lyrics_timeline LONGTEXT NULL COMMENT 'whisperX 对齐的歌词时间轴 JSON（行级/词级时间戳）；NULL 表示未对齐' AFTER lyrics;