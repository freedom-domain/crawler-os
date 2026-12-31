package com.collect.ai.rag.service;

import com.collect.ai.rag.dto.AudioCppModelDtos;
import com.collect.common.exception.BizException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * audio.cpp 供应商集成单元测试：
 * /audio/speech 与 /models 请求地址的版本前缀规范化（TtsGenerationService.createSpeechUri /
 * ModelDiscoveryService.createModelsUri），模型列表解析的任务过滤（ModelDiscoveryService.parseModelNames），
 * 以及模型加载/卸载的接口地址构建与响应解析（AudioCppModelService）。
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

    @Test
    void audioCppApiUriAppendsV1AndEndpoint() throws Exception {
        assertEquals("http://127.0.0.1:8080/v1/models",
                AudioCppModelService.apiUri("http://127.0.0.1:8080", "models").toString());
        assertEquals("http://127.0.0.1:8080/v1/models/load",
                AudioCppModelService.apiUri("http://127.0.0.1:8080/v1", "models/load").toString());
        assertEquals("http://127.0.0.1:8080/proxy/v2/tasks/unload_models",
                AudioCppModelService.apiUri("http://127.0.0.1:8080/proxy/v2/", "tasks/unload_models").toString());
    }

    @Test
    void audioCppApiUriKeepsQuerySeparateFromPath() throws Exception {
        URI uri = AudioCppModelService.apiUri("http://127.0.0.1:8080",
                "models?include_session_options=true");
        assertEquals("/v1/models", uri.getPath());
        assertEquals("include_session_options=true", uri.getQuery());
    }

    @Test
    void audioCppApiUriRejectsInvalidBaseUrl() {
        assertThrows(BizException.class, () -> AudioCppModelService.apiUri("not-a-url", "models"));
        assertThrows(BizException.class, () -> AudioCppModelService.apiUri("ftp://127.0.0.1:8080", "models"));
    }

    @Test
    void parseModelsReadsAudioCppEntries() throws Exception {
        var root = MAPPER.readTree("""
                {"data":[
                  {"id":"pocket-tts","family":"pocket_tts","task":"tts","mode":"offline",
                   "loaded":false,"configured":true,"path":"/models/pocket-tts","device":0,
                   "session_options":{"language":"english"}},
                  {"id":"qwen3-asr","family":"qwen3_asr","task":"asr","mode":"offline",
                   "loaded":true,"configured":true,"path":"/models/qwen3-asr","device":0}
                ]}""");
        List<AudioCppModelDtos.ModelInfo> models = AudioCppModelService.parseModels(root);
        assertEquals(2, models.size());
        AudioCppModelDtos.ModelInfo tts = models.get(0);
        assertEquals("pocket-tts", tts.getId());
        assertFalse(tts.isLoaded());
        assertTrue(tts.isConfigured());
        assertEquals("/models/pocket-tts", tts.getPath());
        assertEquals("english", tts.getSessionOptions().get("language"));
        AudioCppModelDtos.ModelInfo asr = models.get(1);
        assertTrue(asr.isLoaded());
        assertEquals(null, asr.getSessionOptions());
    }

    @Test
    void parseLoadAndUnloadResults() throws Exception {
        AudioCppModelDtos.LoadResponse load = AudioCppModelService.parseLoadResult(
                MAPPER.readTree("{\"id\":\"pocket-tts\",\"loaded\":true,\"reconfigured\":false}"));
        assertEquals("pocket-tts", load.getId());
        assertTrue(load.isLoaded());
        assertFalse(load.isReconfigured());

        AudioCppModelDtos.UnloadResponse unload = AudioCppModelService.parseUnloadResult(
                MAPPER.readTree("{\"unloaded\":[\"pocket-tts\",\"qwen3-asr\"],\"not_found\":[]}"));
        assertEquals(List.of("pocket-tts", "qwen3-asr"), unload.getUnloaded());
        assertEquals(List.of(), unload.getNotFound());

        AudioCppModelDtos.UnloadResponse empty = AudioCppModelService.parseUnloadResult(
                MAPPER.readTree("{\"unloaded\":[\"pocket-tts\"]}"));
        assertEquals(List.of(), empty.getNotFound());
    }
}
