package com.collect.ai.rag.retrieval;

/**
 * Query 意图分类。意图决定召回策略（走哪几路、各路权重）、动态 TopK（召回池大小）
 * 与相关性阈值松紧，由 {@link QueryPlanner} 基于词面信号判定，不调用大模型，保证可单测且零额外时延。
 */
public enum QueryIntent {

    /** 寒暄、能力询问等与知识库无关的问题：默认跳过检索，直接由聊天模型作答 */
    CHITCHAT("chitchat", "寒暄/元问题"),

    /** 带引号短语、编号、版本号、URL、代码标识符的精确查找：结构化与关键词召回优先 */
    EXACT_LOOKUP("exact_lookup", "精确实体/编号查找"),

    /** 列举、对比、汇总类问题：放大召回池并放宽单文档 chunk 上限 */
    AGGREGATE("aggregate", "列举/对比/汇总"),

    /** 概念释义、原理、原因类问题：语义改写与向量召回优先 */
    CONCEPT("concept", "释义/原理/原因"),

    /** 其他常规知识问答：向量 + 关键词混合召回 */
    GENERAL("general", "通用知识问答");

    private final String code;
    private final String label;

    QueryIntent(String code, String label) {
        this.code = code;
        this.label = label;
    }

    /** 与前端齿轮「召回意图」交换的稳定编码 */
    public String getCode() {
        return code;
    }

    public String getLabel() {
        return label;
    }

    /** 解析请求级意图覆盖，未知编码返回 null（按自动识别处理） */
    public static QueryIntent fromCode(String value) {
        if (value == null) return null;
        String normalized = value.trim().toLowerCase(java.util.Locale.ROOT);
        for (QueryIntent intent : values()) {
            if (intent.code.equals(normalized)) return intent;
        }
        return null;
    }
}
