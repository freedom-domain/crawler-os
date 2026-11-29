package com.collect.ai.rag.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.collect.ai.entity.AiKnowledgeBase;
import com.collect.ai.entity.AiModelProvider;
import com.collect.ai.entity.AiRagRerankModel;
import com.collect.ai.mapper.AiKnowledgeBaseMapper;
import com.collect.ai.mapper.AiRagRerankModelMapper;
import com.collect.ai.rag.dto.RerankModelRequest;
import com.collect.ai.rag.dto.RerankModelResponse;
import com.collect.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 重排模型配置管理；服务地址、提供方类型和默认 API Key 来自所选供应商。 */
@Service
@RequiredArgsConstructor
public class RerankModelService {

    private final AiRagRerankModelMapper rerankModelMapper;
    private final AiKnowledgeBaseMapper knowledgeBaseMapper;
    private final ModelProviderService providerService;

    public List<RerankModelResponse> list() {
        return toResponses(rerankModelMapper.selectList(
                new LambdaQueryWrapper<AiRagRerankModel>().orderByAsc(AiRagRerankModel::getId)));
    }

    public IPage<RerankModelResponse> page(long current, long size, String keyword,
                                           String provider, String apiKeyStatus, Long providerId) {
        LambdaQueryWrapper<AiRagRerankModel> query = new LambdaQueryWrapper<AiRagRerankModel>()
                .and(StringUtils.hasText(keyword), wrapper -> wrapper
                        .like(AiRagRerankModel::getName, keyword.trim())
                        .or().like(AiRagRerankModel::getRerankModel, keyword.trim())
                        .or().like(AiRagRerankModel::getRerankBaseUrl, keyword.trim()))
                .eq(StringUtils.hasText(provider), AiRagRerankModel::getRerankProvider, provider)
                .eq(providerId != null, AiRagRerankModel::getProviderId, providerId)
                .orderByAsc(AiRagRerankModel::getId);
        if ("configured".equals(apiKeyStatus)) {
            query.isNotNull(AiRagRerankModel::getApiKey).ne(AiRagRerankModel::getApiKey, "");
        } else if ("unconfigured".equals(apiKeyStatus)) {
            query.and(wrapper -> wrapper.isNull(AiRagRerankModel::getApiKey)
                    .or().eq(AiRagRerankModel::getApiKey, ""));
        }
        IPage<AiRagRerankModel> records =
                rerankModelMapper.selectPage(new Page<>(safeCurrent(current), safeSize(size)), query);
        Map<Long, String> providerNames = providerNames(records.getRecords());
        return records.convert(model -> toResponse(model, providerNames));
    }

    public String getApiKey(Long id) {
        return requireModel(id).getApiKey();
    }

    @Transactional
    public void updateApiKey(Long id, String apiKey) {
        validateApiKey(apiKey);
        AiRagRerankModel model = requireModel(id);
        model.setApiKey(apiKey == null ? "" : apiKey.trim());
        model.setUpdateTime(LocalDateTime.now());
        if (rerankModelMapper.updateById(model) != 1) {
            throw new IllegalStateException("保存重排模型 API Key 失败");
        }
    }

    @Transactional
    public RerankModelResponse create(RerankModelRequest request) {
        validate(request);
        ensureUniqueName(request.getName(), null);
        AiModelProvider provider = providerService.requireUsable(request.getProviderId(),
                ModelProviderService.RERANK_PROVIDER_TYPES, "重排模型");
        AiRagRerankModel model = new AiRagRerankModel();
        copyRequest(request, model, provider);
        model.setApiKey(StringUtils.hasText(request.getApiKey())
                ? request.getApiKey().trim() : nullToEmpty(provider.getApiKey()));
        model.setCreateTime(LocalDateTime.now());
        model.setUpdateTime(model.getCreateTime());
        if (rerankModelMapper.insert(model) != 1) {
            throw new IllegalStateException("创建重排模型失败");
        }
        return toResponse(model, providerNames(List.of(model)));
    }

    @Transactional
    public RerankModelResponse update(Long id, RerankModelRequest request) {
        validate(request);
        AiRagRerankModel model = requireModel(id);
        ensureUniqueName(request.getName(), id);
        AiModelProvider provider = providerService.requireUsable(request.getProviderId(),
                ModelProviderService.RERANK_PROVIDER_TYPES, "重排模型");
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
        if (rerankModelMapper.updateById(model) != 1) {
            throw new IllegalStateException("保存重排模型失败");
        }
        return toResponse(model, providerNames(List.of(model)));
    }

    @Transactional
    public void delete(Long id) {
        requireModel(id);
        if (knowledgeBaseMapper.selectCount(new LambdaQueryWrapper<AiKnowledgeBase>()
                .eq(AiKnowledgeBase::getRerankModelId, id)) > 0) {
            throw new BizException("该重排模型正被知识库引用，不能删除");
        }
        if (rerankModelMapper.deleteById(id) != 1) {
            throw new IllegalStateException("删除重排模型失败");
        }
    }

    private AiRagRerankModel requireModel(Long id) {
        AiRagRerankModel model = rerankModelMapper.selectById(id);
        if (model == null) {
            throw new BizException("重排模型不存在");
        }
        return model;
    }

    private void ensureUniqueName(String name, Long excludedId) {
        LambdaQueryWrapper<AiRagRerankModel> query = new LambdaQueryWrapper<AiRagRerankModel>()
                .eq(AiRagRerankModel::getName, name.trim());
        if (excludedId != null) {
            query.ne(AiRagRerankModel::getId, excludedId);
        }
        if (rerankModelMapper.selectCount(query) > 0) {
            throw new BizException("重排模型配置名称已存在");
        }
    }

    private static void copyRequest(RerankModelRequest request, AiRagRerankModel model,
                                    AiModelProvider provider) {
        model.setName(request.getName().trim());
        model.setProviderId(provider.getId());
        model.setRerankProvider(provider.getProviderType());
        model.setRerankBaseUrl(provider.getBaseUrl());
        model.setRerankModel(request.getRerankModel().trim());
    }

    private static void validate(RerankModelRequest request) {
        if (request == null || !StringUtils.hasText(request.getName())
                || request.getProviderId() == null
                || !StringUtils.hasText(request.getRerankModel())) {
            throw new BizException("重排模型名称、供应商和模型名称不能为空");
        }
        if (request.getName().trim().length() > 128
                || request.getRerankModel().trim().length() > 128) {
            throw new BizException("重排模型字段长度超出限制");
        }
        validateApiKey(request.getApiKey());
    }

    private static void validateApiKey(String apiKey) {
        if (apiKey != null && apiKey.length() > 1024) {
            throw new BizException("API Key 长度不能超过 1024 个字符");
        }
    }

    private List<RerankModelResponse> toResponses(List<AiRagRerankModel> models) {
        Map<Long, String> providerNames = providerNames(models);
        return models.stream().map(model -> toResponse(model, providerNames)).toList();
    }

    private Map<Long, String> providerNames(List<AiRagRerankModel> models) {
        return providerService.namesByIds(models.stream().map(AiRagRerankModel::getProviderId).toList());
    }

    private static RerankModelResponse toResponse(AiRagRerankModel model, Map<Long, String> providerNames) {
        RerankModelResponse response = new RerankModelResponse();
        response.setId(model.getId());
        response.setName(model.getName());
        response.setProviderId(model.getProviderId());
        response.setProviderName(providerName(providerNames, model.getProviderId()));
        response.setRerankProvider(model.getRerankProvider());
        response.setRerankBaseUrl(model.getRerankBaseUrl());
        response.setRerankModel(model.getRerankModel());
        response.setApiKeyConfigured(StringUtils.hasText(model.getApiKey()));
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
