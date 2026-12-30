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
    private LocalDateTime updateTime;
}