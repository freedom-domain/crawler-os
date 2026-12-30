package com.collect.ai.rag.service;

import com.collect.common.exception.BizException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * audio.cpp 供应商集成单元测试：
 * /audio/speech 与 /models 请求地址的版本前缀规范化（TtsGenerationService.createSpeechUri /
 * ModelDiscoveryService.createModelsUri），以及模型列表解析的任务过滤（ModelDiscoveryService.parseModelNames）。
 */
class AudioCppProviderTest {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    @Test
    void speechUriAppendsV1ForAudioCppWithoutVersion() {
        assertEquals("http://127.0.0.1:8080/v1/audio/speech",
                TtsGenerationService.createSpeechUri("audiocpp", "http://127.0.0.1:8080").toString());
    }

    @Test
    void speechUriKeepsExplicitVersionForAudioCpp() {
        assertEquals("http://127.0.0.1:8080/v1/audio/speech",
                TtsGenerationService.createSpeechUri("audiocpp", "http://127.0.0.1:8080/v1").toString());
        assertEquals("http://127.0.0.1:8080/proxy/v2/audio/speech",
                TtsGenerationService.createSpeechUri("audiocpp", "http://127.0.0.1:8080/proxy/v2/").toString());
    }

    @Test
    void speechUriUnchangedForOtherProviders() {
        assertEquals("https://api.openai.com/v1/audio/speech",
                TtsGenerationService.createSpeechUri("openai", "https://api.openai.com/v1").toString());
        assertEquals("https://api.openai.com/audio/speech",
                TtsGenerationService.createSpeechUri("openai", "https://api.openai.com").toString());
    }

    @Test
    void speechUriRejectsInvalidBaseUrl() {
        assertThrows(BizException.class,
                () -> TtsGenerationService.createSpeechUri("audiocpp", "not-a-url"));
        assertThrows(BizException.class,
                () -> TtsGenerationService.createSpeechUri("audiocpp", "ftp://127.0.0.1:8080"));
    }

    @Test
    void modelsUriAppendsV1ForAudioCpp() throws Exception {
        assertEquals("http://127.0.0.1:8080/v1/models",
                ModelDiscoveryService.createModelsUri("audiocpp", "http://127.0.0.1:8080").toString());
        assertEquals("http://127.0.0.1:8080/v1/models",
                ModelDiscoveryService.createModelsUri("audiocpp", "http://127.0.0.1:8080/v1").toString());
        assertEquals("https://api.openai.com/v1/models",
                ModelDiscoveryService.createModelsUri("openai", "https://api.openai.com/v1").toString());
    }

    @Test
    void parseModelNamesFiltersAudioCppTasksAndKeepsUnknown() throws Exception {
        var root = MAPPER.readTree("""
                {"data":[
                  {"id":"pocket-tts","task":"tts"},
                  {"id":"qwen3-asr","task":"asr"},
                  {"id":"clone-model","task":"clon"},
                  {"id":"music-model","task":"music"},
                  {"id":"legacy-model"}
                ]}""");
        assertEquals(List.of("pocket-tts", "clone-model"),
                ModelDiscoveryService.parseModelNames(root, false, Set.of("tts", "clon")));
        assertEquals(List.of("qwen3-asr"),
                ModelDiscoveryService.parseModelNames(root, false, Set.of("asr")));
        assertEquals(List.of("pocket-tts", "qwen3-asr", "clone-model", "music-model", "legacy-model"),
                ModelDiscoveryService.parseModelNames(root, false, null));
    }

    @Test
    void parseModelNamesOllamaIgnoresTaskFilter() throws Exception {
        var root = MAPPER.readTree("{\"models\":[{\"name\":\"llama3\"},{\"name\":\"whisper\"}]}");
        assertEquals(List.of("llama3", "whisper"),
                ModelDiscoveryService.parseModelNames(root, true, Set.of("tts")));
    }
}