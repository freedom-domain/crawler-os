-- 聊天回答增加 retrieval_json 字段：保存本次问答的检索决策与融合轨迹
-- （意图、参与召回的通道与 RRF 权重、语义改写变体、实际召回池、相关性阈值与被过滤条数、上下文分块数与预算），
-- 用于在聊天界面回显“这次是怎么召回的”。历史消息保持 NULL，前端按缺失处理。
SET @ai_chat_message_retrieval_column_sql = IF(
    (SELECT COUNT(*) FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'ai_chat_message'
       AND column_name = 'retrieval_json') = 0,
    'ALTER TABLE ai_chat_message ADD COLUMN retrieval_json LONGTEXT NULL AFTER sources_json',
    'SELECT 1'
);
PREPARE ai_chat_message_retrieval_stmt
    FROM @ai_chat_message_retrieval_column_sql;
EXECUTE ai_chat_message_retrieval_stmt;
DEALLOCATE PREPARE ai_chat_message_retrieval_stmt;
