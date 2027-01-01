package com.collect.ai.rag.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.collect.ai.entity.AiAudioCppModel;
import com.collect.ai.entity.AiModelProvider;
import com.collect.ai.mapper.AiAudioCppModelMapper;
import com.collect.ai.rag.dto.AudioCppModelDtos;
import com.collect.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * audio.cpp 本地推理服务的模型加载/卸载：
 * <ul>
 *   <li>列表：GET /v1/models（带 include_session_options，供加载时原样回传会话选项）；</li>
 *   <li>加载：POST /v1/models/load——需要服务端以 --ui-management 启动；对 server.json 配置的模型，
 *       服务端自动继承其配置参数，未注册（懒加载未触发过）的模型按列表中的路径/家族/任务/模式加载；</li>
 *   <li>卸载：POST /v1/tasks/unload_models 与 /v1/tasks/unload_all_models——无需 --ui-management，
 *       卸载后模型在下次请求时透明重载。</li>
 * </ul>
 * audio.cpp 默认无鉴权：供应商未配置 API Key 时不发送 Authorization 头。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AudioCppModelService {

    private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
    /** 列表查询超时 */
    private static final Duration LIST_TIMEOUT = Duration.ofSeconds(30);
    /** 加载可能涉及权重复读与计算图构建、卸载需等待在途推理完成，均按分钟级放宽 */
    private static final Duration OPERATION_TIMEOUT = Duration.ofSeconds(300);
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private final ModelProviderService providerService;
    private final ObjectMapper objectMapper;
    private final AiAudioCppModelMapper modelMapper;

    /** 拉取 audio.cpp 服务端已注册的模型列表（含加载状态）。 */
    public List<AudioCppModelDtos.ModelInfo> listModels(Long providerId) {
        Endpoint endpoint = requireEndpoint(providerId);
        JsonNode root = send("GET", apiUri(endpoint.baseUrl(), "models?include_session_options=true"),
                null, endpoint.apiKey(), LIST_TIMEOUT);
        return parseModels(root);
    }

    /**
     * 加载模型进内存：加载参数（路径/家族/任务/模式）取自服务端注册列表，未注册的模型无法构造加载请求；
     * 会话选项原样回传，避免与已注册配置不一致而触发重配置（重配置会先卸载再重载）。
     */
    public AudioCppModelDtos.LoadResponse loadModel(Long providerId, String model) {
        Endpoint endpoint = requireEndpoint(providerId);
        String modelId = requireModelName(model);
        AudioCppModelDtos.ModelInfo entry = listModels(providerId).stream()
                .filter(item -> modelId.equals(item.getId()))
                .findFirst()
                .orElseThrow(() -> new BizException("audio.cpp 服务未注册模型「" + modelId
                        + "」，请先在 audio.cpp 服务端配置（server.json 或 WebUI）后再加载"));
        ObjectNode body = objectMapper.createObjectNode();
        body.put("id", modelId);
        body.put("path", entry.getPath() == null ? "" : entry.getPath());
        body.put("family", entry.getFamily() == null ? "" : entry.getFamily());
        body.put("task", StringUtils.hasText(entry.getTask()) ? entry.getTask() : "tts");
        body.put("mode", StringUtils.hasText(entry.getMode()) ? entry.getMode() : "offline");
        if (entry.getSessionOptions() != null && !entry.getSessionOptions().isEmpty()) {
            ObjectNode sessionOptions = body.putObject("session_options");
            entry.getSessionOptions().forEach(sessionOptions::put);
        }
        JsonNode root = send("POST", apiUri(endpoint.baseUrl(), "models/load"),
                body, endpoint.apiKey(), OPERATION_TIMEOUT);
        return parseLoadResult(root);
    }

    /**
     * 新增模型：按用户提供的参数在 audio.cpp 服务端注册并加载一个此前未配置的模型（转调 POST /v1/models/load）。
     * 路径/家族/任务/模式由调用方给出（区别于 loadModel 从服务端注册列表推导）；
     * 若该 ID 已注册，服务端会按新参数重配置（先卸载再重载）。需服务端以 --ui-management 启动。
     */
    public AudioCppModelDtos.LoadResponse addModel(AudioCppModelDtos.AddRequest request) {
        if (request == null) {
            throw new BizException("请提供新增模型参数");
        }
        Endpoint endpoint = requireEndpoint(request.getProviderId());
        String id = requireModelName(request.getId());
        String path = requireText(request.getPath(), "模型路径", 1024);
        String family = requireText(request.getFamily(), "模型家族", 128);
        String task = StringUtils.hasText(request.getTask()) ? request.getTask().trim() : "tts";
        String mode = StringUtils.hasText(request.getMode()) ? request.getMode().trim() : "offline";
        AudioCppModelDtos.LoadResponse response =
                registerModel(endpoint, id, path, family, task, mode, request.getDevice());
        // 备份模型定义（audio.cpp 动态注册重启即丢）；备份失败不影响本次新增，仅记录告警
        try {
            saveModelBackup(request.getProviderId(), id, path, family, task, mode, request.getDevice());
        } catch (Exception e) {
            log.warn("保存 audio.cpp 模型备份失败（模型已注册，但重启后无法通过同步恢复）: providerId={}, modelId={}, 原因={}",
                    request.getProviderId(), id, e.getMessage());
        }
        return response;
    }

    /**
     * 同步/恢复（双向对账，使模型服务与数据库备份一致）：
     * <ul>
     *   <li>恢复（DB → 服务）：备份中、当前 audio.cpp 服务端已不存在的模型重新注册（audio.cpp 重启后动态模型丢失）；</li>
     *   <li>补录（服务 → DB）：服务上有、备份中没有的<b>全部模型</b>（含 server.json 配置的）写入备份，
     *       使数据库成为服务端模型列表的完整镜像。</li>
     * </ul>
     * 两边已对齐的模型跳过；单个模型失败只记录原因、不中断其余。两个方向基于同一份初始快照计算，互不干扰。
     */
    public AudioCppModelDtos.SyncResponse syncModels(Long providerId) {
        Endpoint endpoint = requireEndpoint(providerId);
        List<AiAudioCppModel> backups = modelMapper.selectList(new LambdaQueryWrapper<AiAudioCppModel>()
                .eq(AiAudioCppModel::getProviderId, providerId));
        AudioCppModelDtos.SyncResponse response = new AudioCppModelDtos.SyncResponse();
        List<String> restored = new ArrayList<>();
        List<String> mirrored = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        response.setRestored(restored);
        response.setMirrored(mirrored);
        response.setFailed(failed);

        // 初始快照：服务端当前注册列表 + 备份 ID 集合（两个方向的判断基准）
        List<AudioCppModelDtos.ModelInfo> liveModels = listModels(providerId);
        Set<String> liveIds = new HashSet<>();
        liveModels.forEach(info -> liveIds.add(info.getId()));
        Set<String> backupIds = new HashSet<>();
        backups.forEach(backup -> backupIds.add(backup.getModelId()));

        // 方向一（恢复）：DB 有而服务没有 → 重新注册到服务
        for (AiAudioCppModel backup : backups) {
            if (liveIds.contains(backup.getModelId())) {
                continue;
            }
            try {
                registerModel(endpoint, backup.getModelId(), backup.getPath(), backup.getFamily(),
                        backup.getTask(), backup.getMode(), backup.getDevice());
                restored.add(backup.getModelId());
            } catch (Exception e) {
                failed.add(backup.getModelId() + "：" + (e.getMessage() == null ? "注册失败" : e.getMessage()));
            }
        }

        // 方向二（补录）：服务上有而 DB 没有的模型（全部，含 server.json 配置的）→ 写入备份
        for (AudioCppModelDtos.ModelInfo info : liveModels) {
            if (backupIds.contains(info.getId())) {
                continue;
            }
            try {
                saveModelBackup(providerId, info.getId(), info.getPath(), info.getFamily(),
                        info.getTask(), info.getMode(), info.getDevice());
                mirrored.add(info.getId());
            } catch (Exception e) {
                failed.add(info.getId() + "：" + (e.getMessage() == null ? "补录失败" : e.getMessage()));
            }
        }
        return response;
    }

    /** 调用 audio.cpp POST /v1/models/load 注册（并加载）模型：新增与同步恢复共用。 */
    private AudioCppModelDtos.LoadResponse registerModel(Endpoint endpoint, String id, String path,
                                                         String family, String task, String mode, Integer device) {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("id", id);
        body.put("path", path);
        body.put("family", family);
        body.put("task", task);
        body.put("mode", mode);
        if (device != null) {
            body.put("device", device);
        }
        JsonNode root = send("POST", apiUri(endpoint.baseUrl(), "models/load"),
                body, endpoint.apiKey(), OPERATION_TIMEOUT);
        return parseLoadResult(root);
    }

    /** 备份模型定义（按 供应商+模型 ID upsert），供 audio.cpp 重启后「同步/恢复」重新注册。 */
    private void saveModelBackup(Long providerId, String modelId, String path, String family,
                                 String task, String mode, Integer device) {
        LocalDateTime now = LocalDateTime.now();
        AiAudioCppModel existing = modelMapper.selectOne(new LambdaQueryWrapper<AiAudioCppModel>()
                .eq(AiAudioCppModel::getProviderId, providerId)
                .eq(AiAudioCppModel::getModelId, modelId)
                .last("LIMIT 1"));
        if (existing == null) {
            AiAudioCppModel backup = new AiAudioCppModel();
            backup.setProviderId(providerId);
            backup.setModelId(modelId);
            backup.setPath(path);
            backup.setFamily(family);
            backup.setTask(task);
            backup.setMode(mode);
            backup.setDevice(device);
            backup.setCreateTime(now);
            backup.setUpdateTime(now);
            modelMapper.insert(backup);
        } else {
            existing.setPath(path);
            existing.setFamily(family);
            existing.setTask(task);
            existing.setMode(mode);
            existing.setDevice(device);
            existing.setUpdateTime(now);
            modelMapper.updateById(existing);
        }
    }

    /** 卸载单个模型（释放显存/内存）；未注册的模型直接报错提示。 */
    public AudioCppModelDtos.UnloadResponse unloadModel(Long providerId, String model) {
        Endpoint endpoint = requireEndpoint(providerId);
        String modelId = requireModelName(model);
        ObjectNode body = objectMapper.createObjectNode();
        body.putArray("model_ids").add(modelId);
        JsonNode root = send("POST", apiUri(endpoint.baseUrl(), "tasks/unload_models"),
                body, endpoint.apiKey(), OPERATION_TIMEOUT);
        AudioCppModelDtos.UnloadResponse response = parseUnloadResult(root);
        if (response.getNotFound().contains(modelId)) {
            throw new BizException("audio.cpp 服务未注册模型「" + modelId + "」");
        }
        return response;
    }

    /** 卸载服务端当前已加载的全部模型。 */
    public AudioCppModelDtos.UnloadResponse unloadAll(Long providerId) {
        Endpoint endpoint = requireEndpoint(providerId);
        JsonNode root = send("POST", apiUri(endpoint.baseUrl(), "tasks/unload_all_models"),
                null, endpoint.apiKey(), OPERATION_TIMEOUT);
        return parseUnloadResult(root);
    }

    /** 卸载服务端已加载的除 keepModel 外的全部模型（保留本次使用的模型，释放其余显存）。
     *  返回实际卸载的模型 ID 列表；无已加载模型或仅 keepModel 已加载时返回空列表（不发请求）。 */
    public List<String> unloadOthers(Long providerId, String keepModel) {
        Endpoint endpoint = requireEndpoint(providerId);
        String keepId = requireModelName(keepModel);
        List<String> others = listModels(providerId).stream()
                .filter(AudioCppModelDtos.ModelInfo::isLoaded)
                .map(AudioCppModelDtos.ModelInfo::getId)
                .filter(id -> !keepId.equals(id))
                .toList();
        if (others.isEmpty()) {
            return List.of();
        }
        ObjectNode body = objectMapper.createObjectNode();
        var ids = body.putArray("model_ids");
        for (String id : others) {
            ids.add(id);
        }
        JsonNode root = send("POST", apiUri(endpoint.baseUrl(), "tasks/unload_models"),
                body, endpoint.apiKey(), OPERATION_TIMEOUT);
        return parseUnloadResult(root).getUnloaded();
    }

    private record Endpoint(String baseUrl, String apiKey) {
    }

    /** 解析并校验 audio.cpp 供应商：仅支持提供方类型为 audiocpp 的供应商。 */
    private Endpoint requireEndpoint(Long providerId) {
        AiModelProvider provider = providerService.requireUsable(providerId,
                Set.of(ModelProviderService.AUDIOCPP_PROVIDER_TYPE), "audio.cpp 模型管理");
        return new Endpoint(provider.getBaseUrl(),
                provider.getApiKey() == null ? "" : provider.getApiKey().trim());
    }

    private static String requireModelName(String model) {
        String trimmed = model == null ? "" : model.trim();
        if (!StringUtils.hasText(trimmed)) {
            throw new BizException("请指定 audio.cpp 模型 ID");
        }
        if (trimmed.length() > 256) {
            throw new BizException("模型 ID 不能超过 256 个字符");
        }
        return trimmed;
    }

    private static String requireText(String value, String label, int maxLength) {
        String trimmed = value == null ? "" : value.trim();
        if (!StringUtils.hasText(trimmed)) {
            throw new BizException("请填写" + label);
        }
        if (trimmed.length() > maxLength) {
            throw new BizException(label + "不能超过 " + maxLength + " 个字符");
        }
        return trimmed;
    }

    /**
     * 构建 audio.cpp 接口地址：服务地址未带 /vN 版本前缀时自动补全 /v1（与模型列表接口一致），
     * 再拼接端点路径（endpoint 可带查询参数，如 models?include_session_options=true）。
     */
    static URI apiUri(String baseUrl, String endpoint) {
        URI baseUri;
        try {
            baseUri = URI.create(baseUrl == null ? "" : baseUrl.trim());
        } catch (IllegalArgumentException e) {
            throw new BizException("服务地址格式不正确");
        }
        String scheme = baseUri.getScheme();
        if (!Set.of("http", "https").contains(scheme == null ? "" : scheme.toLowerCase(Locale.ROOT))
                || !StringUtils.hasText(baseUri.getHost())
                || baseUri.getUserInfo() != null
                || baseUri.getQuery() != null
                || baseUri.getFragment() != null) {
            throw new BizException("服务地址必须是无凭据、无查询参数的 HTTP 或 HTTPS URL");
        }
        String path = baseUri.getPath() == null ? "" : baseUri.getPath().replaceAll("/+$", "");
        if (!path.matches("(?i).*/v[0-9]+$")) {
            path = path + "/v1";
        }
        String endpointPath = endpoint;
        String query = null;
        int queryIndex = endpoint.indexOf('?');
        if (queryIndex >= 0) {
            endpointPath = endpoint.substring(0, queryIndex);
            query = endpoint.substring(queryIndex + 1);
        }
        if (!endpointPath.startsWith("/")) {
            endpointPath = "/" + endpointPath;
        }
        try {
            return new URI(scheme.toLowerCase(Locale.ROOT), null, baseUri.getHost(),
                    baseUri.getPort(), path + endpointPath, query, null);
        } catch (URISyntaxException e) {
            throw new BizException("服务地址格式不正确");
        }
    }

    private JsonNode send(String method, URI uri, ObjectNode body, String apiKey, Duration timeout) {
        HttpRequest.Builder request = HttpRequest.newBuilder()
                .uri(uri)
                .timeout(timeout)
                .header("Accept", "application/json");
        if (StringUtils.hasText(apiKey)) {
            request.header("Authorization", "Bearer " + apiKey);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
            request.method(method, HttpRequest.BodyPublishers.ofString(
                    writeBody(body), StandardCharsets.UTF_8));
        } else {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        }
        try {
            HttpResponse<InputStream> response = HTTP_CLIENT.send(
                    request.build(), HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream stream = response.body()) {
                byte[] bytes = stream.readNBytes(MAX_RESPONSE_BYTES + 1);
                if (bytes.length > MAX_RESPONSE_BYTES) {
                    throw new BizException("audio.cpp 服务响应超过允许大小");
                }
                String text = new String(bytes, StandardCharsets.UTF_8);
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    throw new BizException(describeError(response.statusCode(), uri, text));
                }
                try {
                    return objectMapper.readTree(text);
                } catch (Exception e) {
                    throw new BizException("audio.cpp 服务响应不是有效 JSON");
                }
            }
        } catch (BizException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException("audio.cpp 操作被中断");
        } catch (Exception e) {
            throw new BizException("audio.cpp 服务调用失败，请检查服务地址与网络连接");
        }
    }

    private String writeBody(ObjectNode body) {
        try {
            return objectMapper.writeValueAsString(body);
        } catch (Exception e) {
            throw new BizException("请求体序列化失败: " + e.getMessage());
        }
    }

    /**
     * 描述服务端错误：附目标地址便于定位是哪个端点；403 提示启用 --ui-management；
     * 详情优先取原生 audio.cpp 错误响应的 error.message，或 FastAPI 封装的 detail，
     * 缺失时（空响应/HTML）附原始响应片段；404 且为 FastAPI 风格时提示该地址可能非原生服务端。
     */
    private String describeError(int statusCode, URI uri, String body) {
        String detail = "";
        boolean fastApiError = false;
        if (StringUtils.hasText(body)) {
            try {
                JsonNode root = objectMapper.readTree(body);
                detail = root.path("error").path("message").asText("").trim();
                if (!StringUtils.hasText(detail)) {
                    // FastAPI/Starlette 风格错误 {"detail": "..."}：原生 audiocpp_server 不会返回此格式
                    detail = root.path("detail").asText("").trim();
                    fastApiError = StringUtils.hasText(detail);
                }
                if (detail.length() > 300) {
                    detail = detail.substring(0, 300) + "…";
                }
            } catch (Exception ignored) {
                // 非 JSON 响应：下方附原始响应片段
            }
        }
        if (!StringUtils.hasText(detail) && StringUtils.hasText(body)) {
            detail = truncate(body);
        }
        if (statusCode == 403) {
            return "audio.cpp 服务未启用模型动态管理，请以 --ui-management 启动服务端后再加载/卸载模型（" + uri + "）"
                    + (StringUtils.hasText(detail) ? "：" + detail : "");
        }
        String message = "audio.cpp 服务返回 HTTP " + statusCode + "（" + uri + "）"
                + (StringUtils.hasText(detail) ? "：" + detail : "（服务端无响应内容）");
        if (statusCode == 404 && fastApiError) {
            message += "。该响应为 FastAPI 风格，此地址可能不是原生 audiocpp_server"
                    + "（原生服务的 404 为 {\"error\":{...}} 格式）；模型加载/卸载、新增模型等管理端点仅原生服务端提供（需以 --ui-management 启动）";
        }
        return message;
    }

    /** 截断过长的响应片段，避免错误信息过长。 */
    private static String truncate(String value) {
        String trimmed = value.trim();
        return trimmed.length() <= 300 ? trimmed : trimmed.substring(0, 300) + "…";
    }

    /** 解析 GET /v1/models 的 data 数组为模型条目列表。 */
    static List<AudioCppModelDtos.ModelInfo> parseModels(JsonNode root) {
        JsonNode models = root.path("data");
        if (!models.isArray()) {
            models = root.path("models");
        }
        if (!models.isArray()) {
            throw new BizException("audio.cpp 服务返回的数据格式不受支持");
        }
        List<AudioCppModelDtos.ModelInfo> list = new ArrayList<>();
        for (JsonNode model : models) {
            String id = model.path("id").asText("").trim();
            if (id.isEmpty() || id.length() > 256) continue;
            AudioCppModelDtos.ModelInfo info = new AudioCppModelDtos.ModelInfo();
            info.setId(id);
            info.setFamily(model.path("family").asText(""));
            info.setTask(model.path("task").asText(""));
            info.setMode(model.path("mode").asText(""));
            info.setLoaded(model.path("loaded").asBoolean(false));
            info.setConfigured(model.path("configured").asBoolean(false));
            info.setPath(model.path("path").asText(""));
            JsonNode device = model.path("device");
            info.setDevice(device.isNumber() ? device.asInt() : null);
            JsonNode sessionOptions = model.path("session_options");
            if (sessionOptions.isObject()) {
                Map<String, String> options = new LinkedHashMap<>();
                sessionOptions.properties().forEach(
                        entry -> options.put(entry.getKey(), entry.getValue().asText("")));
                info.setSessionOptions(options);
            }
            list.add(info);
            if (list.size() >= 1000) break;
        }
        return list;
    }

    static AudioCppModelDtos.LoadResponse parseLoadResult(JsonNode root) {
        AudioCppModelDtos.LoadResponse response = new AudioCppModelDtos.LoadResponse();
        response.setId(root.path("id").asText(""));
        response.setLoaded(root.path("loaded").asBoolean(false));
        response.setReconfigured(root.path("reconfigured").asBoolean(false));
        return response;
    }

    static AudioCppModelDtos.UnloadResponse parseUnloadResult(JsonNode root) {
        AudioCppModelDtos.UnloadResponse response = new AudioCppModelDtos.UnloadResponse();
        response.setUnloaded(textList(root.path("unloaded")));
        response.setNotFound(textList(root.path("not_found")));
        return response;
    }

    private static List<String> textList(JsonNode node) {
        List<String> values = new ArrayList<>();
        if (node.isArray()) {
            for (JsonNode item : node) {
                String text = item.asText("").trim();
                if (!text.isEmpty()) values.add(text);
            }
        }
        return values;
    }
}
