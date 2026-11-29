package com.collect.ai.rag.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.collect.ai.entity.AiModelProvider;
import com.collect.ai.entity.AiRagConfig;
import com.collect.ai.entity.AiRagVectorModel;
import com.collect.ai.mapper.AiRagConfigMapper;
import com.collect.ai.mapper.AiRagVectorModelMapper;
import com.collect.ai.rag.dto.VectorModelRequest;
import com.collect.ai.rag.dto.VectorModelResponse;
import com.collect.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 向量模型配置管理；Embedding 地址、提供方类型和默认 API Key 来自所选供应商。 */
@Service
@RequiredArgsConstructor
public class VectorModelService {

    private final AiRagVectorModelMapper vectorModelMapper;
    private final AiRagConfigMapper configMapper;
    private final RagConfigService ragConfigService;
    private final ModelProviderService providerService;

    public List<VectorModelResponse> list() {
        return toResponses(vectorModelMapper.selectList(
                new LambdaQueryWrapper<AiRagVectorModel>().orderByAsc(AiRagVectorModel::getId)));
    }

    public IPage<VectorModelResponse> page(long current, long size, String keyword,
                                           String provider, String apiKeyStatus, Long providerId) {
        LambdaQueryWrapper<AiRagVectorModel> query = new LambdaQueryWrapper<AiRagVectorModel>()
                .and(StringUtils.hasText(keyword), wrapper -> wrapper
                        .like(AiRagVectorModel::getName, keyword.trim())
                        .or().like(AiRagVectorModel::getEmbeddingModel, keyword.trim())
                        .or().like(AiRagVectorModel::getEmbeddingBaseUrl, keyword.trim()))
                .eq(StringUtils.hasText(provider), AiRagVectorModel::getEmbeddingProvider, provider)
                .eq(providerId != null, AiRagVectorModel::getProviderId, providerId)
                .orderByAsc(AiRagVectorModel::getId);
        if ("configured".equals(apiKeyStatus)) {
            query.isNotNull(AiRagVectorModel::getApiKey).ne(AiRagVectorModel::getApiKey, "");
        } else if ("unconfigured".equals(apiKeyStatus)) {
            query.and(wrapper -> wrapper.isNull(AiRagVectorModel::getApiKey)
                    .or().eq(AiRagVectorModel::getApiKey, ""));
        }
        IPage<AiRagVectorModel> records =
                vectorModelMapper.selectPage(new Page<>(safeCurrent(current), safeSize(size)), query);
        Map<Long, String> providerNames = providerNames(records.getRecords());
        return records.convert(model -> toResponse(model, providerNames));
    }

    public String getApiKey(Long id) {
        return requireModel(id).getApiKey();
    }

    @Transactional
    public void updateApiKey(Long id, String apiKey) {
        if (apiKey != null && apiKey.length() > 1024) {
            throw new BizException("API Key 长度不能超过 1024 个字符");
        }
        AiRagVectorModel model = requireModel(id);
        model.setApiKey(apiKey == null ? "" : apiKey.trim());
        model.setUpdateTime(LocalDateTime.now());
        if (vectorModelMapper.updateById(model) != 1) {
            throw new IllegalStateException("保存向量模型 API Key 失败");
        }
        ragConfigService.refreshSelectedVectorModel(id);
    }

    @Transactional
    public VectorModelResponse create(VectorModelRequest request) {
        validate(request);
        ensureUniqueName(request.getName(), null);
        AiModelProvider provider = providerService.requireUsable(request.getProviderId(),
                ModelProviderService.VECTOR_PROVIDER_TYPES, "向量模型");
        AiRagVectorModel model = new AiRagVectorModel();
        copyRequest(request, model, provider);
        model.setApiKey(StringUtils.hasText(request.getApiKey())
                ? request.getApiKey().trim() : nullToEmpty(provider.getApiKey()));
        model.setCreateTime(LocalDateTime.now());
        model.setUpdateTime(model.getCreateTime());
        if (vectorModelMapper.insert(model) != 1) {
            throw new IllegalStateException("创建向量模型失败");
        }
        return toResponse(model, providerNames(List.of(model)));
    }

    @Transactional
    public VectorModelResponse update(Long id, VectorModelRequest request) {
        validate(request);
        AiRagVectorModel model = requireModel(id);
        ensureUniqueName(request.getName(), id);
        AiModelProvider provider = providerService.requireUsable(request.getProviderId(),
                ModelProviderService.VECTOR_PROVIDER_TYPES, "向量模型");
        AiRagVectorModel previous = copy(model);
        boolean providerChanged = !Objects.equals(model.getProviderId(), provider.getId());
        copyRequest(request, model, provider);
        if (Boolean.TRUE.equals(request.getClearApiKey())) {
            model.setApiKey("");
        } else if (StringUtils.hasText(request.getApiKey())) {
            model.setApiKey(request.getApiKey().trim());
        } else if (providerChanged) {
            model.setApiKey(nullToEmpty(provider.getApiKey()));
        }
        model.setUpdateTime(LocalDateTime.now());
        if (vectorModelMapper.updateById(model) != 1) {
            throw new IllegalStateException("保存向量模型失败");
        }
        try {
            ragConfigService.refreshSelectedVectorModel(id);
        } catch (RuntimeException e) {
            vectorModelMapper.updateById(previous);
            throw e;
        }
        return toResponse(model, providerNames(List.of(model)));
    }

    @Transactional
    public void delete(Long id) {
        requireModel(id);
        Long references = configMapper.selectCount(new LambdaQueryWrapper<AiRagConfig>()
                .eq(AiRagConfig::getVectorModelId, id));
        if (references > 0) {
            throw new BizException("该向量模型正被 AI 配置引用，不能删除");
        }
        if (vectorModelMapper.deleteById(id) != 1) {
            throw new IllegalStateException("删除向量模型失败");
        }
    }

    private AiRagVectorModel requireModel(Long id) {
        AiRagVectorModel model = vectorModelMapper.selectById(id);
        if (model == null) {
            throw new BizException("向量模型不存在");
        }
        return model;
    }

    private void ensureUniqueName(String name, Long excludedId) {
        LambdaQueryWrapper<AiRagVectorModel> query = new LambdaQueryWrapper<AiRagVectorModel>()
                .eq(AiRagVectorModel::getName, name.trim());
        if (excludedId != null) {
            query.ne(AiRagVectorModel::getId, excludedId);
        }
        if (vectorModelMapper.selectCount(query) > 0) {
            throw new BizException("向量模型配置名称已存在");
        }
    }

    private void copyRequest(VectorModelRequest request, AiRagVectorModel model, AiModelProvider provider) {
        model.setName(request.getName().trim());
        model.setProviderId(provider.getId());
        model.setEmbeddingProvider(provider.getProviderType());
        model.setEmbeddingBaseUrl(provider.getBaseUrl());
        model.setEmbeddingModel(request.getEmbeddingModel().trim());
        model.setDimensions(request.getDimensions());
        model.setTopK(request.getTopK());
        model.setMaxTokens(request.getMaxTokens());
    }

    private static void validate(VectorModelRequest request) {
        if (request == null || !StringUtils.hasText(request.getName())
                || request.getProviderId() == null
                || !StringUtils.hasText(request.getEmbeddingModel())) {
            throw new BizException("向量模型名称、供应商和模型名称不能为空");
        }
        if (request.getName().trim().length() > 128
                || request.getEmbeddingModel().trim().length() > 128
                || (request.getApiKey() != null && request.getApiKey().length() > 1024)) {
            throw new BizException("向量模型字段长度超出限制");
        }
        if (request.getDimensions() == null || request.getDimensions() < 1
                || request.getDimensions() > 65536
                || request.getTopK() == null || request.getTopK() < 1 || request.getTopK() > 20) {
            throw new BizException("向量维度或 Top K 不合法");
        }
        if (request.getMaxTokens() != null
                && (request.getMaxTokens() < 1 || request.getMaxTokens() > 1048576)) {
            throw new BizException("最大 Token 数范围为 1–1048576");
        }
    }

    private static AiRagVectorModel copy(AiRagVectorModel source) {
        AiRagVectorModel copy = new AiRagVectorModel();
        copy.setId(source.getId());
        copy.setName(source.getName());
        copy.setProviderId(source.getProviderId());
        copy.setEmbeddingProvider(source.getEmbeddingProvider());
        copy.setEmbeddingBaseUrl(source.getEmbeddingBaseUrl());
        copy.setEmbeddingModel(source.getEmbeddingModel());
        copy.setApiKey(source.getApiKey());
        copy.setDimensions(source.getDimensions());
        copy.setTopK(source.getTopK());
        copy.setMaxTokens(source.getMaxTokens());
        copy.setCreateTime(source.getCreateTime());
        copy.setUpdateTime(source.getUpdateTime());
        return copy;
    }

    private List<VectorModelResponse> toResponses(List<AiRagVectorModel> models) {
        Map<Long, String> providerNames = providerNames(models);
        return models.stream().map(model -> toResponse(model, providerNames)).toList();
    }

    private Map<Long, String> providerNames(List<AiRagVectorModel> models) {
        return providerService.namesByIds(models.stream().map(AiRagVectorModel::getProviderId).toList());
    }

    private static VectorModelResponse toResponse(AiRagVectorModel model, Map<Long, String> providerNames) {
        VectorModelResponse response = new VectorModelResponse();
        response.setId(model.getId());
        response.setName(model.getName());
        response.setProviderId(model.getProviderId());
        response.setProviderName(providerName(providerNames, model.getProviderId()));
        response.setEmbeddingProvider(model.getEmbeddingProvider());
        response.setEmbeddingBaseUrl(model.getEmbeddingBaseUrl());
        response.setEmbeddingModel(model.getEmbeddingModel());
        response.setApiKeyConfigured(StringUtils.hasText(model.getApiKey()));
        response.setDimensions(model.getDimensions());
        response.setTopK(model.getTopK());
        response.setMaxTokens(model.getMaxTokens());
        return response;
    }

    private static String providerName(Map<Long, String> providerNames, Long providerId) {
        return providerId == null ? null : providerNames.get(providerId);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static long safeCurrent(long current) {
        return Math.max(1, current);
    }

    private static long safeSize(long size) {
        return Math.min(100, Math.max(1, size));
    }
}
