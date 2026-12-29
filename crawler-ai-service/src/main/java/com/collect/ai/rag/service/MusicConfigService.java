package com.collect.ai.rag.service;

import com.collect.ai.entity.AiMusicConfig;
import com.collect.ai.mapper.AiMusicConfigMapper;
import com.collect.ai.rag.config.MusicProperties;
import com.collect.ai.rag.dto.MusicConfigRequest;
import com.collect.ai.rag.dto.MusicConfigResponse;
import com.collect.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Set;

/**
 * 音乐生成接口配置：ACE music 服务地址/模型名称/API Key 数据库持久化（单行）。
 * 启动时加载并应用到 MusicProperties（无记录时按 application.yml/环境变量初始化）；
 * 更新时先应用运行时属性再落库，落库失败回滚运行时属性，保持两者一致。
 */
@Service
@RequiredArgsConstructor
public class MusicConfigService {

    private static final String CONFIG_ID = "default";
    private static final int MAX_BASE_URL_LENGTH = 512;
    private static final int MAX_MODEL_LENGTH = 128;
    private static final int MAX_API_KEY_LENGTH = 1024;

    private final AiMusicConfigMapper configMapper;
    private final MusicProperties properties;

    @jakarta.annotation.PostConstruct
    public void load() {
        AiMusicConfig config = configMapper.selectById(CONFIG_ID);
        if (config == null) {
            config = new AiMusicConfig();
            config.setId(CONFIG_ID);
            config.setBaseUrl(properties.getBaseUrl());
            config.setModel(properties.getModel());
            config.setApiKey(properties.getApiKey() == null ? "" : properties.getApiKey());
            config.setCreateTime(LocalDateTime.now());
            config.setUpdateTime(config.getCreateTime());
            try {
                configMapper.insert(config);
            } catch (DuplicateKeyException ignored) {
                config = configMapper.selectById(CONFIG_ID);
            }
        }
        if (config != null) {
            apply(config);
        }
    }

    public MusicConfigResponse getConfig() {
        AiMusicConfig config = requireConfig();
        MusicConfigResponse response = new MusicConfigResponse();
        response.setBaseUrl(config.getBaseUrl());
        response.setModel(config.getModel());
        response.setApiKeyConfigured(StringUtils.hasText(config.getApiKey()));
        response.setUpdateTime(config.getUpdateTime());
        return response;
    }

    public MusicConfigResponse update(MusicConfigRequest request) {
        if (request == null) {
            throw new BizException("配置请求不能为空");
        }
        AiMusicConfig config = requireConfig();
        if (request.getBaseUrl() != null) {
            String baseUrl = request.getBaseUrl().trim();
            if (!StringUtils.hasText(baseUrl)) {
                throw new BizException("服务地址不能为空");
            }
            if (baseUrl.length() > MAX_BASE_URL_LENGTH) {
                throw new BizException("服务地址长度不能超过 " + MAX_BASE_URL_LENGTH + " 个字符");
            }
            validateHttpUrl(baseUrl);
            config.setBaseUrl(baseUrl);
        }
        if (request.getModel() != null) {
            String model = request.getModel().trim();
            if (!StringUtils.hasText(model)) {
                throw new BizException("模型名称不能为空");
            }
            if (model.length() > MAX_MODEL_LENGTH) {
                throw new BizException("模型名称不能超过 " + MAX_MODEL_LENGTH + " 个字符");
            }
            config.setModel(model);
        }
        if (Boolean.TRUE.equals(request.getClearApiKey())) {
            config.setApiKey("");
        } else if (request.getApiKey() != null) {
            String apiKey = request.getApiKey().trim();
            if (apiKey.length() > MAX_API_KEY_LENGTH) {
                throw new BizException("API Key 长度不能超过 " + MAX_API_KEY_LENGTH + " 个字符");
            }
            config.setApiKey(apiKey);
        }

        String previousBaseUrl = properties.getBaseUrl();
        String previousModel = properties.getModel();
        String previousApiKey = properties.getApiKey();
        apply(config);
        config.setUpdateTime(LocalDateTime.now());
        try {
            if (configMapper.updateById(config) != 1) {
                throw new IllegalStateException("保存音乐生成接口配置失败");
            }
        } catch (RuntimeException e) {
            properties.setBaseUrl(previousBaseUrl);
            properties.setModel(previousModel);
            properties.setApiKey(previousApiKey);
            throw e;
        }
        return getConfig();
    }

    private AiMusicConfig requireConfig() {
        AiMusicConfig config = configMapper.selectById(CONFIG_ID);
        if (config == null) {
            throw new IllegalStateException("未找到音乐生成接口配置");
        }
        return config;
    }

    /** 将数据库配置应用到运行时 MusicProperties（生成请求每次读取该 Bean，保存即生效）。 */
    private void apply(AiMusicConfig config) {
        properties.setBaseUrl(config.getBaseUrl());
        properties.setModel(config.getModel());
        properties.setApiKey(config.getApiKey());
    }

    private void validateHttpUrl(String value) {
        try {
            java.net.URI uri = java.net.URI.create(value);
            String scheme = uri.getScheme();
            if (scheme == null || !Set.of("http", "https").contains(scheme)
                    || !StringUtils.hasText(uri.getHost())) {
                throw new BizException("服务地址必须是有效的 HTTP 或 HTTPS URL");
            }
        } catch (IllegalArgumentException e) {
            throw new BizException("服务地址必须是有效的 HTTP 或 HTTPS URL");
        }
    }
}