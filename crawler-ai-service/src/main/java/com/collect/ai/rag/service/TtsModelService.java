package com.collect.ai.rag.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.collect.ai.entity.AiModelProvider;
import com.collect.ai.entity.AiTtsModel;
import com.collect.ai.mapper.AiTtsModelMapper;
import com.collect.ai.rag.dto.TtsModelRequest;
import com.collect.ai.rag.dto.TtsModelResponse;
import com.collect.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 语音合成（TTS）模型配置管理；服务地址、提供方类型和默认 API Key 来自所选供应商。 */
@Service
@RequiredArgsConstructor
public class TtsModelService {

    private final AiTtsModelMapper ttsModelMapper;
    private final ModelProviderService providerService;

    public List<TtsModelResponse> list() {
        return toResponses(ttsModelMapper.selectList(
                new LambdaQueryWrapper<AiTtsModel>().orderByAsc(AiTtsModel::getId)));
    }

    public IPage<TtsModelResponse> page(long current, long size, String keyword,
                                        String provider, String apiKeyStatus, Long providerId) {
        LambdaQueryWrapper<AiTtsModel> query = new LambdaQueryWrapper<AiTtsModel>()
                .and(StringUtils.hasText(keyword), wrapper -> wrapper
                        .like(AiTtsModel::getName, keyword.trim())
                        .or().like(AiTtsModel::getTtsModel, keyword.trim())
                        .or().like(AiTtsModel::getTtsBaseUrl, keyword.trim()))
                .eq(StringUtils.hasText(provider), AiTtsModel::getTtsProvider, provider)
                .eq(providerId != null, AiTtsModel::getProviderId, providerId)
                .orderByAsc(AiTtsModel::getId);
        if ("configured".equals(apiKeyStatus)) {
            query.isNotNull(AiTtsModel::getApiKey).ne(AiTtsModel::getApiKey, "");
        } else if ("unconfigured".equals(apiKeyStatus)) {
            query.and(wrapper -> wrapper.isNull(AiTtsModel::getApiKey)
                    .or().eq(AiTtsModel::getApiKey, ""));
        }
        IPage<AiTtsModel> records =
                ttsModelMapper.selectPage(new Page<>(safeCurrent(current), safeSize(size)), query);
        Map<Long, String> providerNames = providerNames(records.getRecords());
        return records.convert(model -> toResponse(model, providerNames));
    }

    public String getApiKey(Long id) {
        return requireModel(id).getApiKey();
    }

    /** 供内部服务（语音合成）获取模型实体（含 API Key）；不存在时抛出业务异常。 */
    public AiTtsModel requireModelEntity(Long id) {
        return requireModel(id);
    }

    @Transactional
    public void updateApiKey(Long id, String apiKey) {
        validateApiKey(apiKey);
        AiTtsModel model = requireModel(id);
        model.setApiKey(apiKey == null ? "" : apiKey.trim());
        model.setUpdateTime(LocalDateTime.now());
        if (ttsModelMapper.updateById(model) != 1) {
            throw new IllegalStateException("保存 TTS 模型 API Key 失败");
        }
    }

    @Transactional
    public TtsModelResponse create(TtsModelRequest request) {
        validate(request);
        ensureUniqueName(request.getName(), null);
        AiModelProvider provider = providerService.requireUsable(request.getProviderId(),
                ModelProviderService.TTS_PROVIDER_TYPES, "TTS 模型");
        AiTtsModel model = new AiTtsModel();
        copyRequest(request, model, provider);
        model.setApiKey(StringUtils.hasText(request.getApiKey())
                ? request.getApiKey().trim() : nullToEmpty(provider.getApiKey()));
        model.setCreateTime(LocalDateTime.now());
        model.setUpdateTime(model.getCreateTime());
        if (ttsModelMapper.insert(model) != 1) {
            throw new IllegalStateException("创建 TTS 模型失败");
        }
        return toResponse(model, providerNames(List.of(model)));
    }

    @Transactional
    public TtsModelResponse update(Long id, TtsModelRequest request) {
        validate(request);
        AiTtsModel model = requireModel(id);
        ensureUniqueName(request.getName(), id);
        AiModelProvider provider = providerService.requireUsable(request.getProviderId(),
                ModelProviderService.TTS_PROVIDER_TYPES, "TTS 模型");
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
        if (ttsModelMapper.updateById(model) != 1) {
            throw new IllegalStateException("保存 TTS 模型失败");
        }
        return toResponse(model, providerNames(List.of(model)));
    }

    @Transactional
    public void delete(Long id) {
        requireModel(id);
        if (ttsModelMapper.deleteById(id) != 1) {
            throw new IllegalStateException("删除 TTS 模型失败");
        }
    }

    private AiTtsModel requireModel(Long id) {
        AiTtsModel model = ttsModelMapper.selectById(id);
        if (model == null) {
            throw new BizException("TTS 模型不存在");
        }
        return model;
    }

    private void ensureUniqueName(String name, Long excludedId) {
        LambdaQueryWrapper<AiTtsModel> query = new LambdaQueryWrapper<AiTtsModel>()
                .eq(AiTtsModel::getName, name.trim());
        if (excludedId != null) {
            query.ne(AiTtsModel::getId, excludedId);
        }
        if (ttsModelMapper.selectCount(query) > 0) {
            throw new BizException("TTS 模型配置名称已存在");
        }
    }

    private static void copyRequest(TtsModelRequest request, AiTtsModel model,
                                    AiModelProvider provider) {
        model.setName(request.getName().trim());
        model.setProviderId(provider.getId());
        model.setTtsProvider(provider.getProviderType());
        model.setTtsBaseUrl(provider.getBaseUrl());
        model.setTtsModel(request.getTtsModel().trim());
    }

    private static void validate(TtsModelRequest request) {
        if (request == null || !StringUtils.hasText(request.getName())
                || request.getProviderId() == null
                || !StringUtils.hasText(request.getTtsModel())) {
            throw new BizException("TTS 模型名称、供应商和模型名称不能为空");
        }
        if (request.getName().trim().length() > 128
                || request.getTtsModel().trim().length() > 128) {
            throw new BizException("TTS 模型字段长度超出限制");
        }
        validateApiKey(request.getApiKey());
    }

    private static void validateApiKey(String apiKey) {
        if (apiKey != null && apiKey.length() > 1024) {
            throw new BizException("API Key 长度不能超过 1024 个字符");
        }
    }

    private List<TtsModelResponse> toResponses(List<AiTtsModel> models) {
        Map<Long, String> providerNames = providerNames(models);
        return models.stream().map(model -> toResponse(model, providerNames)).toList();
    }

    private Map<Long, String> providerNames(List<AiTtsModel> models) {
        return providerService.namesByIds(models.stream().map(AiTtsModel::getProviderId).toList());
    }

    private static TtsModelResponse toResponse(AiTtsModel model, Map<Long, String> providerNames) {
        TtsModelResponse response = new TtsModelResponse();
        response.setId(model.getId());
        response.setName(model.getName());
        response.setProviderId(model.getProviderId());
        response.setProviderName(providerName(providerNames, model.getProviderId()));
        response.setTtsProvider(model.getTtsProvider());
        response.setTtsBaseUrl(model.getTtsBaseUrl());
        response.setTtsModel(model.getTtsModel());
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