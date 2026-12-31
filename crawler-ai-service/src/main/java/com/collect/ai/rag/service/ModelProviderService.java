package com.collect.ai.rag.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.collect.ai.entity.AiModelProvider;
import com.collect.ai.entity.AiRagChatModel;
import com.collect.ai.entity.AiRagRerankModel;
import com.collect.ai.entity.AiRagVectorModel;
import com.collect.ai.entity.AiAsrModel;
import com.collect.ai.entity.AiTtsModel;
import com.collect.ai.entity.AiMusicProtocol;
import com.collect.ai.mapper.AiModelProviderMapper;
import com.collect.ai.mapper.AiRagChatModelMapper;
import com.collect.ai.mapper.AiRagRerankModelMapper;
import com.collect.ai.mapper.AiRagVectorModelMapper;
import com.collect.ai.mapper.AiAsrModelMapper;
import com.collect.ai.mapper.AiTtsModelMapper;
import com.collect.ai.mapper.AiMusicProtocolMapper;
import com.collect.ai.rag.dto.ModelProviderDtos;
import com.collect.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 模型供应商管理：集中维护服务提供方类型、服务地址和 API Key，
 * 聊天/向量/重排/语音合成/语音识别/音乐生成模型通过 provider_id 选择供应商，保存时同步供应商的连接信息。
 * 音乐生成模型的调用协议由接口风格决定，供应商类型不限（见 MusicProtocolService）。
 */
@Service
@RequiredArgsConstructor
public class ModelProviderService {

    public static final Set<String> CHAT_PROVIDER_TYPES = Set.of("openai", "vllm", "ollama");
    public static final Set<String> VECTOR_PROVIDER_TYPES = Set.of("openai", "ollama");
    public static final Set<String> RERANK_PROVIDER_TYPES =
            Set.of("openai", "dashscope", "voyage", "jina", "cohere", "siliconflow");
    /** audio.cpp 本地音频推理服务（audiocpp_server）：提供 OpenAI 兼容 /v1 接口，默认无鉴权（无需 API Key）。 */
    public static final String AUDIOCPP_PROVIDER_TYPE = "audiocpp";
    /** ACE-Step 音乐生成服务：由音乐生成协议档案（acestep15 接口风格）调用，仅供音乐生成模型关联，不参与 TTS/ASR/聊天等类型。 */
    public static final String ACESTEP_PROVIDER_TYPE = "acestep";
    public static final Set<String> TTS_PROVIDER_TYPES =
            Set.of("openai", "dashscope", "siliconflow", AUDIOCPP_PROVIDER_TYPE);
    public static final Set<String> ASR_PROVIDER_TYPES =
            Set.of("openai", "dashscope", "siliconflow", AUDIOCPP_PROVIDER_TYPE);
    public static final Set<String> SUPPORTED_PROVIDER_TYPES = Set.of(
            "openai", "vllm", "ollama", "dashscope", "voyage", "jina", "cohere", "siliconflow",
            AUDIOCPP_PROVIDER_TYPE, ACESTEP_PROVIDER_TYPE);

    /** 是否 audio.cpp 本地服务：该类服务默认无鉴权，绑定模型无需配置 API Key。 */
    public static boolean isAudioCpp(String providerType) {
        return AUDIOCPP_PROVIDER_TYPE.equalsIgnoreCase(providerType == null ? "" : providerType.trim());
    }

    private final AiModelProviderMapper providerMapper;
    private final AiRagChatModelMapper chatModelMapper;
    private final AiRagVectorModelMapper vectorModelMapper;
    private final AiRagRerankModelMapper rerankModelMapper;
    private final AiTtsModelMapper ttsModelMapper;
    private final AiAsrModelMapper asrModelMapper;
    private final AiMusicProtocolMapper musicProtocolMapper;
    private final RagConfigService ragConfigService;

    public List<ModelProviderDtos.Response> list() {
        List<ModelProviderDtos.Response> responses = providerMapper.selectList(
                        new LambdaQueryWrapper<AiModelProvider>().orderByAsc(AiModelProvider::getId))
                .stream().map(ModelProviderService::toResponse).toList();
        fillUsageCounts(responses);
        return responses;
    }

    public IPage<ModelProviderDtos.Response> page(long current, long size, String keyword,
                                                  String providerType, String apiKeyStatus) {
        LambdaQueryWrapper<AiModelProvider> query = new LambdaQueryWrapper<AiModelProvider>()
                .and(StringUtils.hasText(keyword), wrapper -> wrapper
                        .like(AiModelProvider::getName, keyword.trim())
                        .or().like(AiModelProvider::getBaseUrl, keyword.trim())
                        .or().like(AiModelProvider::getRemark, keyword.trim()))
                .eq(StringUtils.hasText(providerType),
                        AiModelProvider::getProviderType, normalizeType(providerType))
                .orderByAsc(AiModelProvider::getId);
        if ("configured".equals(apiKeyStatus)) {
            query.isNotNull(AiModelProvider::getApiKey).ne(AiModelProvider::getApiKey, "");
        } else if ("unconfigured".equals(apiKeyStatus)) {
            query.and(wrapper -> wrapper.isNull(AiModelProvider::getApiKey)
                    .or().eq(AiModelProvider::getApiKey, ""));
        }
        IPage<ModelProviderDtos.Response> page = providerMapper
                .selectPage(new Page<>(safeCurrent(current), safeSize(size)), query)
                .convert(ModelProviderService::toResponse);
        fillUsageCounts(page.getRecords());
        return page;
    }

    public String getApiKey(Long id) {
        return nullToEmpty(requireProvider(id).getApiKey());
    }

    @Transactional
    public void updateApiKey(Long id, String apiKey) {
        if (apiKey != null && apiKey.length() > 1024) {
            throw new BizException("API Key 长度不能超过 1024 个字符");
        }
        AiModelProvider provider = requireProvider(id);
        String previousApiKey = nullToEmpty(provider.getApiKey());
        provider.setApiKey(apiKey == null ? "" : apiKey.trim());
        provider.setUpdateTime(LocalDateTime.now());
        if (providerMapper.updateById(provider) != 1) {
            throw new IllegalStateException("保存供应商 API Key 失败");
        }
        syncBoundModels(provider, previousApiKey);
    }

    @Transactional
    public ModelProviderDtos.Response create(ModelProviderDtos.Request request) {
        validate(request);
        ensureUniqueName(request.getName(), null);
        AiModelProvider provider = new AiModelProvider();
        provider.setName(request.getName().trim());
        provider.setProviderType(normalizeType(request.getProviderType()));
        provider.setBaseUrl(request.getBaseUrl().trim());
        provider.setApiKey(StringUtils.hasText(request.getApiKey()) ? request.getApiKey().trim() : "");
        provider.setRemark(request.getRemark() == null ? "" : request.getRemark().trim());
        provider.setCreateTime(LocalDateTime.now());
        provider.setUpdateTime(provider.getCreateTime());
        if (providerMapper.insert(provider) != 1) {
            throw new IllegalStateException("创建供应商失败");
        }
        return responseWithUsage(provider);
    }

    @Transactional
    public ModelProviderDtos.Response update(Long id, ModelProviderDtos.Request request) {
        validate(request);
        AiModelProvider provider = requireProvider(id);
        ensureUniqueName(request.getName(), id);
        String nextType = normalizeType(request.getProviderType());
        ensureTypeMatchesBoundModels(nextType, id);
        String previousApiKey = nullToEmpty(provider.getApiKey());
        boolean connectionChanged = !Objects.equals(provider.getProviderType(), nextType)
                || !Objects.equals(provider.getBaseUrl(), request.getBaseUrl().trim());
        provider.setName(request.getName().trim());
        provider.setProviderType(nextType);
        provider.setBaseUrl(request.getBaseUrl().trim());
        provider.setRemark(request.getRemark() == null ? "" : request.getRemark().trim());
        if (Boolean.TRUE.equals(request.getClearApiKey())) {
            provider.setApiKey("");
        } else if (StringUtils.hasText(request.getApiKey())) {
            provider.setApiKey(request.getApiKey().trim());
        }
        provider.setUpdateTime(LocalDateTime.now());
        if (providerMapper.updateById(provider) != 1) {
            throw new IllegalStateException("保存供应商失败");
        }
        if (connectionChanged || !Objects.equals(previousApiKey, nullToEmpty(provider.getApiKey()))) {
            syncBoundModels(provider, previousApiKey);
        }
        return responseWithUsage(provider);
    }

    @Transactional
    public void delete(Long id) {
        requireProvider(id);
        long references = boundModelCount(id);
        if (references > 0) {
            throw new BizException("该供应商已被 " + references + " 个模型配置引用，不能删除");
        }
        if (providerMapper.deleteById(id) != 1) {
            throw new IllegalStateException("删除供应商失败");
        }
    }

    /** 模型保存时解析供应商，并校验供应商类型是否适配该类模型。 */
    public AiModelProvider requireUsable(Long providerId, Set<String> supportedTypes, String modelKind) {
        if (providerId == null) {
            throw new BizException("请选择" + modelKind + "所属供应商");
        }
        AiModelProvider provider = requireProvider(providerId);
        if (!supportedTypes.contains(nullToEmpty(provider.getProviderType()).toLowerCase(Locale.ROOT))) {
            throw new BizException("供应商“" + provider.getName() + "”的提供方类型不支持" + modelKind);
        }
        return provider;
    }

    public AiModelProvider requireProvider(Long id) {
        if (id == null) {
            throw new BizException("供应商不存在");
        }
        AiModelProvider provider = providerMapper.selectById(id);
        if (provider == null) {
            throw new BizException("供应商不存在");
        }
        return provider;
    }

    public Map<Long, String> namesByIds(Collection<Long> ids) {
        Set<Long> unique = new LinkedHashSet<>();
        for (Long id : ids) {
            if (id != null) unique.add(id);
        }
        if (unique.isEmpty()) {
            return new HashMap<>();
        }
        Map<Long, String> names = new HashMap<>();
        for (AiModelProvider provider : providerMapper.selectList(
                new LambdaQueryWrapper<AiModelProvider>().in(AiModelProvider::getId, unique))) {
            names.put(provider.getId(), provider.getName());
        }
        return names;
    }

    private void ensureTypeMatchesBoundModels(String providerType, Long providerId) {
        if (!CHAT_PROVIDER_TYPES.contains(providerType) && chatModelCount(providerId) > 0) {
            throw new BizException("该供应商已绑定聊天模型，提供方类型仅支持 openai、vllm 或 ollama");
        }
        if (!VECTOR_PROVIDER_TYPES.contains(providerType) && vectorModelCount(providerId) > 0) {
            throw new BizException("该供应商已绑定向量模型，提供方类型仅支持 openai 或 ollama");
        }
        if (!RERANK_PROVIDER_TYPES.contains(providerType) && rerankModelCount(providerId) > 0) {
            throw new BizException("该供应商已绑定重排模型，提供方类型仅支持 openai、dashscope、voyage、jina、cohere 或 siliconflow");
        }
        if (!TTS_PROVIDER_TYPES.contains(providerType) && ttsModelCount(providerId) > 0) {
            throw new BizException("该供应商已绑定 TTS 模型，提供方类型仅支持 openai、dashscope、siliconflow 或 audio.cpp");
        }
        if (!ASR_PROVIDER_TYPES.contains(providerType) && asrModelCount(providerId) > 0) {
            throw new BizException("该供应商已绑定 ASR 模型，提供方类型仅支持 openai、dashscope、siliconflow 或 audio.cpp");
        }
    }

    /** 供应商的连接信息（类型、地址、API Key）变更后同步到已绑定的模型，并刷新运行时配置。 */
    private void syncBoundModels(AiModelProvider provider, String previousApiKey) {
        LocalDateTime now = LocalDateTime.now();
        String nextApiKey = nullToEmpty(provider.getApiKey());
        for (AiRagChatModel model : chatModelMapper.selectList(new LambdaQueryWrapper<AiRagChatModel>()
                .eq(AiRagChatModel::getProviderId, provider.getId()))) {
            model.setChatProvider(provider.getProviderType());
            model.setChatBaseUrl(provider.getBaseUrl());
            model.setApiKey(inheritedKey(model.getApiKey(), previousApiKey, nextApiKey));
            model.setUpdateTime(now);
            if (chatModelMapper.updateById(model) != 1) {
                throw new IllegalStateException("同步聊天模型供应商配置失败");
            }
            ragConfigService.refreshSelectedChatModel(model.getId());
        }
        for (AiRagVectorModel model : vectorModelMapper.selectList(new LambdaQueryWrapper<AiRagVectorModel>()
                .eq(AiRagVectorModel::getProviderId, provider.getId()))) {
            model.setEmbeddingProvider(provider.getProviderType());
            model.setEmbeddingBaseUrl(provider.getBaseUrl());
            model.setApiKey(inheritedKey(model.getApiKey(), previousApiKey, nextApiKey));
            model.setUpdateTime(now);
            if (vectorModelMapper.updateById(model) != 1) {
                throw new IllegalStateException("同步向量模型供应商配置失败");
            }
            ragConfigService.refreshSelectedVectorModel(model.getId());
        }
        for (AiRagRerankModel model : rerankModelMapper.selectList(new LambdaQueryWrapper<AiRagRerankModel>()
                .eq(AiRagRerankModel::getProviderId, provider.getId()))) {
            model.setRerankProvider(provider.getProviderType());
            model.setRerankBaseUrl(provider.getBaseUrl());
            model.setApiKey(inheritedKey(model.getApiKey(), previousApiKey, nextApiKey));
            model.setUpdateTime(now);
            if (rerankModelMapper.updateById(model) != 1) {
                throw new IllegalStateException("同步重排模型供应商配置失败");
            }
        }
        for (AiTtsModel model : ttsModelMapper.selectList(new LambdaQueryWrapper<AiTtsModel>()
                .eq(AiTtsModel::getProviderId, provider.getId()))) {
            model.setTtsProvider(provider.getProviderType());
            model.setTtsBaseUrl(provider.getBaseUrl());
            model.setApiKey(inheritedKey(model.getApiKey(), previousApiKey, nextApiKey));
            model.setUpdateTime(now);
            if (ttsModelMapper.updateById(model) != 1) {
                throw new IllegalStateException("同步 TTS 模型供应商配置失败");
            }
        }
        for (AiAsrModel model : asrModelMapper.selectList(new LambdaQueryWrapper<AiAsrModel>()
                .eq(AiAsrModel::getProviderId, provider.getId()))) {
            model.setAsrProvider(provider.getProviderType());
            model.setAsrBaseUrl(provider.getBaseUrl());
            model.setApiKey(inheritedKey(model.getApiKey(), previousApiKey, nextApiKey));
            model.setUpdateTime(now);
            if (asrModelMapper.updateById(model) != 1) {
                throw new IllegalStateException("同步 ASR 模型供应商配置失败");
            }
        }
        for (AiMusicProtocol protocol : musicProtocolMapper.selectList(new LambdaQueryWrapper<AiMusicProtocol>()
                .eq(AiMusicProtocol::getProviderId, provider.getId()))) {
            protocol.setBaseUrl(provider.getBaseUrl());
            protocol.setApiKey(inheritedKey(protocol.getApiKey(), previousApiKey, nextApiKey));
            protocol.setUpdateTime(now);
            if (musicProtocolMapper.updateById(protocol) != 1) {
                throw new IllegalStateException("同步音乐生成模型供应商配置失败");
            }
        }
    }

    /** 模型自身没有单独配置 API Key（与供应商原密钥一致）时，跟随供应商的新密钥。 */
    private static String inheritedKey(String modelApiKey, String previousProviderKey, String nextProviderKey) {
        return Objects.equals(nullToEmpty(modelApiKey), previousProviderKey) ? nextProviderKey : modelApiKey;
    }

    private long boundModelCount(Long providerId) {
        return chatModelCount(providerId) + vectorModelCount(providerId) + rerankModelCount(providerId)
                + ttsModelCount(providerId) + asrModelCount(providerId) + musicProtocolCount(providerId);
    }

    private long chatModelCount(Long providerId) {
        return chatModelMapper.selectCount(new LambdaQueryWrapper<AiRagChatModel>()
                .eq(AiRagChatModel::getProviderId, providerId));
    }

    private long vectorModelCount(Long providerId) {
        return vectorModelMapper.selectCount(new LambdaQueryWrapper<AiRagVectorModel>()
                .eq(AiRagVectorModel::getProviderId, providerId));
    }

    private long rerankModelCount(Long providerId) {
        return rerankModelMapper.selectCount(new LambdaQueryWrapper<AiRagRerankModel>()
                .eq(AiRagRerankModel::getProviderId, providerId));
    }

    private long ttsModelCount(Long providerId) {
        return ttsModelMapper.selectCount(new LambdaQueryWrapper<AiTtsModel>()
                .eq(AiTtsModel::getProviderId, providerId));
    }

    private long asrModelCount(Long providerId) {
        return asrModelMapper.selectCount(new LambdaQueryWrapper<AiAsrModel>()
                .eq(AiAsrModel::getProviderId, providerId));
    }

    private long musicProtocolCount(Long providerId) {
        return musicProtocolMapper.selectCount(new LambdaQueryWrapper<AiMusicProtocol>()
                .eq(AiMusicProtocol::getProviderId, providerId));
    }

    private void fillUsageCounts(List<ModelProviderDtos.Response> responses) {
        if (responses.isEmpty()) {
            return;
        }
        Set<Long> ids = new LinkedHashSet<>();
        for (ModelProviderDtos.Response response : responses) {
            ids.add(response.getId());
        }
        Map<Long, Integer> chatCounts = usageCounts(chatModelMapper, ids);
        Map<Long, Integer> vectorCounts = usageCounts(vectorModelMapper, ids);
        Map<Long, Integer> rerankCounts = usageCounts(rerankModelMapper, ids);
        Map<Long, Integer> ttsCounts = usageCounts(ttsModelMapper, ids);
        Map<Long, Integer> asrCounts = usageCounts(asrModelMapper, ids);
        Map<Long, Integer> musicCounts = usageCounts(musicProtocolMapper, ids);
        for (ModelProviderDtos.Response response : responses) {
            response.setChatModelCount(chatCounts.getOrDefault(response.getId(), 0));
            response.setVectorModelCount(vectorCounts.getOrDefault(response.getId(), 0));
            response.setRerankModelCount(rerankCounts.getOrDefault(response.getId(), 0));
            response.setTtsModelCount(ttsCounts.getOrDefault(response.getId(), 0));
            response.setAsrModelCount(asrCounts.getOrDefault(response.getId(), 0));
            response.setMusicModelCount(musicCounts.getOrDefault(response.getId(), 0));
        }
    }

    private <T> Map<Long, Integer> usageCounts(BaseMapper<T> mapper, Collection<Long> providerIds) {
        Map<Long, Integer> counts = new HashMap<>();
        QueryWrapper<T> wrapper = new QueryWrapper<>();
        wrapper.select("provider_id AS provider_id", "COUNT(*) AS total")
                .in("provider_id", providerIds)
                .groupBy("provider_id");
        for (Map<String, Object> row : mapper.selectMaps(wrapper)) {
            Object providerId = columnValue(row, "provider_id");
            Object total = columnValue(row, "total");
            if (providerId instanceof Number id && total instanceof Number count) {
                counts.put(id.longValue(), count.intValue());
            }
        }
        return counts;
    }

    /** 不同驱动返回的列标签大小写可能不同，这里按忽略大小写取值。 */
    private static Object columnValue(Map<String, Object> row, String column) {
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(column)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private ModelProviderDtos.Response responseWithUsage(AiModelProvider provider) {
        ModelProviderDtos.Response response = toResponse(provider);
        fillUsageCounts(List.of(response));
        return response;
    }

    private void ensureUniqueName(String name, Long excludedId) {
        LambdaQueryWrapper<AiModelProvider> query = new LambdaQueryWrapper<AiModelProvider>()
                .eq(AiModelProvider::getName, name.trim());
        if (excludedId != null) {
            query.ne(AiModelProvider::getId, excludedId);
        }
        if (providerMapper.selectCount(query) > 0) {
            throw new BizException("供应商名称已存在");
        }
    }

    private static void validate(ModelProviderDtos.Request request) {
        if (request == null || !StringUtils.hasText(request.getName())
                || !StringUtils.hasText(request.getProviderType())
                || !StringUtils.hasText(request.getBaseUrl())) {
            throw new BizException("供应商名称、提供方类型和服务地址不能为空");
        }
        String providerType = normalizeType(request.getProviderType());
        if (!SUPPORTED_PROVIDER_TYPES.contains(providerType)) {
            throw new BizException("供应商提供方类型仅支持 " + String.join("、", SUPPORTED_PROVIDER_TYPES));
        }
        String baseUrl = request.getBaseUrl().trim();
        try {
            URI uri = URI.create(baseUrl);
            if (!Set.of("http", "https").contains(uri.getScheme())
                    || !StringUtils.hasText(uri.getHost())
                    || uri.getUserInfo() != null) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException e) {
            throw new BizException("供应商服务地址必须是有效的 HTTP 或 HTTPS URL");
        }
        if (request.getName().trim().length() > 128
                || baseUrl.length() > 512
                || (request.getRemark() != null && request.getRemark().trim().length() > 512)
                || (request.getApiKey() != null && request.getApiKey().length() > 1024)) {
            throw new BizException("供应商名称、服务地址、备注或 API Key 长度超出限制");
        }
    }

    private static String normalizeType(String providerType) {
        return providerType == null ? "" : providerType.trim().toLowerCase(Locale.ROOT);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static ModelProviderDtos.Response toResponse(AiModelProvider provider) {
        ModelProviderDtos.Response response = new ModelProviderDtos.Response();
        response.setId(provider.getId());
        response.setName(provider.getName());
        response.setProviderType(provider.getProviderType());
        response.setBaseUrl(provider.getBaseUrl());
        response.setApiKeyConfigured(StringUtils.hasText(provider.getApiKey()));
        response.setRemark(provider.getRemark());
        return response;
    }

    private static long safeCurrent(long current) {
        return Math.max(1, current);
    }

    private static long safeSize(long size) {
        return Math.min(100, Math.max(1, size));
    }
}
