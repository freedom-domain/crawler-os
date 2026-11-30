package com.collect.ai.rag.retrieval;

import com.collect.ai.rag.config.RetrievalStrategyProperties;

import java.util.EnumSet;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 检索决策结果：这一问走哪几路召回、每路 RRF 权重、召回池多大、单文档 chunk 下限。
 * 由 {@link QueryPlanner} 产出，RagService 按此执行，并把意图与生效参数回传到响应的检索轨迹中。
 *
 * @param intent            识别到的意图
 * @param skipRetrieval     是否完全跳过检索（寒暄/元问题）
 * @param routes            参与融合的召回通道
 * @param weights           各通道在加权 RRF 中的权重
 * @param recallPoolPercent 召回池放大系数（100=沿用配置值），受 recallPoolMin/Max 夹逼
 * @param chunksPerDocumentFloor 单文档 chunk 下限（0=不干预），仅列举类问题抬升
 * @param phrases           需要在结构化召回中做短语精确匹配的引号短语
 * @param identifiers       需要在结构化召回中做精确匹配的编号/URL/标识符
 * @param reason            决策依据（人类可读，用于日志与前端诊断）
 */
public record RetrievalPlan(
        QueryIntent intent,
        boolean skipRetrieval,
        EnumSet<RecallRoute> routes,
        Map<RecallRoute, Double> weights,
        int recallPoolPercent,
        int chunksPerDocumentFloor,
        List<String> phrases,
        List<String> identifiers,
        String reason) {

    public boolean uses(RecallRoute route) {
        return routes.contains(route);
    }

    /**
     * 按请求指定的通道裁剪本次决策：vector 始终保留（没有向量路就无从做语义召回），
     * 其余通道只保留请求允许的。{@code allowed} 为 null 表示不裁剪。
     * 返回新决策，reason 追加裁剪说明便于前端与日志核对。
     */
    public RetrievalPlan restrictRoutes(Collection<RecallRoute> allowed) {
        if (allowed == null || skipRetrieval) return this;
        EnumSet<RecallRoute> restricted = EnumSet.noneOf(RecallRoute.class);
        restricted.add(RecallRoute.VECTOR);
        routes.stream().filter(allowed::contains).forEach(restricted::add);
        if (restricted.equals(routes)) return this;
        return new RetrievalPlan(intent, false, restricted, weights, recallPoolPercent,
                chunksPerDocumentFloor, phrases, identifiers,
                reason + "；按请求指定通道 " + restricted.stream().map(RecallRoute::getCode).toList());
    }

    public double weightOf(RecallRoute route) {
        return weights.getOrDefault(route, 1.0);
    }

    /**
     * 动态 TopK：在配置/请求指定的召回池基础上按意图放大，并保证不小于返回条数与召回池下限，
     * 上限固定为 recallPoolMax（与接口层 recallTopK 上限一致），避免放大召回开销。
     */
    public int resolveRecallPool(int configuredPool, int returnTopK, RetrievalStrategyProperties properties) {
        int scaled = (int) Math.round(configuredPool * recallPoolPercent / 100.0);
        int pool = Math.max(scaled, Math.max(configuredPool, returnTopK));
        if (intent == QueryIntent.AGGREGATE) {
            pool = Math.max(pool, properties.getRecallPoolMin());
        }
        return Math.min(Math.max(pool, 1), Math.max(properties.getRecallPoolMax(), 1));
    }
}
