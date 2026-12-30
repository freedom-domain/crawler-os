-- 音乐生成记录新增生成方式列：区分手动生成与自动生成任务产出。
-- MANUAL=手动生成（生成表单/再次生成），TASK=自动生成任务（定时触发/立即运行）；
-- 存量记录中已被任务运行记录（ai_music_auto_gen_task_run.generation_id）引用的回填为 TASK。

ALTER TABLE ai_music_generation
    ADD COLUMN gen_source VARCHAR(16) NOT NULL DEFAULT 'MANUAL' COMMENT '生成方式：MANUAL=手动生成，TASK=自动生成任务' AFTER status;

UPDATE ai_music_generation g
JOIN ai_music_auto_gen_task_run r ON r.generation_id = g.id
SET g.gen_source = 'TASK';
