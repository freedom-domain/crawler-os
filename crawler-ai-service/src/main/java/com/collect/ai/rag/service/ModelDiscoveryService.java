package com.collect.ai.rag.service;

import com.collect.ai.entity.AiAsrModel;
import com.collect.ai.entity.AiModelProvider;
import com.collect.ai.entity.AiRagChatModel;
import com.collect.ai.entity.AiRagRerankModel;
import com.collect.ai.entity.AiRagVectorModel;
import com.collect.ai.entity.AiTtsModel;
import com.collect.ai.mapper.AiAsrModelMapper;
import com.collect.ai.mapper.AiRagChatModelMapper;
import com.collect.ai.mapper.AiRagRerankModelMapper;
import com.collect.ai.mapper.AiRagVectorModelMapper;
import com.collect.ai.mapper.AiTtsModelMapper;
import com.collect.ai.rag.dto.ModelDiscoveryRequest;
import com.collect.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

@Service
@RequiredArgsConstructor
public class ModelDiscoveryService {

    private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
    /** audio.cpp /v1/models 返回全部任务的条目：按类型拉取模型时用 task 字段过滤（TTS 含语音克隆任务）。 */
    private static final Set<String> TTS_DISCOVER_TASKS = Set.of("tts", "clon");
    private static final Set<String> ASR_DISCOVER_TASKS = Set.of("asr");
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private final AiRagVectorModelMapper vectorModelMapper;
    private final AiRagChatModelMapper chatModelMapper;
    private final AiRagRerankModelMapper rerankModelMapper;
    private final AiTtsModelMapper ttsModelMapper;
    private final AiAsrModelMapper asrModelMapper;
    private final ModelProviderService providerService;
    private final ObjectMapper objectMapper;

    public List<String> discoverVectorModels(ModelDiscoveryRequest request) {
        Endpoint endpoint = resolveEndpoint(request, Set.of("ollama", "openai"), "向量模型",
                savedModelId -> {
                    AiRagVectorModel model = vectorModelMapper.selectById(savedModelId);
                    if (model == null) throw new BizException("向量模型不存在");
                    return model.getApiKey();
                });
        return fetchModels(endpoint.provider(), endpoint.baseUrl(), endpoint.apiKey(), null);
    }

    public List<String> discoverChatModels(ModelDiscoveryRequest request) {
        Endpoint endpoint = resolveEndpoint(request, Set.of("ollama", "openai", "vllm"), "聊天模型",
                savedModelId -> {
                    AiRagChatModel model = chatModelMapper.selectById(savedModelId);
                    if (model == null) throw new BizException("聊天模型不存在");
                    return model.getApiKey();
                });
        return fetchModels(endpoint.provider(), endpoint.baseUrl(), endpoint.apiKey(), null);
    }

    public List<String> discoverRerankModels(ModelDiscoveryRequest request) {
        Endpoint endpoint = resolveEndpoint(request, ModelProviderService.RERANK_PROVIDER_TYPES, "重排模型",
                savedModelId -> {
                    AiRagRerankModel model = rerankModelMapper.selectById(savedModelId);
                    if (model == null) throw new BizException("重排模型不存在");
                    return model.getApiKey();
                });
        return fetchRerankModels(endpoint.provider(), endpoint.baseUrl(), endpoint.apiKey());
    }

    public List<String> discoverTtsModels(ModelDiscoveryRequest request) {
        Endpoint endpoint = resolveEndpoint(request, ModelProviderService.TTS_PROVIDER_TYPES, "TTS 模型",
                savedModelId -> {
                    AiTtsModel model = ttsModelMapper.selectById(savedModelId);
                    if (model == null) throw new BizException("TTS 模型不存在");
                    return model.getApiKey();
                });
        return fetchModels(endpoint.provider(), endpoint.baseUrl(), endpoint.apiKey(),
                discoverTaskFilter(endpoint.provider(), TTS_DISCOVER_TASKS));
    }

    public List<String> discoverAsrModels(ModelDiscoveryRequest request) {
        Endpoint endpoint = resolveEndpoint(request, ModelProviderService.ASR_PROVIDER_TYPES, "ASR 模型",
                savedModelId -> {
                    AiAsrModel model = asrModelMapper.selectById(savedModelId);
                    if (model == null) throw new BizException("ASR 模型不存在");
                    return model.getApiKey();
                });
        return fetchModels(endpoint.provider(), endpoint.baseUrl(), endpoint.apiKey(),
                discoverTaskFilter(endpoint.provider(), ASR_DISCOVER_TASKS));
    }

    /** audio.cpp 的模型列表包含全部任务条目，按模型类型拉取时过滤任务；其余供应商不过滤。 */
    private static Set<String> discoverTaskFilter(String provider, Set<String> tasks) {
        return ModelProviderService.isAudioCpp(provider) ? tasks : null;
    }

    /** 拉取模型列表的目标端点：优先使用所选供应商，其次使用请求中显式给出的提供方与地址（兼容旧调用）。 */
    private record Endpoint(String provider, String baseUrl, String apiKey) {
    }

    private Endpoint resolveEndpoint(ModelDiscoveryRequest request, Set<String> supportedTypes,
                                     String modelKind, Function<Long, String> savedApiKey) {
        if (request == null) {
            throw new BizException("模型拉取请求不能为空");
        }
        if (request.getProviderId() != null) {
            AiModelProvider provider = providerService.requireUsable(
                    request.getProviderId(), supportedTypes, modelKind);
            String apiKey = StringUtils.hasText(request.getApiKey())
                    ? request.getApiKey() : provider.getApiKey();
            return new Endpoint(provider.getProviderType(), provider.getBaseUrl(), apiKey);
        }
        validateRequest(request);
        if (!supportedTypes.contains(request.getProvider().trim().toLowerCase(Locale.ROOT))) {
            throw new BizException("不支持的" + modelKind + "提供方");
        }
        String apiKey = request.getApiKey();
        if (!StringUtils.hasText(apiKey) && request.getModelId() != null) {
            apiKey = savedApiKey.apply(request.getModelId());
        }
        return new Endpoint(request.getProvider(), request.getBaseUrl(), apiKey);
    }

    private List<String> fetchRerankModels(String provider, String baseUrl, String apiKey) {
        try {
            URI requestUri = createRerankModelsUri(provider, baseUrl);
            HttpRequest.Builder request = HttpRequest.newBuilder()
                    .uri(requestUri)
                    .timeout(Duration.ofSeconds(30))
                    .header("Accept", "application/json");
            if (StringUtils.hasText(apiKey)) {
                request.header("Authorization", "Bearer " + apiKey.trim());
            }
            HttpResponse<java.io.InputStream> response = HTTP_CLIENT.send(
                    request.GET().build(), HttpResponse.BodyHandlers.ofInputStream());
            try (java.io.InputStream body = response.body()) {
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    throw new BizException("拉取重排模型列表失败，服务返回 HTTP " + response.statusCode());
                }
                byte[] bytes = body.readNBytes(MAX_RESPONSE_BYTES + 1);
                if (bytes.length > MAX_RESPONSE_BYTES) {
                    throw new BizException("重排模型列表响应超过允许大小");
                }
                return parseModelNames(objectMapper.readTree(new String(bytes, StandardCharsets.UTF_8)), false, null);
            }
        } catch (BizException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException("拉取重排模型列表被中断");
        } catch (Exception e) {
            throw new BizException("拉取重排模型列表失败，请检查服务地址、API Key 和提供方是否支持模型列表接口");
        }
    }

    private static URI createRerankModelsUri(String provider, String baseUrl) throws Exception {
        URI baseUri = URI.create(baseUrl.trim());
        String scheme = baseUri.getScheme();
        if (!Set.of("http", "https").contains(scheme == null ? "" : scheme.toLowerCase(Locale.ROOT))
                || !StringUtils.hasText(baseUri.getHost())
                || baseUri.getUserInfo() != null
                || baseUri.getQuery() != null
                || baseUri.getFragment() != null) {
            throw new BizException("服务地址必须是无凭据、无查询参数的 HTTP 或 HTTPS URL");
        }
        String path = baseUri.getPath() == null ? "" : baseUri.getPath().replaceAll("/+$", "");
        if (path.matches("(?i).*/rerank$")) {
            path = path.replaceFirst("(?i)/rerank$", "");
        }
        String normalizedProvider = provider.trim().toLowerCase(Locale.ROOT);
        String modelsPath;
        if (path.matches("(?i).*/models$")) {
            modelsPath = path;
        } else if (path.matches("(?i).*/v[0-9]+$")) {
            modelsPath = path + "/models";
        } else if ("dashscope".equals(normalizedProvider)) {
            modelsPath = path + "/api/v1/models";
        } else {
            modelsPath = path + "/v1/models";
        }
        return new URI(scheme.toLowerCase(Locale.ROOT), null, baseUri.getHost(),
                baseUri.getPort(), modelsPath, null, null);
    }

    private static void validateRequest(ModelDiscoveryRequest request) {
        if (request == null || !StringUtils.hasText(request.getProvider())
                || !StringUtils.hasText(request.getBaseUrl())) {
            throw new BizException("模型提供方和服务地址不能为空");
        }
        if (request.getProvider().trim().length() > 32
                || request.getBaseUrl().length() > 512
                || (request.getApiKey() != null && request.getApiKey().length() > 1024)) {
            throw new BizException("服务提供方、地址或 API Key 长度超出限制");
        }
    }

    private List<String> fetchModels(String provider, String baseUrl, String apiKey, Set<String> taskFilter) {
        try {
            URI requestUri = createModelsUri(provider, baseUrl);
            HttpRequest.Builder request = HttpRequest.newBuilder()
                    .uri(requestUri)
                    .timeout(Duration.ofSeconds(30))
                    .header("Accept", "application/json");
            if (StringUtils.hasText(apiKey)) {
                request.header("Authorization", "Bearer " + apiKey.trim());
            }
            HttpResponse<java.io.InputStream> response = HTTP_CLIENT.send(
                    request.GET().build(), HttpResponse.BodyHandlers.ofInputStream());
            try (java.io.InputStream body = response.body()) {
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    throw new BizException("拉取模型列表失败，服务返回 HTTP " + response.statusCode());
                }
                byte[] bytes = body.readNBytes(MAX_RESPONSE_BYTES + 1);
                if (bytes.length > MAX_RESPONSE_BYTES) {
                    throw new BizException("模型列表响应超过允许大小");
                }
                return parseModelNames(objectMapper.readTree(new String(bytes, StandardCharsets.UTF_8)),
                        "ollama".equalsIgnoreCase(provider), taskFilter);
            }
        } catch (BizException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException("拉取模型列表被中断");
        } catch (Exception e) {
            throw new BizException("拉取模型列表失败，请检查服务地址、API Key 和提供方接口");
        }
    }

    static URI createModelsUri(String provider, String baseUrl) throws Exception {
        URI baseUri = URI.create(baseUrl.trim());
        String scheme = baseUri.getScheme();
        if (!Set.of("http", "https").contains(scheme == null ? "" : scheme.toLowerCase(Locale.ROOT))
                || !StringUtils.hasText(baseUri.getHost())
                || baseUri.getUserInfo() != null
                || baseUri.getQuery() != null
                || baseUri.getFragment() != null) {
            throw new BizException("服务地址必须是无凭据、无查询参数的 HTTP 或 HTTPS URL");
        }
        String path = baseUri.getPath() == null ? "" : baseUri.getPath().replaceAll("/+$", "");
        String modelsPath;
        if ("ollama".equalsIgnoreCase(provider)) {
            path = path.replaceFirst("(?i)/v1$", "");
            modelsPath = path + "/api/tags";
        } else {
            if (ModelProviderService.isAudioCpp(provider) && !path.matches("(?i).*/v[0-9]+$")) {
                // audio.cpp 的模型列表接口位于 /v1 下：服务地址未带版本前缀时自动补全
                path = path + "/v1";
            }
            modelsPath = path + "/models";
        }
        return new URI(scheme.toLowerCase(Locale.ROOT), null, baseUri.getHost(),
                baseUri.getPort(), modelsPath, null, null);
    }

    static List<String> parseModelNames(JsonNode root, boolean ollama, Set<String> taskFilter) {
        JsonNode models = root.path(ollama ? "models" : "data");
        if (!ollama && !models.isArray()) {
            models = root.path("models");
        }
        if (!models.isArray()) {
            throw new BizException("模型服务返回的数据格式不受支持");
        }
        Set<String> names = new LinkedHashSet<>();
        for (JsonNode model : models) {
            String name = model.path(ollama ? "name" : "id").asText("").trim();
            if (name.isEmpty() && !ollama) {
                name = model.path("name").asText("").trim();
            }
            if (name.isEmpty()) continue;
            // audio.cpp 模型条目带 task 字段：按类型拉取时只保留对应任务的模型；
            // audio.cpp 的条目均携带 task，无 task 字段的条目不列出，避免混入其他任务的模型
            if (taskFilter != null && !ollama) {
                String task = model.path("task").asText("").trim().toLowerCase(Locale.ROOT);
                if (!taskFilter.contains(task)) {
                    continue;
                }
            }
            if (name.length() <= 256) names.add(name);
            if (names.size() >= 1000) break;
        }
        return new ArrayList<>(names);
    }
}
