package com.collect.ai.rag.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.collect.ai.entity.AiRagChatModel;
import com.collect.ai.entity.AiRagConfig;
import com.collect.ai.entity.AiModelProvider;
import com.collect.ai.mapper.AiRagChatModelMapper;
import com.collect.ai.mapper.AiRagConfigMapper;
import com.collect.ai.rag.dto.ChatModelRequest;
import com.collect.ai.rag.dto.ChatModelResponse;
import com.collect.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 聊天模型配置管理；服务地址、提供方类型和默认 API Key 来自所选供应商。 */
@Service
@RequiredArgsConstructor
public class ChatModelService {

    private static final int MIN_CONTEXT_LENGTH = 1024;
    private static final int MAX_CONTEXT_LENGTH = 2_000_000;
    private static final int DEFAULT_CONTEXT_LENGTH = 8192;

    private final AiRagChatModelMapper chatModelMapper;
    private final AiRagConfigMapper configMapper;
    private final RagConfigService ragConfigService;
    private final ModelProviderService providerService;

    public List<ChatModelResponse> list() {
        return toResponses(chatModelMapper.selectList(
                new LambdaQueryWrapper<AiRagChatModel>().orderByAsc(AiRagChatModel::getId)));
    }

    public IPage<ChatModelResponse> page(long current, long size, String keyword,
                                         String provider, String apiKeyStatus, Long providerId) {
        LambdaQueryWrapper<AiRagChatModel> query = new LambdaQueryWrapper<AiRagChatModel>()
                .and(StringUtils.hasText(keyword), wrapper -> wrapper
                        .like(AiRagChatModel::getName, keyword.trim())
                        .or().like(AiRagChatModel::getChatModel, keyword.trim())
                        .or().like(AiRagChatModel::getChatBaseUrl, keyword.trim()))
                .eq(StringUtils.hasText(provider), AiRagChatModel::getChatProvider, provider)
                .eq(providerId != null, AiRagChatModel::getProviderId, providerId)
                .orderByAsc(AiRagChatModel::getId);
        if ("configured".equals(apiKeyStatus)) {
            query.isNotNull(AiRagChatModel::getApiKey).ne(AiRagChatModel::getApiKey, "");
        } else if ("unconfigured".equals(apiKeyStatus)) {
            query.and(wrapper -> wrapper.isNull(AiRagChatModel::getApiKey)
                    .or().eq(AiRagChatModel::getApiKey, ""));
        }
        IPage<AiRagChatModel> records =
                chatModelMapper.selectPage(new Page<>(safeCurrent(current), safeSize(size)), query);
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
        AiRagChatModel model = requireModel(id);
        model.setApiKey(apiKey == null ? "" : apiKey.trim());
        model.setUpdateTime(LocalDateTime.now());
        if (chatModelMapper.updateById(model) != 1) {
            throw new IllegalStateException("保存聊天模型 API Key 失败");
        }
        ragConfigService.refreshSelectedChatModel(id);
    }

    @Transactional
    public ChatModelResponse create(ChatModelRequest request) {
        validate(request);
        ensureUniqueName(request.getName(), null);
        AiModelProvider provider = providerService.requireUsable(request.getProviderId(),
                ModelProviderService.CHAT_PROVIDER_TYPES, "聊天模型");
        AiRagChatModel model = fromRequest(request, provider);
        boolean makeDefault = Boolean.TRUE.equals(request.getDefaultModel())
                || chatModelMapper.selectCount(new LambdaQueryWrapper<AiRagChatModel>()
                        .eq(AiRagChatModel::getIsDefault, true)) == 0;
        if (makeDefault) clearDefaultModel(null);
        model.setIsDefault(makeDefault);
        model.setApiKey(StringUtils.hasText(request.getApiKey())
                ? request.getApiKey().trim() : nullToEmpty(provider.getApiKey()));
        model.setCreateTime(LocalDateTime.now());
        model.setUpdateTime(model.getCreateTime());
        if (chatModelMapper.insert(model) != 1) {
            throw new IllegalStateException("创建聊天模型失败");
        }
        return toResponse(model, providerNames(List.of(model)));
    }

    @Transactional
    public ChatModelResponse update(Long id, ChatModelRequest request) {
        validate(request);
        AiRagChatModel model = requireModel(id);
        ensureUniqueName(request.getName(), id);
        AiModelProvider provider = providerService.requireUsable(request.getProviderId(),
                ModelProviderService.CHAT_PROVIDER_TYPES, "聊天模型");
        AiRagChatModel previous = copy(model);
        boolean providerChanged = !Objects.equals(model.getProviderId(), provider.getId());
        copyRequest(request, model, provider);
        if (Boolean.TRUE.equals(request.getDefaultModel())) {
            clearDefaultModel(id);
            model.setIsDefault(true);
        }
        if (Boolean.TRUE.equals(request.getClearApiKey())) {
            model.setApiKey("");
        } else if (StringUtils.hasText(request.getApiKey())) {
            model.setApiKey(request.getApiKey().trim());
        } else if (providerChanged) {
            model.setApiKey(nullToEmpty(provider.getApiKey()));
        }
        model.setUpdateTime(LocalDateTime.now());
        if (chatModelMapper.updateById(model) != 1) {
            throw new IllegalStateException("保存聊天模型失败");
        }
        try {
            ragConfigService.refreshSelectedChatModel(id);
        } catch (RuntimeException e) {
            chatModelMapper.updateById(previous);
            throw e;
        }
        return toResponse(model, providerNames(List.of(model)));
    }

    @Transactional
    public void delete(Long id) {
        AiRagChatModel model = requireModel(id);
        Long references = configMapper.selectCount(new LambdaQueryWrapper<AiRagConfig>()
                .eq(AiRagConfig::getChatModelId, id));
        if (references > 0) {
            throw new BizException("该聊天模型正被 AI 配置引用，不能删除");
        }
        if (chatModelMapper.deleteById(id) != 1) {
            throw new IllegalStateException("删除聊天模型失败");
        }
        if (Boolean.TRUE.equals(model.getIsDefault())) {
            AiRagChatModel nextDefault = chatModelMapper.selectOne(
                    new LambdaQueryWrapper<AiRagChatModel>()
                            .orderByAsc(AiRagChatModel::getId)
                            .last("LIMIT 1"));
            if (nextDefault != null) {
                nextDefault.setIsDefault(true);
                nextDefault.setUpdateTime(LocalDateTime.now());
                if (chatModelMapper.updateById(nextDefault) != 1) {
                    throw new IllegalStateException("重新指定默认聊天模型失败");
                }
            }
        }
    }

    private void clearDefaultModel(Long exceptId) {
        LambdaQueryWrapper<AiRagChatModel> query = new LambdaQueryWrapper<AiRagChatModel>()
                .eq(AiRagChatModel::getIsDefault, true);
        if (exceptId != null) query.ne(AiRagChatModel::getId, exceptId);
        List<AiRagChatModel> defaults = chatModelMapper.selectList(query);
        for (AiRagChatModel model : defaults) {
            model.setIsDefault(false);
            model.setUpdateTime(LocalDateTime.now());
            if (chatModelMapper.updateById(model) != 1) {
                throw new IllegalStateException("更新默认聊天模型失败");
            }
        }
    }

    private AiRagChatModel requireModel(Long id) {
        AiRagChatModel model = chatModelMapper.selectById(id);
        if (model == null) {
            throw new BizException("聊天模型不存在");
        }
        return model;
    }

    private void ensureUniqueName(String name, Long excludedId) {
        LambdaQueryWrapper<AiRagChatModel> query = new LambdaQueryWrapper<AiRagChatModel>()
                .eq(AiRagChatModel::getName, name.trim());
        if (excludedId != null) {
            query.ne(AiRagChatModel::getId, excludedId);
        }
        if (chatModelMapper.selectCount(query) > 0) {
            throw new BizException("聊天模型配置名称已存在");
        }
    }

    private static AiRagChatModel fromRequest(ChatModelRequest request, AiModelProvider provider) {
        AiRagChatModel model = new AiRagChatModel();
        copyRequest(request, model, provider);
        return model;
    }

    private static void copyRequest(ChatModelRequest request, AiRagChatModel model, AiModelProvider provider) {
        model.setName(request.getName().trim());
        model.setProviderId(provider.getId());
        model.setChatProvider(provider.getProviderType());
        model.setChatBaseUrl(provider.getBaseUrl());
        model.setChatModel(request.getChatModel().trim());
        model.setContextLength(
                request.getContextLength() == null ? DEFAULT_CONTEXT_LENGTH : request.getContextLength());
    }

    private static void validate(ChatModelRequest request) {
        if (request == null || !StringUtils.hasText(request.getName())
                || request.getProviderId() == null || !StringUtils.hasText(request.getChatModel())) {
            throw new BizException("聊天模型名称、供应商和模型名称不能为空");
        }
        if (request.getContextLength() != null
                && (request.getContextLength() < MIN_CONTEXT_LENGTH
                || request.getContextLength() > MAX_CONTEXT_LENGTH)) {
            throw new BizException("上下文长度必须在 1024 到 2000000 Token 之间");
        }
        if (request.getName().trim().length() > 128
                || request.getChatModel().trim().length() > 128
                || (request.getApiKey() != null && request.getApiKey().length() > 1024)) {
            throw new BizException("聊天模型字段长度超出限制");
        }
    }

    private static AiRagChatModel copy(AiRagChatModel source) {
        AiRagChatModel copy = new AiRagChatModel();
        copy.setId(source.getId());
        copy.setName(source.getName());
        copy.setProviderId(source.getProviderId());
        copy.setChatProvider(source.getChatProvider());
        copy.setChatBaseUrl(source.getChatBaseUrl());
        copy.setChatModel(source.getChatModel());
        copy.setContextLength(source.getContextLength());
        copy.setApiKey(source.getApiKey());
        copy.setIsDefault(source.getIsDefault());
        copy.setCreateTime(source.getCreateTime());
        copy.setUpdateTime(source.getUpdateTime());
        return copy;
    }

    private List<ChatModelResponse> toResponses(List<AiRagChatModel> models) {
        Map<Long, String> providerNames = providerNames(models);
        return models.stream().map(model -> toResponse(model, providerNames)).toList();
    }

    private Map<Long, String> providerNames(List<AiRagChatModel> models) {
        return providerService.namesByIds(models.stream().map(AiRagChatModel::getProviderId).toList());
    }

    private static ChatModelResponse toResponse(AiRagChatModel model, Map<Long, String> providerNames) {
        ChatModelResponse response = new ChatModelResponse();
        response.setId(model.getId());
        response.setName(model.getName());
        response.setProviderId(model.getProviderId());
        response.setProviderName(providerName(providerNames, model.getProviderId()));
        response.setChatProvider(model.getChatProvider());
        response.setChatBaseUrl(model.getChatBaseUrl());
        response.setChatModel(model.getChatModel());
        response.setContextLength(model.getContextLength() == null
                ? DEFAULT_CONTEXT_LENGTH : model.getContextLength());
        response.setApiKeyConfigured(StringUtils.hasText(model.getApiKey()));
        response.setDefaultModel(Boolean.TRUE.equals(model.getIsDefault()));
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
