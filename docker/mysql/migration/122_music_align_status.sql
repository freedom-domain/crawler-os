-- 歌词对齐状态列（异步对齐状态机）：
-- align_status：''=从未对齐/已重置，ALIGNING=对齐中，ALIGNED=已对齐（时间轴已落库），FAILED=对齐失败（原因见 align_error）
-- 服务重启时残留的 ALIGNING 记录由 LyricsAlignService 启动清理重置为 FAILED（对齐中断）。
-- 歌词被编辑时状态与时间轴一并重置（旧时间轴不再匹配）。

ALTER TABLE ai_music_generation
    ADD COLUMN align_status VARCHAR(16) NOT NULL DEFAULT '' COMMENT '歌词对齐状态：空=未对齐，ALIGNING=对齐中，ALIGNED=已对齐，FAILED=失败' AFTER lyrics_timeline,
    ADD COLUMN align_error VARCHAR(512) NOT NULL DEFAULT '' COMMENT '歌词对齐失败原因' AFTER align_status;