package com.collect.ai.rag.dto;

import lombok.Data;

import java.time.LocalDateTime;

/** 音乐生成接口配置响应：API Key 本身不返回，仅返回是否已配置。 */
@Data
public class MusicConfigResponse {
    private String baseUrl;
    private String model;
    /** 是否已配置 API Key */
    private boolean apiKeyConfigured;
    private LocalDateTime updateTime;
}