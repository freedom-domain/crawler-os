package com.collect.ai.rag.dto;

import lombok.Data;

import java.time.LocalDateTime;

/** 音乐生成模型（协议档案）响应。 */
@Data
public class MusicProtocolResponse {
    private Long id;
    private String name;
    /** 接口风格：acestep15=ACE-Step 1.5，ace=旧版 */
    private String apiStyle;
    /** 供应商 ID（为空表示档案直接使用自身配置，如启动种子档案） */
    private Long providerId;
    /** 供应商名称（未关联或供应商已删除时为空） */
    private String providerName;
    /** 服务基础地址（关联供应商时为供应商地址快照） */
    private String baseUrl;
    private String model;
    /** 是否已配置 API Key（Key 本身不返回，仅返回状态） */
    private boolean apiKeyConfigured;
    private Integer sortOrder;
    private Boolean enabled;
    /** 是否默认模型（生成表单默认选中，全局唯一） */
    private boolean defaultModel;
    /** 生成参数默认：时长（秒），null=按全局默认 */
    private Integer defaultDurationSec;
    /** 生成参数：时长上限（秒），null=按全局默认 */
    private Integer maxDurationSec;
    /** 生成参数：时长下限（秒），null=按全局默认 */
    private Integer minDurationSec;
    /** 生成参数默认：推理步数 */
    private Integer defaultSteps;
    /** 生成参数默认：采样器模式（ace 旧版协议） */
    private String defaultSamplerMode;
    /** 生成参数默认：循环深度（ace 旧版协议） */
    private Integer defaultLoopDepth;
    /** 生成参数默认：歌词语言 */
    private String defaultLanguage;
    /** 音频格式：mp3/wav（null=按默认 mp3），仅 ACE-Step 1.5 协议生效 */
    private String audioFormat;
    private LocalDateTime updateTime;
}
