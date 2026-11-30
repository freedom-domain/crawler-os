package com.collect.ai.rag.service;

import com.collect.ai.rag.dto.RagDtos;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 检索轨迹存档用的 JSON 往返测试：聊天回答把 {@link RagDtos.RetrievalTrace} 写入
 * ai_chat_message.retrieval_json，读取失败会让历史消息丢失召回诊断信息，
 * 这里用与运行时相同的 ObjectMapper 验证字段可完整往返。
 */
class RetrievalTraceJsonTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void retrievalTraceRoundTripsThroughJson() throws Exception {
        RagDtos.RetrievalTrace trace = new RagDtos.RetrievalTrace();
        trace.setIntent("AGGREGATE");
        trace.setIntentLabel("列举/对比/汇总");
        trace.setReason("列举/汇总线索：召回通道 [vector, keyword]");
        trace.setRoutes(List.of("vector", "keyword"));
        Map<String, Double> weights = new LinkedHashMap<>();
        weights.put("vector", 1.15);
        weights.put("keyword", 1.15);
        trace.setWeights(weights);
        trace.setSemanticQueries(List.of("爬虫分组职责", "各分组负责什么"));
        trace.setRecallPoolSize(20);
        trace.setMaxChunksPerDocument(2);
        trace.setCandidateCount(18);
        trace.setDroppedByThreshold(3);
        trace.setRelevanceThreshold(0.2);
        trace.setReranked(false);
        trace.setContextChunks(4);
        trace.setContextChars(6939);
        trace.setContextCharBudget(7000);

        RagDtos.RetrievalTrace restored =
                objectMapper.readValue(objectMapper.writeValueAsString(trace), RagDtos.RetrievalTrace.class);

        assertNotNull(restored);
        assertEquals("AGGREGATE", restored.getIntent());
        assertEquals(List.of("vector", "keyword"), restored.getRoutes());
        assertEquals(1.15, restored.getWeights().get("keyword"), 1e-9);
        assertEquals(20, restored.getRecallPoolSize());
        assertEquals(3, restored.getDroppedByThreshold());
        assertEquals(0.2, restored.getRelevanceThreshold(), 1e-9);
        assertEquals(4, restored.getContextChunks());
    }
}
