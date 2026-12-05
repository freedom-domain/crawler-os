package com.collect.ai.rag.retrieval;

import com.collect.ai.rag.config.RetrievalStrategyProperties;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 检索决策层（QueryPlanner）单元测试：意图识别、召回通道选择、动态 TopK、
 * 结构化精确召回信号提取，以及关闭动态策略后的固定混合召回回退。
 */
class QueryPlannerTest {

    private final RetrievalStrategyProperties properties = new RetrievalStrategyProperties();

    @Test
    void extractsQuotedPhrasesAndIdentifiers() {
        QuerySignals signals = QueryPlanner.analyze(
                "请查一下 “spider_content” 索引里 crawler-ai-service 的 v1.2.3 配置");
        assertEquals(List.of("spider_content"), signals.quotedPhrases());
        assertTrue(signals.identifiers().contains("crawler-ai-service"));
        assertTrue(signals.identifiers().contains("v1.2.3"));
        assertTrue(signals.hasExactSignals());
    }

    @Test
    void chitchatSkipsRetrieval() {
        RetrievalPlan plan = QueryPlanner.plan("你好", properties);
        assertEquals(QueryIntent.CHITCHAT, plan.intent());
        assertTrue(plan.skipRetrieval());
        assertTrue(plan.routes().isEmpty());

        assertTrue(QueryPlanner.plan("你是谁？", properties).skipRetrieval());
    }

    @Test
    void politePrefixWithRealQuestionIsNotChitchat() {
        RetrievalPlan plan = QueryPlanner.plan("你好，crawler-ai-service 的端口是多少", properties);
        assertFalse(plan.skipRetrieval());
        assertEquals(QueryIntent.EXACT_LOOKUP, plan.intent());
    }

    @Test
    void exactSignalsEnableStructuredRouteAndDisableSemanticRewrite() {
        RetrievalPlan plan = QueryPlanner.plan("“user_id” 字段在哪张表", properties);
        assertEquals(QueryIntent.EXACT_LOOKUP, plan.intent());
        assertTrue(plan.uses(RecallRoute.STRUCTURED));
        assertFalse(plan.uses(RecallRoute.SEMANTIC), "精确实体查询不做语义改写，避免改写吞掉编号");
        assertTrue(plan.weightOf(RecallRoute.STRUCTURED) >= 1.8);
        assertEquals(List.of("user_id"), plan.phrases());
    }

    @Test
    void aggregateIntentEnlargesRecallPoolAndChunkFloor() {
        RetrievalPlan plan = QueryPlanner.plan("有哪些爬虫分组，分别负责什么", properties);
        assertEquals(QueryIntent.AGGREGATE, plan.intent());
        assertTrue(plan.uses(RecallRoute.SEMANTIC));
        assertEquals(200, plan.recallPoolPercent());
        assertEquals(2, plan.chunksPerDocumentFloor());
        assertEquals(10, plan.resolveRecallPool(5, 3, properties));
        // 不超过 recallPoolMax，也不低于返回条数
        assertEquals(properties.getRecallPoolMax(), plan.resolveRecallPool(20, 20, properties));
        assertEquals(8, plan.resolveRecallPool(3, 8, properties));
    }

    @Test
    void conceptIntentPrefersVectorAndSemanticRewrite() {
        RetrievalPlan plan = QueryPlanner.plan("RRF 融合排序的原理是什么", properties);
        assertEquals(QueryIntent.CONCEPT, plan.intent());
        assertTrue(plan.uses(RecallRoute.SEMANTIC));
        assertFalse(plan.uses(RecallRoute.STRUCTURED), "无精确信号时不走结构化召回");
        assertTrue(plan.weightOf(RecallRoute.VECTOR) > plan.weightOf(RecallRoute.KEYWORD));
    }

    @Test
    void generalIntentKeepsHybridRecall() {
        RetrievalPlan plan = QueryPlanner.plan("知识库里文档的更新周期是多久", properties);
        assertEquals(QueryIntent.GENERAL, plan.intent());
        assertTrue(plan.uses(RecallRoute.VECTOR));
        assertTrue(plan.uses(RecallRoute.KEYWORD));
        assertTrue(plan.uses(RecallRoute.SEMANTIC));
    }

    @Test
    void enumerationWithExactSignalKeepsEnumerationPoolAndStructuredRoute() {
        RetrievalPlan plan = QueryPlanner.plan("v2.3.1 版本修复了哪些已知问题", properties);
        assertEquals(QueryIntent.AGGREGATE, plan.intent());
        assertTrue(plan.uses(RecallRoute.STRUCTURED));
        assertEquals(200, plan.recallPoolPercent());
    }

    @Test
    void fixedStrategyWhenDynamicDisabled() {
        RetrievalPlan plan = QueryPlanner.plan("有哪些爬虫分组，分别负责什么", properties, false);
        assertEquals(QueryIntent.GENERAL, plan.intent());
        assertEquals(100, plan.recallPoolPercent());
        assertEquals(0, plan.chunksPerDocumentFloor());
        assertTrue(plan.uses(RecallRoute.VECTOR));
        assertTrue(plan.uses(RecallRoute.KEYWORD));
        assertTrue(plan.uses(RecallRoute.SEMANTIC));

        RetrievalPlan chitchat = QueryPlanner.plan("你好", properties, false);
        assertFalse(chitchat.skipRetrieval(), "关闭动态策略后寒暄问题仍走固定检索");
    }

    @Test
    void fixedStrategyWhenPlannerDisabled() {
        properties.setEnabled(false);
        RetrievalPlan plan = QueryPlanner.plan("有哪些爬虫分组，分别负责什么", properties);
        assertEquals(100, plan.recallPoolPercent());
        plan.routes().forEach(route -> assertEquals(1.0, plan.weightOf(route), 1e-9));
    }

    @Test
    void requestRouteSelectionRestrictsChannels() {
        RetrievalPlan auto = QueryPlanner.plan("知识库里文档的更新周期是多久", properties);
        assertTrue(auto.uses(RecallRoute.KEYWORD));

        RetrievalPlan vectorOnly = auto.restrictRoutes(
                RecallRoute.parseRoutes(List.of("vector", "unknown-channel")));
        assertTrue(vectorOnly.uses(RecallRoute.VECTOR), "向量路始终保留作为兜底召回");
        assertFalse(vectorOnly.uses(RecallRoute.KEYWORD));
        assertFalse(vectorOnly.uses(RecallRoute.SEMANTIC));
        assertTrue(vectorOnly.reason().contains("按请求指定通道"));

        // 空列表=只允许向量；null=未指定，不裁剪
        assertTrue(auto.restrictRoutes(RecallRoute.parseRoutes(List.of())).uses(RecallRoute.VECTOR));
        assertEquals(1, auto.restrictRoutes(RecallRoute.parseRoutes(List.of())).routes().size());
        assertSame(auto, auto.restrictRoutes(null));
    }

    @Test
    void requestCanTurnDecisionLayerOnOrOff() {
        // 服务端开启、请求关闭：固定混合召回，不做意图判定
        RetrievalPlan forcedFixed = QueryPlanner.plan("有哪些爬虫分组，分别负责什么", properties, false);
        assertEquals(QueryIntent.GENERAL, forcedFixed.intent());
        assertTrue(forcedFixed.reason().contains("本次请求关闭检索决策层"));

        // 服务端关闭、请求开启：仍按意图决策
        properties.setEnabled(false);
        RetrievalPlan forcedAdaptive = QueryPlanner.plan("有哪些爬虫分组，分别负责什么", properties, true);
        assertEquals(QueryIntent.AGGREGATE, forcedAdaptive.intent());
        assertFalse(forcedAdaptive.reason().contains("固定混合召回"));
    }

    @Test
    void forcedIntentReplacesLexicalDetection() {
        // 问题本身没有列举线索，齿轮指定 AGGREGATE 后按列举策略决策
        RetrievalPlan aggregate = QueryPlanner.plan(
                "知识库里文档的更新周期是多久", properties, true, QueryIntent.AGGREGATE);
        assertEquals(QueryIntent.AGGREGATE, aggregate.intent());
        assertEquals(200, aggregate.recallPoolPercent());
        assertEquals(properties.getAggregateChunksPerDocument(), aggregate.chunksPerDocumentFloor());
        assertTrue(aggregate.reason().startsWith("按请求指定意图 列举/对比/汇总"));

        // 指定 EXACT_LOOKUP：关闭语义改写路、抬升关键词权重
        RetrievalPlan exact = QueryPlanner.plan("讲讲向量检索的原理", properties, true, QueryIntent.EXACT_LOOKUP);
        assertFalse(exact.uses(RecallRoute.SEMANTIC));
        assertEquals(1.4, exact.weightOf(RecallRoute.KEYWORD), 1e-9);
        assertEquals(120, exact.recallPoolPercent());
    }

    @Test
    void forcedIntentImpliesAdaptiveAndChitchatSkipsRetrieval() {
        // 齿轮选了意图但本次选了固定混合：仍按指定意图决策
        RetrievalPlan concept = QueryPlanner.plan("讲讲向量检索的原理", properties, false, QueryIntent.CONCEPT);
        assertEquals(QueryIntent.CONCEPT, concept.intent());
        assertEquals(150, concept.recallPoolPercent());
        assertTrue(concept.uses(RecallRoute.SEMANTIC));

        // 指定寒暄意图时即使服务端未开启“寒暄跳过检索”也跳过
        properties.setChitchatSkipRetrieval(false);
        RetrievalPlan chitchat = QueryPlanner.plan("讲讲向量检索的原理", properties, true, QueryIntent.CHITCHAT);
        assertTrue(chitchat.skipRetrieval());
        assertTrue(chitchat.routes().isEmpty());
        assertFalse(QueryPlanner.plan("讲讲向量检索的原理", properties, true).skipRetrieval());
    }

    @Test
    void intentCodesParseLeniently() {
        assertEquals(QueryIntent.EXACT_LOOKUP, QueryIntent.fromCode("EXACT_LOOKUP"));
        assertEquals(QueryIntent.GENERAL, QueryIntent.fromCode(" general "));
        assertNull(QueryIntent.fromCode("whatever"));
        assertNull(QueryIntent.fromCode(null));
    }

    @Test
    void englishCuesRouteIntentsWithoutModelCalls() {
        assertEquals(QueryIntent.AGGREGATE, QueryPlanner.plan(
                "Please list all the spiders in the system", properties).intent());
        assertEquals(QueryIntent.AGGREGATE, QueryPlanner.plan(
                "What are the differences between spider and worker services", properties).intent());
        assertEquals(QueryIntent.CONCEPT, QueryPlanner.plan(
                "What is the purpose of the search service", properties).intent());
    }

    @Test
    void englishCuesUseWordBoundaries() {
        // playlist 含 "list"，但词边界不匹配，不应误判为列举
        QuerySignals signals = QueryPlanner.analyze("Describe the playlist feature");
        assertFalse(signals.enumerationCue());
        assertTrue(signals.definitionCue(), "describe 是英文释义线索词");
        assertEquals(QueryIntent.CONCEPT,
                QueryPlanner.plan("Describe the playlist feature", properties).intent());
    }
}
