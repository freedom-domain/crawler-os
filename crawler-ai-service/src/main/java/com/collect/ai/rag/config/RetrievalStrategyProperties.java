package com.collect.ai.rag.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 检索决策层可调参数（YAML：app.ai.retrieval.*）。
 * 与 ai_rag_config 中的模型/topK 配置互补：后者决定“用什么模型、返回几条”，
 * 这里决定“这一问走哪几路召回、召回池多大、多相关性算相关”。
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.ai.retrieval")
public class RetrievalStrategyProperties {

    /** 决策层总开关。false 时退回固定策略：向量 + 语义改写 + 全文，权重全 1，召回池不放大 */
    private boolean enabled = true;

    /** 结构化/精确召回：按引号短语、编号、版本号、代码标识等高精信号做 phrase + filter 召回 */
    private boolean structuredRecall = true;

    /** 关键词（IK/BM25）召回开关 */
    private boolean keywordRecall = true;

    /** 语义改写多路向量召回开关（EXACT 意图下由决策层自动关闭） */
    private boolean semanticRewrite = true;

    /** 寒暄与元问题（你好、你是谁）跳过检索，直接按对话上下文作答 */
    private boolean chitchatSkipRetrieval = true;

    /** 相关性门控：低于阈值的结果不进入最终上下文，全部被过滤时返回“未检索到相关记录” */
    private boolean relevanceGate = true;

    /** 有重排时的重排分下限（cross-encoder 归一化分 0~1）；<=0 关闭该项 */
    private double rerankMinScore = 0.15;

    /** 无重排时的向量 cosine 下限；<=0 关闭该项 */
    private double denseMinScore = 0.20;

    /** 动态召回池下限：意图放大时不低于该值 */
    private int recallPoolMin = 8;

    /** 动态召回池上限：与接口层 recallTopK 上限一致，防止放大召回开销 */
    private int recallPoolMax = 20;

    /** 列举/汇总类问题的单文档 chunk 下限（抬升配置值，0=不干预） */
    private int aggregateChunksPerDocument = 2;

    /** 最终上下文字符预算；<=0 时按聊天模型上下文窗口估算 */
    private int maxContextChars = 0;

    /** 上下文字符预算下限，保证至少能放下一条完整分块 */
    private int minContextChars = 2500;

    /** 向量召回查询模式：auto=优先 ES 原生 knn，索引向量字段未启用 knn 索引时自动回退 script_score；knn=始终 knn；script=始终 script_score 暴力扫描 */
    private String vectorSearchMode = "auto";
}
