package com.collect.ai.rag.dto;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

public final class AiChatDtos {

    private AiChatDtos() {
    }

    @Data
    public static class ConversationResponse {
        private Long id;
        @com.fasterxml.jackson.databind.annotation.JsonSerialize(
                using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class)
        private Long assistantId;
        private String title;
        private LocalDateTime createdAt;
        private LocalDateTime updatedAt;
    }

    @Data
    public static class SendMessageRequest {
        private String question;
        private Integer topK;
        private Integer recallTopK;
        private Integer maxChunksPerDocument;
        /** 检索决策层开关覆盖：null=跟随服务端配置 */
        private Boolean strategyAuto;
        /** 召回意图覆盖：null=按问题自动识别；chitchat/exact_lookup/aggregate/concept/general */
        private String retrievalIntent;
        /** 召回通道覆盖：null=由决策层按意图选择 */
        private List<String> recallRoutes;
        /** 相关性阈值覆盖：null=跟随服务端配置，0=不过滤 */
        private Double relevanceThreshold;
        private Long chatModelId;
    }

    @Data
    public static class SuggestionRequest {
        private Long assistantId;
        private Long chatModelId;
    }

    @Data
    public static class RenameConversationRequest {
        private String title;
    }

    @Data
    public static class ContextWindowResponse {
        private int contextLength;
    }

    @Data
    public static class MessageResponse {
        private Long id;
        private String role;
        private String content;
        private String reasoningContent;
        private Long durationMs;
        private Long waitDurationMs;
        private Long thinkingDurationMs;
        private Long generationDurationMs;
        private String status;
        private List<RagDtos.SourceReference> sources;
        /** 本次回答的检索决策与融合轨迹（历史消息可为 null，表示升级前的记录） */
        private RagDtos.RetrievalTrace retrieval;
        private LocalDateTime createdAt;
    }
}
