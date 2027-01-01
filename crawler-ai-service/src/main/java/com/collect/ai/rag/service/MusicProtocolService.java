package com.collect.ai.rag.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.collect.ai.entity.AiModelProvider;
import com.collect.ai.entity.AiMusicProtocol;
import com.collect.ai.mapper.AiMusicProtocolMapper;
import com.collect.ai.rag.config.MusicProperties;
import com.collect.ai.rag.dto.MusicProtocolRequest;
import com.collect.ai.rag.dto.MusicProtocolResponse;
import com.collect.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 音乐生成模型（协议档案）管理：各接口风格（acestep15/ace）的模型名称与启用状态增删改查，
 * 生成表单按此选择协议。服务地址与默认 API Key 来自所选供应商（供应商类型不限：
 * 音乐调用协议由接口风格决定，供应商只提供地址与密钥）；供应商地址或密钥变更时
 * 同步到已绑定模型（见 ModelProviderService.syncBoundModels）。
 * 默认模型全局唯一（is_default）：生成表单默认选中，创建首个模型时自动成为默认，
 * 删除默认模型时按排序顺延下一个。
 * 首次启动表为空时按 yml 配置种子两个内置档案，内置档案不关联供应商、使用自身配置。
 */
@Service
@RequiredArgsConstructor
public class MusicProtocolService {

    /** 支持的接口风格：acestep15=ACE-Step 1.5 异步任务 API（/release_task），ace=旧版 /v1/tasks/run 同步 API */
    public static final Set<String> API_STYLES = Set.of("acestep15", "ace");

    private static final int MAX_NAME_LENGTH = 64;
    private static final int MAX_MODEL_LENGTH = 128;
    private static final int MAX_API_KEY_LENGTH = 1024;
    /** 生成参数合法范围：时长 1-3600 秒（防止误填极端值）；步数/循环深度与 MusicGenerationService 的生成校验一致 */
    private static final int MIN_DURATION_SEC = 1;
    private static final int MAX_DURATION_CONFIG_SEC = 3600;
    private static final int MIN_STEPS = 1;
    private static final int MAX_STEPS = 50;
    private static final int MIN_LOOP_DEPTH = 1;
    private static final int MAX_LOOP_DEPTH = 8;
    /** 采样器模式白名单（ACE Music 支持的扩散积分方法）：ab3 / euler */
    private static final Set<String> SAMPLER_MODES = Set.of("ab3", "euler");
    private static final int MAX_LANGUAGE_LENGTH = 16;
    /** 音频格式白名单（mp3/wav 为下游存储扩展名与下载 MIME 能正确处理的格式）；仅 ACE-Step 1.5 协议生效 */
    private static final Set<String> AUDIO_FORMATS = Set.of("mp3", "wav");

    private final AiMusicProtocolMapper protocolMapper;
    private final MusicProperties properties;
    private final ModelProviderService providerService;

    /** 启动时表为空则种子两个内置档案（ACE-Step 1.5 / ACE music 旧版），取值来自 yml 配置。 */
    @jakarta.annotation.PostConstruct
    public void load() {
        if (protocolMapper.selectCount(null) > 0) {
            return;
        }
        String apiKey = properties.getApiKey() == null ? "" : properties.getApiKey();
        // 第一个内置档案为默认模型（生成表单默认选中）
        insertBuiltIn("ACE-Step 1.5", "acestep15", properties.getBaseUrl(), properties.getModel(), apiKey, 1, true);
        insertBuiltIn("ACE music（旧版）", "ace", properties.getAceBaseUrl(), properties.getAceModel(), apiKey, 2, false);
    }

    private void insertBuiltIn(String name, String apiStyle, String baseUrl, String model,
                               String apiKey, int sortOrder, boolean makeDefault) {
        AiMusicProtocol protocol = new AiMusicProtocol();
        protocol.setName(name);
        protocol.setApiStyle(apiStyle);
        protocol.setBaseUrl(baseUrl);
        protocol.setModel(model);
        protocol.setApiKey(apiKey);
        protocol.setSortOrder(sortOrder);
        protocol.setEnabled(1);
        protocol.setIsDefault(makeDefault ? 1 : 0);
        protocol.setCreateTime(LocalDateTime.now());
        protocol.setUpdateTime(protocol.getCreateTime());
        protocolMapper.insert(protocol);
    }

    /** 查询全部协议档案（管理界面与生成表单共用；按排序升序）。 */
    public List<MusicProtocolResponse> listAll() {
        List<AiMusicProtocol> protocols = protocolMapper.selectList(new LambdaQueryWrapper<AiMusicProtocol>()
                .orderByAsc(AiMusicProtocol::getSortOrder)
                .orderByAsc(AiMusicProtocol::getId));
        Map<Long, String> providerNames = providerNames(protocols);
        return protocols.stream().map(protocol -> toResponse(protocol, providerNames)).toList();
    }

    /** 批量按档案 ID 查名称（生成记录显示模型名用，列表避免逐行查库）；空 ID 忽略，无命中返回空 Map */
    public Map<Long, String> namesByIds(Collection<Long> ids) {
        List<Long> distinct = ids == null ? List.of()
                : ids.stream().filter(Objects::nonNull).distinct().toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        return protocolMapper.selectList(new LambdaQueryWrapper<AiMusicProtocol>()
                        .in(AiMusicProtocol::getId, distinct))
                .stream().collect(Collectors.toMap(AiMusicProtocol::getId, AiMusicProtocol::getName));
    }

    /** 解析本次生成的协议：protocolId 空取第一个启用档案（按排序）；指定时必须存在且启用。 */
    public AiMusicProtocol resolveForGeneration(Long protocolId) {
        if (protocolId == null) {
            return protocolMapper.selectList(new LambdaQueryWrapper<AiMusicProtocol>()
                            .eq(AiMusicProtocol::getEnabled, 1)
                            .orderByDesc(AiMusicProtocol::getIsDefault)
                            .orderByAsc(AiMusicProtocol::getSortOrder)
                            .orderByAsc(AiMusicProtocol::getId)
                            .last("LIMIT 1"))
                    .stream().findFirst().orElseThrow(() ->
                            new BizException("没有启用的音乐生成协议，请先在接口配置中添加"));
        }
        AiMusicProtocol protocol = protocolMapper.selectById(protocolId);
        if (protocol == null) {
            throw new BizException("音乐生成协议不存在：" + protocolId);
        }
        if (protocol.getEnabled() == null || protocol.getEnabled() != 1) {
            throw new BizException("音乐生成协议已停用：" + protocol.getName());
        }
        return protocol;
    }

    @Transactional
    public MusicProtocolResponse create(MusicProtocolRequest request) {
        validate(request);
        validateGenerationParams(request, null);
        AiModelProvider provider = requireMusicProvider(request.getProviderId());
        AiMusicProtocol protocol = new AiMusicProtocol();
        protocol.setProviderId(provider.getId());
        protocol.setBaseUrl(provider.getBaseUrl());
        // 未单独配置密钥时沿用供应商密钥（之后供应商密钥变更会经 inheritedKey 同步到模型）
        protocol.setApiKey(StringUtils.hasText(request.getApiKey())
                ? request.getApiKey().trim() : nullToEmpty(provider.getApiKey()));
        applyRequest(protocol, request);
        applyGenerationParams(protocol, request);
        // 默认模型全局唯一：显式指定为默认、或当前不存在默认模型时设为默认并清除其他默认
        boolean makeDefault = Boolean.TRUE.equals(request.getDefaultModel())
                || protocolMapper.selectCount(new LambdaQueryWrapper<AiMusicProtocol>()
                        .eq(AiMusicProtocol::getIsDefault, 1)) == 0;
        if (makeDefault) {
            clearDefaultModel(null);
        }
        protocol.setIsDefault(makeDefault ? 1 : 0);
        if (protocol.getSortOrder() == null) {
            protocol.setSortOrder(nextSortOrder());
        }
        protocol.setCreateTime(LocalDateTime.now());
        protocol.setUpdateTime(protocol.getCreateTime());
        if (protocolMapper.insert(protocol) != 1) {
            throw new IllegalStateException("创建音乐生成模型失败");
        }
        return toResponse(protocol, providerNames(List.of(protocol)));
    }

    @Transactional
    public MusicProtocolResponse update(Long id, MusicProtocolRequest request) {
        AiMusicProtocol protocol = requireProtocol(id);
        validate(request);
        validateGenerationParams(request, protocol);
        AiModelProvider provider = requireMusicProvider(request.getProviderId());
        boolean providerChanged = !Objects.equals(protocol.getProviderId(), provider.getId());
        protocol.setProviderId(provider.getId());
        protocol.setBaseUrl(provider.getBaseUrl());
        if (Boolean.TRUE.equals(request.getDefaultModel())) {
            clearDefaultModel(id);
            protocol.setIsDefault(1);
        }
        if (Boolean.TRUE.equals(request.getClearApiKey())) {
            protocol.setApiKey("");
        } else if (StringUtils.hasText(request.getApiKey())) {
            protocol.setApiKey(request.getApiKey().trim());
        } else if (providerChanged) {
            protocol.setApiKey(nullToEmpty(provider.getApiKey()));
        }
        applyRequest(protocol, request);
        applyGenerationParams(protocol, request);
        protocol.setUpdateTime(LocalDateTime.now());
        if (protocolMapper.updateById(protocol) != 1) {
            throw new IllegalStateException("保存音乐生成模型失败");
        }
        return toResponse(protocol, providerNames(List.of(protocol)));
    }

    @Transactional
    public void delete(Long id) {
        AiMusicProtocol protocol = requireProtocol(id);
        protocolMapper.deleteById(id);
        // 默认模型被删除时按排序顺延下一个模型接管默认
        if (protocol.getIsDefault() != null && protocol.getIsDefault() == 1) {
            AiMusicProtocol nextDefault = protocolMapper.selectOne(new LambdaQueryWrapper<AiMusicProtocol>()
                    .orderByAsc(AiMusicProtocol::getSortOrder)
                    .orderByAsc(AiMusicProtocol::getId)
                    .last("LIMIT 1"));
            if (nextDefault != null) {
                nextDefault.setIsDefault(1);
                nextDefault.setUpdateTime(LocalDateTime.now());
                if (protocolMapper.updateById(nextDefault) != 1) {
                    throw new IllegalStateException("重新指定默认音乐生成模型失败");
                }
            }
        }
    }

    /** 清除其他模型的默认标记（exceptId 非空时保留该模型）。 */
    private void clearDefaultModel(Long exceptId) {
        LambdaQueryWrapper<AiMusicProtocol> query = new LambdaQueryWrapper<AiMusicProtocol>()
                .eq(AiMusicProtocol::getIsDefault, 1);
        if (exceptId != null) {
            query.ne(AiMusicProtocol::getId, exceptId);
        }
        for (AiMusicProtocol protocol : protocolMapper.selectList(query)) {
            protocol.setIsDefault(0);
            protocol.setUpdateTime(LocalDateTime.now());
            if (protocolMapper.updateById(protocol) != 1) {
                throw new IllegalStateException("更新默认音乐生成模型失败");
            }
        }
    }

    /** 音乐调用协议由接口风格决定，供应商类型不限，任意供应商均可关联。 */
    private AiModelProvider requireMusicProvider(Long providerId) {
        return providerService.requireUsable(providerId,
                ModelProviderService.SUPPORTED_PROVIDER_TYPES, "音乐生成模型");
    }

    private Map<Long, String> providerNames(List<AiMusicProtocol> protocols) {
        return providerService.namesByIds(protocols.stream().map(AiMusicProtocol::getProviderId).toList());
    }

    private AiMusicProtocol requireProtocol(Long id) {
        AiMusicProtocol protocol = id == null ? null : protocolMapper.selectById(id);
        if (protocol == null) {
            throw new BizException("音乐生成模型不存在：" + id);
        }
        return protocol;
    }

    private int nextSortOrder() {
        return protocolMapper.selectList(new LambdaQueryWrapper<AiMusicProtocol>()
                        .orderByDesc(AiMusicProtocol::getSortOrder)
                        .last("LIMIT 1"))
                .stream().findFirst()
                .map(last -> last.getSortOrder() == null ? 1 : last.getSortOrder() + 1)
                .orElse(1);
    }

    private void validate(MusicProtocolRequest request) {
        if (request == null) {
            throw new BizException("请提供音乐生成模型参数");
        }
        String name = request.getName() == null ? "" : request.getName().trim();
        if (!StringUtils.hasText(name)) {
            throw new BizException("请输入档案名称");
        }
        if (name.length() > MAX_NAME_LENGTH) {
            throw new BizException("档案名称不能超过 " + MAX_NAME_LENGTH + " 个字符");
        }
        String apiStyle = request.getApiStyle() == null ? "" : request.getApiStyle().trim().toLowerCase(Locale.ROOT);
        if (!API_STYLES.contains(apiStyle)) {
            throw new BizException("接口风格仅支持 acestep15（ACE-Step 1.5）或 ace（旧版 /v1/tasks/run）");
        }
        String model = request.getModel() == null ? "" : request.getModel().trim();
        if (!StringUtils.hasText(model)) {
            throw new BizException("请输入模型名称");
        }
        if (model.length() > MAX_MODEL_LENGTH) {
            throw new BizException("模型名称不能超过 " + MAX_MODEL_LENGTH + " 个字符");
        }
        if (request.getApiKey() != null && request.getApiKey().trim().length() > MAX_API_KEY_LENGTH) {
            throw new BizException("API Key 长度不能超过 " + MAX_API_KEY_LENGTH + " 个字符");
        }
    }

    private void applyRequest(AiMusicProtocol protocol, MusicProtocolRequest request) {
        protocol.setName(request.getName().trim());
        protocol.setApiStyle(request.getApiStyle().trim().toLowerCase(Locale.ROOT));
        protocol.setModel(request.getModel().trim());
        if (request.getSortOrder() != null) {
            protocol.setSortOrder(request.getSortOrder());
        }
        protocol.setEnabled(Boolean.TRUE.equals(request.getEnabled()) ? 1 : 0);
    }

    /** 生成参数校验：范围校验 + 时长默认值不得超过时长上限（按合并后的生效值判断） */
    private void validateGenerationParams(MusicProtocolRequest request, AiMusicProtocol protocol) {
        if (request.getDefaultDurationSec() != null) {
            validateDurationConfig(request.getDefaultDurationSec(), "时长默认值");
        }
        if (request.getMaxDurationSec() != null) {
            validateDurationConfig(request.getMaxDurationSec(), "时长上限");
        }
        if (request.getMinDurationSec() != null) {
            validateDurationConfig(request.getMinDurationSec(), "时长下限");
        }
        if (request.getDefaultSteps() != null
                && (request.getDefaultSteps() < MIN_STEPS || request.getDefaultSteps() > MAX_STEPS)) {
            throw new BizException("推理步数默认值须在 " + MIN_STEPS + "-" + MAX_STEPS + " 之间");
        }
        if (request.getDefaultLoopDepth() != null
                && (request.getDefaultLoopDepth() < MIN_LOOP_DEPTH || request.getDefaultLoopDepth() > MAX_LOOP_DEPTH)) {
            throw new BizException("循环深度默认值须在 " + MIN_LOOP_DEPTH + "-" + MAX_LOOP_DEPTH + " 之间");
        }
        if (request.getDefaultSamplerMode() != null
                && !SAMPLER_MODES.contains(request.getDefaultSamplerMode().trim())) {
            throw new BizException("采样器模式仅支持 ab3 / euler");
        }
        if (request.getDefaultLanguage() != null
                && request.getDefaultLanguage().trim().length() > MAX_LANGUAGE_LENGTH) {
            throw new BizException("语言默认值不能超过 " + MAX_LANGUAGE_LENGTH + " 个字符");
        }
        if (request.getAudioFormat() != null
                && !AUDIO_FORMATS.contains(request.getAudioFormat().trim())) {
            throw new BizException("音频格式仅支持 mp3 / wav");
        }
        int effectiveDefault = firstNonNull(request.getDefaultDurationSec(),
                protocol == null ? null : protocol.getDefaultDurationSec(), properties.getDefaultDurationSec());
        int effectiveMax = firstNonNull(request.getMaxDurationSec(),
                protocol == null ? null : protocol.getMaxDurationSec(), properties.getMaxDurationSec());
        int effectiveMin = firstNonNull(request.getMinDurationSec(),
                protocol == null ? null : protocol.getMinDurationSec(), properties.getMinDurationSec());
        if (effectiveMin > effectiveMax) {
            throw new BizException("时长下限不能超过时长上限（" + effectiveMax + " 秒）");
        }
        if (effectiveDefault < effectiveMin) {
            throw new BizException("时长默认值不能低于时长下限（" + effectiveMin + " 秒）");
        }
        if (effectiveDefault > effectiveMax) {
            throw new BizException("时长默认值不能超过时长上限（" + effectiveMax + " 秒）");
        }
    }

    /** 应用生成参数：仅更新非 null 字段（启用开关等轻量更新不携带时保持原值） */
    private void applyGenerationParams(AiMusicProtocol protocol, MusicProtocolRequest request) {
        if (request.getDefaultDurationSec() != null) {
            protocol.setDefaultDurationSec(request.getDefaultDurationSec());
        }
        if (request.getMaxDurationSec() != null) {
            protocol.setMaxDurationSec(request.getMaxDurationSec());
        }
        if (request.getMinDurationSec() != null) {
            protocol.setMinDurationSec(request.getMinDurationSec());
        }
        if (request.getDefaultSteps() != null) {
            protocol.setDefaultSteps(request.getDefaultSteps());
        }
        if (request.getDefaultSamplerMode() != null) {
            protocol.setDefaultSamplerMode(request.getDefaultSamplerMode().trim());
        }
        if (request.getDefaultLoopDepth() != null) {
            protocol.setDefaultLoopDepth(request.getDefaultLoopDepth());
        }
        if (request.getDefaultLanguage() != null) {
            protocol.setDefaultLanguage(request.getDefaultLanguage().trim());
        }
        if (request.getAudioFormat() != null) {
            protocol.setAudioFormat(request.getAudioFormat().trim());
        }
    }

    private void validateDurationConfig(Integer seconds, String label) {
        if (seconds < MIN_DURATION_SEC || seconds > MAX_DURATION_CONFIG_SEC) {
            throw new BizException(label + "须在 " + MIN_DURATION_SEC + "-" + MAX_DURATION_CONFIG_SEC + " 秒之间");
        }
    }

    private static int firstNonNull(Integer requestValue, Integer modelValue, int fallback) {
        if (requestValue != null) return requestValue;
        if (modelValue != null) return modelValue;
        return fallback;
    }

    private MusicProtocolResponse toResponse(AiMusicProtocol protocol, Map<Long, String> providerNames) {
        MusicProtocolResponse response = new MusicProtocolResponse();
        response.setId(protocol.getId());
        response.setName(protocol.getName());
        response.setApiStyle(protocol.getApiStyle());
        response.setProviderId(protocol.getProviderId());
        response.setProviderName(providerName(providerNames, protocol.getProviderId()));
        response.setBaseUrl(protocol.getBaseUrl());
        response.setModel(protocol.getModel());
        response.setApiKeyConfigured(StringUtils.hasText(protocol.getApiKey()));
        response.setSortOrder(protocol.getSortOrder());
        response.setEnabled(protocol.getEnabled() != null && protocol.getEnabled() == 1);
        response.setDefaultModel(protocol.getIsDefault() != null && protocol.getIsDefault() == 1);
        response.setDefaultDurationSec(protocol.getDefaultDurationSec());
        response.setMaxDurationSec(protocol.getMaxDurationSec());
        response.setMinDurationSec(protocol.getMinDurationSec());
        response.setDefaultSteps(protocol.getDefaultSteps());
        response.setDefaultSamplerMode(protocol.getDefaultSamplerMode());
        response.setDefaultLoopDepth(protocol.getDefaultLoopDepth());
        response.setDefaultLanguage(protocol.getDefaultLanguage());
        response.setAudioFormat(protocol.getAudioFormat());
        response.setUpdateTime(protocol.getUpdateTime());
        return response;
    }

    private static String providerName(Map<Long, String> providerNames, Long providerId) {
        return providerId == null ? null : providerNames.get(providerId);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
