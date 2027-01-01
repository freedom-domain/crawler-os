-- 音乐生成记录新增收藏标记列：收藏的曲目禁止删除（单条/批量删除均拦截，需先取消收藏）；
-- 收藏为记录级全局标记（非按用户），默认 0=未收藏，存量记录不受影响。

ALTER TABLE ai_music_generation
    ADD COLUMN is_favorite TINYINT NOT NULL DEFAULT 0 COMMENT '收藏标记：1=已收藏（禁止删除），0=未收藏' AFTER gen_source;
