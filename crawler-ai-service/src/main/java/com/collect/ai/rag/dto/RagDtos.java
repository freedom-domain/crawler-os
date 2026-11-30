package com.collect.ai.rag.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.util.List;
import java.util.Map;

public final class RagDtos {

    private RagDtos() {
    }

    @Data
    public static class QueryRequest {
        private String question;
        private Integer topK;
        private Integer recallTopK;
        private Integer maxChunksPerDocument;
        /**
         * 检索决策层开关：null=跟随服务端配置（app.ai.retrieval.enabled），
         * true=启用意图识别与动态 TopK，false=本次退回固定混合召回
         */
        private Boolean strategyAuto;
        /**
         * 召回意图覆盖：null=由决策层按词面信号识别；取值 chitchat / exact_lookup /
         * aggregate / concept / general。指定后按该意图选通道、权重与召回池，并视为本次启用决策层。
         */
        private String retrievalIntent;
        /**
         * 召回通道覆盖：null=由决策层按意图选择；否则按列表启用，
         * 取值 vector / semantic / keyword / structured。vector 始终启用作为兜底召回。
         */
        private List<String> recallRoutes;
        /**
         * 相关性门控阈值覆盖：null=跟随服务端配置（已重排用重排分、否则用向量 cosine），
         * &lt;=0 关闭本次门控；聊天窗齿轮可直接指定 0.05/0.10/0.15/0.20/0.30
         */
        private Double relevanceThreshold;
        private Long spiderId;
        private String spiderGroup;
        private Long knowledgeBaseId;
        private List<Long> knowledgeBaseIds;
        private Long chatModelId;
        /** 智能体（或其角色）生效的系统提示词，为空时使用默认提示词 */
        private String systemPrompt;
    }

    @Data
    public static class ChatHistoryMessage {
        private String role;
        private String content;
    }

    @Data
    public static class SyncResult {
        private long sourceDocuments;
        /** 内容变更被重新向量化的文档数（增量同步） */
        private long updatedDocuments;
        private long chunks;
        private long vectorDocuments;
    }

    @Data
    public static class SyncTaskResponse {
        private String taskId;
        private Long knowledgeBaseId;
        /** 任务模式：FULL=全量重建，INCREMENTAL=增量同步（新文档 + 内容变更文档） */
        private String mode;
        private String status;
        private String message;
        private SyncResult result;
        private Long createdAt;
        private Long startedAt;
        private Long completedAt;
    }

    @Data
    public static class DocumentVectorizationResult {
        private String documentId;
        private long chunks;
    }

    @Data
    public static class SourceReference {
        private String id;
        private String chunkId;
        @JsonSerialize(using = ToStringSerializer.class)
        private Long knowledgeBaseId;
        private String title;
        /** 分块所在章节标题（Markdown 标题层级拼接，可为空） */
        private String heading;
        private String url;
        private String spiderName;
        private String sourceType;
        private double score;
        /** 向量召回的 cosine 相似度（未命中向量路为 null），用于相关性门控与前端展示 */
        private Double denseScore;
        /** 重排（cross-encoder）相关性分（未重排为 null） */
        private Double rerankScore;
        /** 命中该分块的召回通道：vector / semantic / keyword / structured */
        private List<String> recallRoutes;
        private String snippet;
    }

    @Data
    public static class QueryResponse {
        private String answer;
        private List<SourceReference> sources;
        private String model;
        private String vectorIndex;
        private String vectorField;
        private Long waitDurationMs;
        private Long thinkingDurationMs;
        private Long generationDurationMs;
        /** 本次检索的决策与融合轨迹（意图、召回通道、动态 TopK、相关性门控结果） */
        private RetrievalTrace retrieval;
    }

    @Data
    public static class RetrievalTrace {
        /** 识别到的意图枚举名：CHITCHAT / EXACT_LOOKUP / AGGREGATE / CONCEPT / GENERAL */
        private String intent;
        private String intentLabel;
        /** 决策依据（人类可读） */
        private String reason;
        /** 实际参与的召回通道 */
        private List<String> routes;
        /** 各通道 RRF 权重 */
        private Map<String, Double> weights;
        /** 语义改写产生的检索变体 */
        private List<String> semanticQueries;
        /** 决策层实际使用的单路召回池大小 */
        private Integer recallPoolSize;
        /** 生效的单文档 chunk 上限 */
        private Integer maxChunksPerDocument;
        /** 融合后的候选数 */
        private Integer candidateCount;
        /** 相关性门控丢弃的候选数 */
        private Integer droppedByThreshold;
        /** 生效的相关性阈值（重排分或 cosine），未启用为 null */
        private Double relevanceThreshold;
        /** 是否执行了重排 */
        private Boolean reranked;
        /** 最终进入上下文的分块数与字符数 */
        private Integer contextChunks;
        private Integer contextChars;
        /** 上下文字符预算 */
        private Integer contextCharBudget;
    }
}
