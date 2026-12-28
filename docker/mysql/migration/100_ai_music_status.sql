-- 音乐生成"生成中"状态：生成时先落库 status=GENERATING 的记录，生成完成后更新为 COMPLETED，
-- 页面刷新后前端可据此从历史中回显未完成任务并轮询结果；
-- audio_bucket/audio_object 在生成完成后才回填，需要允许为空。
ALTER TABLE ai_music_generation
    ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT 'COMPLETED' COMMENT '生成状态: GENERATING=生成中, COMPLETED=已完成' AFTER language,
    MODIFY COLUMN audio_bucket VARCHAR(128) NULL COMMENT '音频对象存储桶（生成中为 NULL）',
    MODIFY COLUMN audio_object VARCHAR(512) NULL COMMENT '音频对象键（生成中为 NULL）';
