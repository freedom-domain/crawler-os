-- 音乐生成记录模型 ID 列：新记录存模型档案 ID（ai_music_protocol.id），列表/详情实时解析档案名称显示
-- （档案改名后显示跟随）；model_name 列保留为生成时快照，档案删除等 ID 解析不到时回退显示。
-- 历史记录 model_id 为 NULL，显示回退 model_name，无需回填。

ALTER TABLE ai_music_generation
    ADD COLUMN model_id BIGINT NULL COMMENT '音乐生成模型档案 ID（ai_music_protocol.id）' AFTER model_name;
