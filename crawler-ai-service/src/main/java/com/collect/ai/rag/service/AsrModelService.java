package com.collect.ai.rag.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.collect.ai.entity.AiAsrModel;
import com.collect.ai.entity.AiModelProvider;
import com.collect.ai.mapper.AiAsrModelMapper;
import com.collect.ai.rag.dto.AsrModelRequest;
import com.collect.ai.rag.dto.AsrModelResponse;
import com.collect.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 语音识别（ASR）模型配置管理；服务地址、提供方类型和默认 API Key 来自所选供应商。 */
@Service
@RequiredArgsConstructor
public class AsrModelService {

    private final AiAsrModelMapper asrModelMapper;
    private final ModelProviderService providerService;

    public List<AsrModelResponse> list() {
        return toResponses(asrModelMapper.selectList(
                new LambdaQueryWrapper<AiAsrModel>().orderByAsc(AiAsrModel::getId)));
    }

    public IPage<AsrModelResponse> page(long current, long size, String keyword,
                                        String provider, String apiKeyStatus, Long providerId) {
        LambdaQueryWrapper<AiAsrModel> query = new LambdaQueryWrapper<AiAsrModel>()
                .and(StringUtils.hasText(keyword), wrapper -> wrapper
                        .like(AiAsrModel::getName, keyword.trim())
                        .or().like(AiAsrModel::getAsrModel, keyword.trim())
                        .or().like(AiAsrModel::getAsrBaseUrl, keyword.trim()))
                .eq(StringUtils.hasText(provider), AiAsrModel::getAsrProvider, provider)
                .eq(providerId != null, AiAsrModel::getProviderId, providerId)
                .orderByAsc(AiAsrModel::getId);
        if ("configured".equals(apiKeyStatus)) {
            query.isNotNull(AiAsrModel::getApiKey).ne(AiAsrModel::getApiKey, "");
        } else if ("unconfigured".equals(apiKeyStatus)) {
            query.and(wrapper -> wrapper.isNull(AiAsrModel::getApiKey)
                    .or().eq(AiAsrModel::getApiKey, ""));
        }
        IPage<AiAsrModel> records =
                asrModelMapper.selectPage(new Page<>(safeCurrent(current), safeSize(size)), query);
        Map<Long, String> providerNames = providerNames(records.getRecords());
        return records.convert(model -> toResponse(model, providerNames));
    }

    public String getApiKey(Long id) {
        return requireModel(id).getApiKey();
    }

    @Transactional
    public void updateApiKey(Long id, String apiKey) {
        validateApiKey(apiKey);
        AiAsrModel model = requireModel(id);
        model.setApiKey(apiKey == null ? "" : apiKey.trim());
        model.setUpdateTime(LocalDateTime.now());
        if (asrModelMapper.updateById(model) != 1) {
            throw new IllegalStateException("保存 ASR 模型 API Key 失败");
        }
    }

    @Transactional
    public AsrModelResponse create(AsrModelRequest request) {
        validate(request);
        ensureUniqueName(request.getName(), null);
        AiModelProvider provider = providerService.requireUsable(request.getProviderId(),
                ModelProviderService.ASR_PROVIDER_TYPES, "ASR 模型");
        AiAsrModel model = new AiAsrModel();
        copyRequest(request, model, provider);
        model.setApiKey(StringUtils.hasText(request.getApiKey())
                ? request.getApiKey().trim() : nullToEmpty(provider.getApiKey()));
        model.setCreateTime(LocalDateTime.now());
        model.setUpdateTime(model.getCreateTime());
        if (asrModelMapper.insert(model) != 1) {
            throw new IllegalStateException("创建 ASR 模型失败");
        }
        return toResponse(model, providerNames(List.of(model)));
    }

    @Transactional
    public AsrModelResponse update(Long id, AsrModelRequest request) {
        validate(request);
        AiAsrModel model = requireModel(id);
        ensureUniqueName(request.getName(), id);
        AiModelProvider provider = providerService.requireUsable(request.getProviderId(),
                ModelProviderService.ASR_PROVIDER_TYPES, "ASR 模型");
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
        if (asrModelMapper.updateById(model) != 1) {
            throw new IllegalStateException("保存 ASR 模型失败");
        }
        return toResponse(model, providerNames(List.of(model)));
    }

    @Transactional
    public void delete(Long id) {
        requireModel(id);
        if (asrModelMapper.deleteById(id) != 1) {
            throw new IllegalStateException("删除 ASR 模型失败");
        }
    }

    private AiAsrModel requireModel(Long id) {
        AiAsrModel model = asrModelMapper.selectById(id);
        if (model == null) {
            throw new BizException("ASR 模型不存在");
        }
        return model;
    }

    private void ensureUniqueName(String name, Long excludedId) {
        LambdaQueryWrapper<AiAsrModel> query = new LambdaQueryWrapper<AiAsrModel>()
                .eq(AiAsrModel::getName, name.trim());
        if (excludedId != null) {
            query.ne(AiAsrModel::getId, excludedId);
        }
        if (asrModelMapper.selectCount(query) > 0) {
            throw new BizException("ASR 模型配置名称已存在");
        }
    }

    private static void copyRequest(AsrModelRequest request, AiAsrModel model,
                                    AiModelProvider provider) {
        model.setName(request.getName().trim());
        model.setProviderId(provider.getId());
        model.setAsrProvider(provider.getProviderType());
        model.setAsrBaseUrl(provider.getBaseUrl());
        model.setAsrModel(request.getAsrModel().trim());
    }

    private static void validate(AsrModelRequest request) {
        if (request == null || !StringUtils.hasText(request.getName())
                || request.getProviderId() == null
                || !StringUtils.hasText(request.getAsrModel())) {
            throw new BizException("ASR 模型名称、供应商和模型名称不能为空");
        }
        if (request.getName().trim().length() > 128
                || request.getAsrModel().trim().length() > 128) {
            throw new BizException("ASR 模型字段长度超出限制");
        }
        validateApiKey(request.getApiKey());
    }

    private static void validateApiKey(String apiKey) {
        if (apiKey != null && apiKey.length() > 1024) {
            throw new BizException("API Key 长度不能超过 1024 个字符");
        }
    }

    private List<AsrModelResponse> toResponses(List<AiAsrModel> models) {
        Map<Long, String> providerNames = providerNames(models);
        return models.stream().map(model -> toResponse(model, providerNames)).toList();
    }

    private Map<Long, String> providerNames(List<AiAsrModel> models) {
        return providerService.namesByIds(models.stream().map(AiAsrModel::getProviderId).toList());
    }

    private static AsrModelResponse toResponse(AiAsrModel model, Map<Long, String> providerNames) {
        AsrModelResponse response = new AsrModelResponse();
        response.setId(model.getId());
        response.setName(model.getName());
        response.setProviderId(model.getProviderId());
        response.setProviderName(providerName(providerNames, model.getProviderId()));
        response.setAsrProvider(model.getAsrProvider());
        response.setAsrBaseUrl(model.getAsrBaseUrl());
        response.setAsrModel(model.getAsrModel());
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