package com.collect.ai.rag.service;

import com.collect.ai.entity.AiMusicConfig;
import com.collect.ai.mapper.AiMusicConfigMapper;
import com.collect.ai.rag.config.MusicProperties;
import com.collect.ai.rag.config.StarsProperties;
import com.collect.ai.rag.config.WhisperxProperties;
import com.collect.ai.rag.dto.MusicConfigRequest;
import com.collect.ai.rag.dto.MusicConfigResponse;
import com.collect.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.time.LocalDateTime;
import java.util.Set;

/**
 * 音乐生成接口配置：AI 辅助 Token 预算、歌词对齐引擎选择与 whisperX/STARS 对齐服务配置数据库持久化（单行）。
 * 服务地址/模型名称/API Key 与生成参数默认值由协议档案管理（ai_music_protocol，见 MusicProtocolService）；
 * whisperX/STARS 配置 NULL 沿用 application.yml/环境变量（app.ai.whisperx / app.ai.stars / app.ai.music.align-engine）；
 * 启动时加载并应用到 MusicProperties/WhisperxProperties/StarsProperties（无记录时按 application.yml/环境变量初始化）；
 * 更新时先应用运行时属性再落库，落库失败回滚运行时属性，保持两者一致。
 */
@Service
@RequiredArgsConstructor
public class MusicConfigService {

    private static final String CONFIG_ID = "default";

    private final AiMusicConfigMapper configMapper;
    private final MusicProperties properties;
    private final WhisperxProperties whisperxProperties;
    private final StarsProperties starsProperties;

    @jakarta.annotation.PostConstruct
    public void load() {
        AiMusicConfig config = configMapper.selectById(CONFIG_ID);
        if (config == null) {
            config = new AiMusicConfig();
            config.setId(CONFIG_ID);
            config.setMusicAssistNameTokens(properties.getMusicAssistNameTokens());
            config.setMusicAssistDescriptionTokens(properties.getMusicAssistDescriptionTokens());
            config.setMusicAssistLyricsTokens(properties.getMusicAssistLyricsTokens());
            config.setMusicAssistAllTokens(properties.getMusicAssistAllTokens());
            config.setMusicAssistDurationTokens(properties.getMusicAssistDurationTokens());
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
        // NULL 按 MusicProperties 默认值返回（Token 预算 1000/1500/3000/8000/1000）
        response.setMusicAssistNameTokens(config.getMusicAssistNameTokens() == null
                ? properties.getMusicAssistNameTokens() : config.getMusicAssistNameTokens());
        response.setMusicAssistDescriptionTokens(config.getMusicAssistDescriptionTokens() == null
                ? properties.getMusicAssistDescriptionTokens() : config.getMusicAssistDescriptionTokens());
        response.setMusicAssistLyricsTokens(config.getMusicAssistLyricsTokens() == null
                ? properties.getMusicAssistLyricsTokens() : config.getMusicAssistLyricsTokens());
        response.setMusicAssistAllTokens(config.getMusicAssistAllTokens() == null
                ? properties.getMusicAssistAllTokens() : config.getMusicAssistAllTokens());
        response.setMusicAssistDurationTokens(config.getMusicAssistDurationTokens() == null
                ? properties.getMusicAssistDurationTokens() : config.getMusicAssistDurationTokens());
        // whisperX 配置：NULL 按 WhisperxProperties 默认值（yml/环境变量）返回生效值
        response.setWhisperxBaseUrl(config.getWhisperxBaseUrl() == null
                ? whisperxProperties.getBaseUrl() : config.getWhisperxBaseUrl());
        response.setWhisperxLanguage(config.getWhisperxLanguage() == null
                ? whisperxProperties.getLanguage() : config.getWhisperxLanguage());
        response.setWhisperxTimeoutSeconds(config.getWhisperxTimeoutSeconds() == null
                ? whisperxProperties.getTimeoutSeconds() : config.getWhisperxTimeoutSeconds());
        // 对齐引擎与 STARS 配置：NULL 按运行时属性默认值（yml/环境变量）返回生效值
        response.setAlignEngine(config.getAlignEngine() == null
                ? properties.getAlignEngine() : config.getAlignEngine());
        response.setStarsBaseUrl(config.getStarsBaseUrl() == null
                ? starsProperties.getBaseUrl() : config.getStarsBaseUrl());
        response.setStarsModel(config.getStarsModel() == null
                ? starsProperties.getModel() : config.getStarsModel());
        response.setStarsTimeoutSeconds(config.getStarsTimeoutSeconds() == null
                ? starsProperties.getTimeoutSeconds() : config.getStarsTimeoutSeconds());
        response.setStarsMusicDir(config.getStarsMusicDir() == null
                ? starsProperties.getMusicDir() : config.getStarsMusicDir());
        response.setStarsRemoteMusicDir(config.getStarsRemoteMusicDir() == null
                ? starsProperties.getRemoteMusicDir() : config.getStarsRemoteMusicDir());
        response.setUpdateTime(config.getUpdateTime());
        return response;
    }

    public MusicConfigResponse update(MusicConfigRequest request) {
        if (request == null) {
            throw new BizException("配置请求不能为空");
        }
        AiMusicConfig config = requireConfig();
        if (request.getMusicAssistNameTokens() != null) {
            validateAssistTokenBudget(request.getMusicAssistNameTokens());
            config.setMusicAssistNameTokens(request.getMusicAssistNameTokens());
        }
        if (request.getMusicAssistDescriptionTokens() != null) {
            validateAssistTokenBudget(request.getMusicAssistDescriptionTokens());
            config.setMusicAssistDescriptionTokens(request.getMusicAssistDescriptionTokens());
        }
        if (request.getMusicAssistLyricsTokens() != null) {
            validateAssistTokenBudget(request.getMusicAssistLyricsTokens());
            config.setMusicAssistLyricsTokens(request.getMusicAssistLyricsTokens());
        }
        if (request.getMusicAssistAllTokens() != null) {
            validateAssistTokenBudget(request.getMusicAssistAllTokens());
            config.setMusicAssistAllTokens(request.getMusicAssistAllTokens());
        }
        if (request.getMusicAssistDurationTokens() != null) {
            validateAssistTokenBudget(request.getMusicAssistDurationTokens());
            config.setMusicAssistDurationTokens(request.getMusicAssistDurationTokens());
        }
        if (request.getWhisperxBaseUrl() != null) {
            validateWhisperxBaseUrl(request.getWhisperxBaseUrl());
            config.setWhisperxBaseUrl(request.getWhisperxBaseUrl().trim());
        }
        if (request.getWhisperxLanguage() != null) {
            validateWhisperxLanguage(request.getWhisperxLanguage());
            config.setWhisperxLanguage(request.getWhisperxLanguage().trim());
        }
        if (request.getWhisperxTimeoutSeconds() != null) {
            validateWhisperxTimeout(request.getWhisperxTimeoutSeconds());
            config.setWhisperxTimeoutSeconds(request.getWhisperxTimeoutSeconds());
        }
        if (request.getAlignEngine() != null) {
            validateAlignEngine(request.getAlignEngine());
            config.setAlignEngine(request.getAlignEngine().trim());
        }
        if (request.getStarsBaseUrl() != null) {
            validateServiceBaseUrl(request.getStarsBaseUrl(), "STARS");
            config.setStarsBaseUrl(request.getStarsBaseUrl().trim());
        }
        if (request.getStarsModel() != null) {
            validateStarsModel(request.getStarsModel());
            config.setStarsModel(request.getStarsModel().trim());
        }
        if (request.getStarsTimeoutSeconds() != null) {
            validateAlignTimeout(request.getStarsTimeoutSeconds(), "STARS");
            config.setStarsTimeoutSeconds(request.getStarsTimeoutSeconds());
        }
        if (request.getStarsMusicDir() != null) {
            validateMusicDir(request.getStarsMusicDir(), "STARS 音频共享目录");
            config.setStarsMusicDir(request.getStarsMusicDir().trim());
        }
        if (request.getStarsRemoteMusicDir() != null) {
            validateMusicDir(request.getStarsRemoteMusicDir(), "STARS 容器音频目录");
            config.setStarsRemoteMusicDir(request.getStarsRemoteMusicDir().trim());
        }

        int previousNameTokens = properties.getMusicAssistNameTokens();
        int previousDescriptionTokens = properties.getMusicAssistDescriptionTokens();
        int previousLyricsTokens = properties.getMusicAssistLyricsTokens();
        int previousAllTokens = properties.getMusicAssistAllTokens();
        int previousDurationTokens = properties.getMusicAssistDurationTokens();
        String previousWhisperxBaseUrl = whisperxProperties.getBaseUrl();
        String previousWhisperxLanguage = whisperxProperties.getLanguage();
        int previousWhisperxTimeout = whisperxProperties.getTimeoutSeconds();
        String previousAlignEngine = properties.getAlignEngine();
        String previousStarsBaseUrl = starsProperties.getBaseUrl();
        String previousStarsModel = starsProperties.getModel();
        int previousStarsTimeout = starsProperties.getTimeoutSeconds();
        String previousStarsMusicDir = starsProperties.getMusicDir();
        String previousStarsRemoteMusicDir = starsProperties.getRemoteMusicDir();
        apply(config);
        config.setUpdateTime(LocalDateTime.now());
        try {
            if (configMapper.updateById(config) != 1) {
                throw new IllegalStateException("保存音乐生成接口配置失败");
            }
        } catch (RuntimeException e) {
            properties.setMusicAssistNameTokens(previousNameTokens);
            properties.setMusicAssistDescriptionTokens(previousDescriptionTokens);
            properties.setMusicAssistLyricsTokens(previousLyricsTokens);
            properties.setMusicAssistAllTokens(previousAllTokens);
            properties.setMusicAssistDurationTokens(previousDurationTokens);
            whisperxProperties.setBaseUrl(previousWhisperxBaseUrl);
            whisperxProperties.setLanguage(previousWhisperxLanguage);
            whisperxProperties.setTimeoutSeconds(previousWhisperxTimeout);
            properties.setAlignEngine(previousAlignEngine);
            starsProperties.setBaseUrl(previousStarsBaseUrl);
            starsProperties.setModel(previousStarsModel);
            starsProperties.setTimeoutSeconds(previousStarsTimeout);
            starsProperties.setMusicDir(previousStarsMusicDir);
            starsProperties.setRemoteMusicDir(previousStarsRemoteMusicDir);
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

    /** 将数据库配置应用到运行时 MusicProperties（AI 辅助生成每次读取该 Bean，保存即生效）。 */
    private void apply(AiMusicConfig config) {
        // NULL 保持 MusicProperties 默认值（Token 预算 1000/1500/3000/8000/1000）
        if (config.getMusicAssistNameTokens() != null) {
            properties.setMusicAssistNameTokens(config.getMusicAssistNameTokens());
        }
        if (config.getMusicAssistDescriptionTokens() != null) {
            properties.setMusicAssistDescriptionTokens(config.getMusicAssistDescriptionTokens());
        }
        if (config.getMusicAssistLyricsTokens() != null) {
            properties.setMusicAssistLyricsTokens(config.getMusicAssistLyricsTokens());
        }
        if (config.getMusicAssistAllTokens() != null) {
            properties.setMusicAssistAllTokens(config.getMusicAssistAllTokens());
        }
        if (config.getMusicAssistDurationTokens() != null) {
            properties.setMusicAssistDurationTokens(config.getMusicAssistDurationTokens());
        }
        // whisperX 配置：NULL 保持 WhisperxProperties 默认值（yml/环境变量）；地址空字符串表示停用歌词对齐
        if (config.getWhisperxBaseUrl() != null) {
            whisperxProperties.setBaseUrl(config.getWhisperxBaseUrl());
        }
        if (config.getWhisperxLanguage() != null) {
            whisperxProperties.setLanguage(config.getWhisperxLanguage());
        }
        if (config.getWhisperxTimeoutSeconds() != null) {
            whisperxProperties.setTimeoutSeconds(config.getWhisperxTimeoutSeconds());
        }
        // 对齐引擎与 STARS 配置：NULL 保持运行时属性默认值（yml/环境变量）
        if (config.getAlignEngine() != null) {
            properties.setAlignEngine(config.getAlignEngine());
        }
        if (config.getStarsBaseUrl() != null) {
            starsProperties.setBaseUrl(config.getStarsBaseUrl());
        }
        if (config.getStarsModel() != null) {
            starsProperties.setModel(config.getStarsModel());
        }
        if (config.getStarsTimeoutSeconds() != null) {
            starsProperties.setTimeoutSeconds(config.getStarsTimeoutSeconds());
        }
        if (config.getStarsMusicDir() != null) {
            starsProperties.setMusicDir(config.getStarsMusicDir());
        }
        if (config.getStarsRemoteMusicDir() != null) {
            starsProperties.setRemoteMusicDir(config.getStarsRemoteMusicDir());
        }
    }

    /** Token 预算合法范围校验：128-32768（实际生效值还会按聊天模型上下文长度钳制） */
    private void validateAssistTokenBudget(Integer tokens) {
        if (tokens < 128 || tokens > 32768) {
            throw new BizException("AI 辅助 Token 预算须在 128-32768 之间");
        }
    }

    /** whisperX 服务地址：空字符串表示停用功能；否则须为有效 HTTP/HTTPS URL（≤512 字符） */
    private void validateWhisperxBaseUrl(String baseUrl) {
        validateServiceBaseUrl(baseUrl, "whisperX");
    }

    /** 对齐服务地址（whisperX/STARS 共用校验）：空字符串表示停用功能；否则须为有效 HTTP/HTTPS URL（≤512 字符） */
    private void validateServiceBaseUrl(String baseUrl, String label) {
        String trimmed = baseUrl == null ? "" : baseUrl.trim();
        if (trimmed.length() > 512) {
            throw new BizException(label + " 服务地址不能超过 512 个字符");
        }
        if (trimmed.isEmpty()) {
            return;
        }
        try {
            URI uri = URI.create(trimmed);
            if (!Set.of("http", "https").contains(uri.getScheme())
                    || !StringUtils.hasText(uri.getHost())
                    || uri.getUserInfo() != null) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException e) {
            throw new BizException(label + " 服务地址必须是有效的 HTTP 或 HTTPS URL");
        }
    }

    /** 歌词对齐引擎：whisperx / stars */
    private void validateAlignEngine(String engine) {
        String trimmed = engine == null ? "" : engine.trim();
        if (!Set.of("whisperx", "stars").contains(trimmed)) {
            throw new BizException("歌词对齐引擎只能是 whisperx 或 stars");
        }
    }

    /** STARS 模型：chinese / bilingual（与服务 /config 的 models 对应） */
    private void validateStarsModel(String model) {
        String trimmed = model == null ? "" : model.trim();
        if (!Set.of("chinese", "bilingual").contains(trimmed)) {
            throw new BizException("STARS 模型只能是 chinese 或 bilingual");
        }
    }

    /** 对齐音频共享目录：须为绝对路径（≤512 字符），后端与 STARS 容器经 bind-mount 共享 */
    private void validateMusicDir(String dir, String label) {
        String trimmed = dir == null ? "" : dir.trim();
        if (trimmed.length() > 512) {
            throw new BizException(label + "不能超过 512 个字符");
        }
        if (!trimmed.startsWith("/")) {
            throw new BizException(label + "必须是绝对路径");
        }
    }

    /** whisperX 默认语言：≤32 字符（空=服务端自动检测） */
    private void validateWhisperxLanguage(String language) {
        if (language != null && language.trim().length() > 32) {
            throw new BizException("whisperX 默认语言不能超过 32 个字符");
        }
    }

    /** whisperX 对齐超时合法范围：10-7200 秒 */
    private void validateWhisperxTimeout(Integer timeoutSeconds) {
        validateAlignTimeout(timeoutSeconds, "whisperX");
    }

    /** 对齐超时合法范围（whisperX/STARS 共用校验）：10-7200 秒 */
    private void validateAlignTimeout(Integer timeoutSeconds, String label) {
        if (timeoutSeconds < 10 || timeoutSeconds > 7200) {
            throw new BizException(label + " 对齐超时须在 10-7200 秒之间");
        }
    }
}
