package com.collect.ai.rag.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 校验 application.yml 中 app.ai.retrieval.* 的键名与 RetrievalStrategyProperties 字段一一对应：
 * Spring relaxed binding 对未知键静默忽略，键名拼错会让策略参数永远停在默认值，
 * 因此这里做一次绑定断言，把这类错误挡在编译期之后的第一批测试里。
 */
class RetrievalStrategyPropertiesBindingTest {

    @Test
    void applicationYamlRetrievalKeysBindToProperties() throws Exception {
        StandardEnvironment environment = new StandardEnvironment();
        new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"))
                .forEach(source -> environment.getPropertySources().addLast(source));

        RetrievalStrategyProperties properties = Binder.get(environment)
                .bind("app.ai.retrieval", Bindable.of(RetrievalStrategyProperties.class))
                .orElseThrow(() -> new AssertionError("application.yml 中缺少 app.ai.retrieval 配置"));

        assertTrue(properties.isEnabled());
        assertTrue(properties.isKeywordRecall());
        assertTrue(properties.isSemanticRewrite());
        assertTrue(properties.isStructuredRecall());
        assertTrue(properties.isChitchatSkipRetrieval());
        assertTrue(properties.isRelevanceGate());
        assertEquals(0.15, properties.getRerankMinScore(), 1e-9);
        assertEquals(0.20, properties.getDenseMinScore(), 1e-9);
        assertEquals(8, properties.getRecallPoolMin());
        assertEquals(20, properties.getRecallPoolMax());
        assertEquals(2, properties.getAggregateChunksPerDocument());
        assertEquals(0, properties.getMaxContextChars());
        assertEquals(2500, properties.getMinContextChars());
        assertEquals("auto", properties.getVectorSearchMode());
    }
}
