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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 音乐生成模型（协议档案）管理：各接口风格（acestep15/ace）的模型名称与启用状态增删改查，
 * 生成表单按此选择协议。服务地址与默认 API Key 来自所选供应商（供应商类型不限：
 * 音乐调用协议由接口风格决定，供应商只提供地址与密钥）；供应商地址或密钥变更时
 * 同步到已绑定模型（见 ModelProviderService.syncBoundModels）。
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
        insertBuiltIn("ACE-Step 1.5", "acestep15", properties.getBaseUrl(), properties.getModel(), apiKey, 1);
        insertBuiltIn("ACE music（旧版）", "ace", properties.getAceBaseUrl(), properties.getAceModel(), apiKey, 2);
    }

    private void insertBuiltIn(String name, String apiStyle, String baseUrl, String model,
                               String apiKey, int sortOrder) {
        AiMusicProtocol protocol = new AiMusicProtocol();
        protocol.setName(name);
        protocol.setApiStyle(apiStyle);
        protocol.setBaseUrl(baseUrl);
        protocol.setModel(model);
        protocol.setApiKey(apiKey);
        protocol.setSortOrder(sortOrder);
        protocol.setEnabled(1);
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

    /** 解析本次生成的协议：protocolId 空取第一个启用档案（按排序）；指定时必须存在且启用。 */
    public AiMusicProtocol resolveForGeneration(Long protocolId) {
        if (protocolId == null) {
            return protocolMapper.selectList(new LambdaQueryWrapper<AiMusicProtocol>()
                            .eq(AiMusicProtocol::getEnabled, 1)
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
        AiModelProvider provider = requireMusicProvider(request.getProviderId());
        AiMusicProtocol protocol = new AiMusicProtocol();
        protocol.setProviderId(provider.getId());
        protocol.setBaseUrl(provider.getBaseUrl());
        // 未单独配置密钥时沿用供应商密钥（之后供应商密钥变更会经 inheritedKey 同步到模型）
        protocol.setApiKey(StringUtils.hasText(request.getApiKey())
                ? request.getApiKey().trim() : nullToEmpty(provider.getApiKey()));
        applyRequest(protocol, request);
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
        AiModelProvider provider = requireMusicProvider(request.getProviderId());
        boolean providerChanged = !Objects.equals(protocol.getProviderId(), provider.getId());
        protocol.setProviderId(provider.getId());
        protocol.setBaseUrl(provider.getBaseUrl());
        if (Boolean.TRUE.equals(request.getClearApiKey())) {
            protocol.setApiKey("");
        } else if (StringUtils.hasText(request.getApiKey())) {
            protocol.setApiKey(request.getApiKey().trim());
        } else if (providerChanged) {
            protocol.setApiKey(nullToEmpty(provider.getApiKey()));
        }
        applyRequest(protocol, request);
        protocol.setUpdateTime(LocalDateTime.now());
        if (protocolMapper.updateById(protocol) != 1) {
            throw new IllegalStateException("保存音乐生成模型失败");
        }
        return toResponse(protocol, providerNames(List.of(protocol)));
    }

    public void delete(Long id) {
        requireProtocol(id);
        protocolMapper.deleteById(id);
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