-- 删除模型名称快照列 model_name：记录只存模型档案 ID（model_id），模型名一律实时解析档案名称显示；
-- 档案删除或历史记录无 ID 时模型列显示空（前端占位符），不再保留名称快照。

ALTER TABLE ai_music_generation
    DROP COLUMN model_name;
