package com.collect.ai.rag.service;

import com.collect.ai.rag.config.RagProperties;
import com.collect.ai.rag.config.RetrievalStrategyProperties;
import com.collect.ai.rag.dto.RagDtos;
import com.collect.ai.rag.retrieval.RecallRoute;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 融合与重排之后的两阶段单元测试：
 * 加权 RRF（意图权重、跨路证据合并）、相关性门控（重排分 / cosine / 精确召回豁免）、
 * 上下文字符预算（按上下文窗口估算、按预算裁剪）。
 */
class RagRelevanceAndContextTest {

    private static RagDtos.SourceReference ref(String docId, String chunkId, String route, Double dense) {
        RagDtos.SourceReference ref = new RagDtos.SourceReference();
        ref.setId(docId);
        ref.setChunkId(chunkId);
        ref.setTitle(docId + " 标题");
        ref.setSnippet(docId + "-" + chunkId);
        ref.setRecallRoutes(new ArrayList<>(List.of(route)));
        ref.setDenseScore(dense);
        return ref;
    }

    @Test
    void routeWeightChangesFusionOrder() {
        // 等权时 a、b 排名并列（各在第 1、2 名）；关键词路权重抬升后 keyword 首位的 b 反超
        RagDtos.SourceReference a = ref("a", "a1", RecallRoute.VECTOR.getCode(), 0.6);
        RagDtos.SourceReference b = ref("b", "b1", RecallRoute.KEYWORD.getCode(), null);
        List<List<RagDtos.SourceReference>> lists = List.of(List.of(a, b), List.of(b, a));

        List<RagDtos.SourceReference> equal = RagService.fuseRrfCandidates(lists, List.of(1.0, 1.0), 1);
        List<RagDtos.SourceReference> weighted =
                RagService.fuseRrfCandidates(lists, List.of(0.5, 2.0), 1);

        assertEquals(a.getChunkId(), equal.get(0).getChunkId());
        assertEquals(b.getChunkId(), weighted.get(0).getChunkId(), "关键词路权重更高时其首位文档应排名更高");
    }

    @Test
    void sameChunkAcrossRoutesMergesEvidence() {
        RagDtos.SourceReference keywordHit = ref("a", "a1", RecallRoute.KEYWORD.getCode(), null);
        RagDtos.SourceReference vectorHit = ref("a", "a1", RecallRoute.VECTOR.getCode(), 0.62);
        List<RagDtos.SourceReference> fused = RagService.fuseRrfCandidates(
                List.of(List.of(keywordHit), List.of(vectorHit)), List.of(1.0, 1.1), 1);

        assertEquals(1, fused.size());
        assertEquals(0.62, fused.get(0).getDenseScore(), 1e-9, "跨路命中应合并向量相似度证据");
        assertTrue(fused.get(0).getRecallRoutes().contains(RecallRoute.KEYWORD.getCode()));
        assertTrue(fused.get(0).getRecallRoutes().contains(RecallRoute.VECTOR.getCode()));
    }

    @Test
    void relevanceGateUsesRerankScoreWhenReranked() {
        RagDtos.SourceReference strong = ref("a", "a1", RecallRoute.VECTOR.getCode(), 0.9);
        RagDtos.SourceReference weak = ref("b", "b1", RecallRoute.KEYWORD.getCode(), 0.9);
        strong.setRerankScore(0.71);
        weak.setRerankScore(0.03);

        List<RagDtos.SourceReference> kept = RagService.applyRelevanceGate(
                List.of(strong, weak), Map.of(), true, new RetrievalStrategyProperties());

        assertEquals(List.of("a"), kept.stream().map(RagDtos.SourceReference::getId).toList());
    }

    @Test
    void relevanceGateUsesDenseScoreAndExemptsStructuredHits() {
        RagDtos.SourceReference weakVector = ref("a", "a1", RecallRoute.VECTOR.getCode(), 0.11);
        RagDtos.SourceReference goodVector = ref("b", "b1", RecallRoute.VECTOR.getCode(), 0.55);
        RagDtos.SourceReference structuredOnly = ref("c", "c1", RecallRoute.STRUCTURED.getCode(), null);
        // 关键词命中但自身无 cosine：用同文档最佳 cosine 兜底
        RagDtos.SourceReference keywordOnly = ref("d", "d1", RecallRoute.KEYWORD.getCode(), null);
        // 向量路完全没召回过该文档：没有反证，保留（关键词独立命中）
        RagDtos.SourceReference keywordWithoutVectorEvidence =
                ref("e", "e1", RecallRoute.KEYWORD.getCode(), null);

        List<RagDtos.SourceReference> kept = RagService.applyRelevanceGate(
                List.of(weakVector, goodVector, structuredOnly, keywordOnly, keywordWithoutVectorEvidence),
                Map.of("d", 0.42), false, new RetrievalStrategyProperties());

        assertEquals(List.of("b", "c", "d", "e"), kept.stream().map(RagDtos.SourceReference::getId).toList());
    }

    @Test
    void relevanceGateDisabledReturnsEverything() {
        RetrievalStrategyProperties properties = new RetrievalStrategyProperties();
        properties.setDenseMinScore(0.0);
        RagDtos.SourceReference weak = ref("a", "a1", RecallRoute.VECTOR.getCode(), 0.01);
        assertEquals(1, RagService.applyRelevanceGate(List.of(weak), Map.of(), false, properties).size());

        properties.setDenseMinScore(0.5);
        properties.setRelevanceGate(false);
        assertEquals(1, RagService.applyRelevanceGate(List.of(weak), Map.of(), false, properties).size());
    }

    @Test
    void chatWindowThresholdOverridesServerThreshold() {
        RagDtos.SourceReference medium = ref("a", "a1", RecallRoute.VECTOR.getCode(), 0.55);
        RagDtos.SourceReference weak = ref("b", "b1", RecallRoute.VECTOR.getCode(), 0.11);
        List<RagDtos.SourceReference> candidates = List.of(medium, weak);
        RetrievalStrategyProperties properties = new RetrievalStrategyProperties();

        // 齿轮选“不过滤”（0）：本次不做门控
        assertEquals(2, RagService.applyRelevanceGate(
                candidates, Map.of(), false, properties, 0.0).size());
        // 齿轮选更严格的 0.6：连服务端能通过的 0.55 也被过滤
        assertEquals(List.of(), RagService.applyRelevanceGate(
                candidates, Map.of(), false, properties, 0.6).stream()
                .map(RagDtos.SourceReference::getId).toList());
        // 服务端关闭门控时，请求指定阈值仍然生效
        properties.setRelevanceGate(false);
        assertEquals(List.of("a"), RagService.applyRelevanceGate(
                candidates, Map.of(), false, properties, 0.3).stream()
                .map(RagDtos.SourceReference::getId).toList());
        // 未指定时按是否重排取服务端阈值
        assertEquals(0.15, RagService.resolveRelevanceThreshold(null, true, properties), 1e-9);
        assertEquals(0.3, RagService.resolveRelevanceThreshold(0.3, true, properties), 1e-9);
    }

    @Test
    void contextBudgetRespectsExplicitCapAndModelWindow() {
        RetrievalStrategyProperties properties = new RetrievalStrategyProperties();
        RagProperties.Rag rag = new RagProperties.Rag();
        rag.setContextLength(8192);

        properties.setMaxContextChars(5000);
        assertEquals(5000, RagService.contextBudgetChars(rag, List.of(), properties));

        properties.setMaxContextChars(0);
        int withoutHistory = RagService.contextBudgetChars(rag, List.of(), properties);
        RagDtos.ChatHistoryMessage longHistory = new RagDtos.ChatHistoryMessage();
        longHistory.setRole("user");
        longHistory.setContent("很".repeat(4000));
        int withHistory = RagService.contextBudgetChars(rag, List.of(longHistory), properties);
        assertTrue(withHistory < withoutHistory, "长对话历史应压缩上下文预算");
        assertTrue(withHistory >= properties.getMinContextChars(), "预算不得低于下限");
    }

    @Test
    void fitContextBudgetDropsLowestRankedChunksLast() {
        List<RagDtos.SourceReference> ranked = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            RagDtos.SourceReference ref = ref("d" + i, "c" + i, RecallRoute.VECTOR.getCode(), 0.8);
            ref.setSnippet("字".repeat(1000));
            ranked.add(ref);
        }

        List<RagDtos.SourceReference> kept = RagService.fitContextBudget(ranked, 2200);
        assertEquals(2, kept.size(), "预算 2200 字符只容得下前两条");
        assertEquals("d0", kept.get(0).getId());
        assertEquals("d1", kept.get(1).getId());

        // 预算不足时仍保留最相关的一条（正文截断压进预算），保证回答有依据且不超预算
        List<RagDtos.SourceReference> single = RagService.fitContextBudget(ranked, 100);
        assertEquals(1, single.size());
        assertEquals("d0", single.get(0).getId());
    }

    @Test
    void fitContextBudgetTruncatesOversizedFirstChunk() {
        RagDtos.SourceReference huge = ref("d0", "c0", RecallRoute.VECTOR.getCode(), 0.9);
        huge.setSnippet("字".repeat(3000));
        RagDtos.SourceReference second = ref("d1", "c1", RecallRoute.VECTOR.getCode(), 0.8);
        second.setSnippet("字".repeat(100));
        List<RagDtos.SourceReference> ranked = new ArrayList<>(List.of(huge, second));

        // 预算 200：首块截断压进预算后已用满，第二条放不下不再注入
        List<RagDtos.SourceReference> kept = RagService.fitContextBudget(ranked, 200);
        assertEquals(1, kept.size());
        assertEquals("d0", kept.get(0).getId(), "截断不改变引用主体，[n] 编号仍与 sources 一致");
        assertTrue(kept.get(0).getSnippet().endsWith("…"), "截断处以省略号提示内容缺失");
        assertTrue(kept.get(0).getSnippet().length() < 200, "截断后整条进入上下文字符预算");
    }
}
