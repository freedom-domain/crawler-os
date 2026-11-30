package com.collect.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("ai_chat_message")
public class AiChatMessage {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long conversationId;
    private String role;
    private String content;
    private String reasoningContent;
    private Long durationMs;
    private Long waitDurationMs;
    private Long thinkingDurationMs;
    private Long generationDurationMs;
    private String status;
    private String sourcesJson;
    /** 本次问答的检索决策与融合轨迹 JSON（升级前的历史消息为 NULL） */
    private String retrievalJson;
    private LocalDateTime createdAt;
}
