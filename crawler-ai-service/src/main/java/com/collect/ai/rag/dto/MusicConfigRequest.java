package com.collect.ai.rag.dto;

import lombok.Data;

/** 音乐生成接口配置更新请求：仅更新非 null 字段；clearApiKey=true 时清除已保存的 API Key。 */
@Data
public class MusicConfigRequest {
    /** 音乐生成服务基础地址（HTTP/HTTPS URL） */
    private String baseUrl;
    /** 模型名称，如 ace_music */
    private String model;
    /** 新的 API Key（留空不更新） */
    private String apiKey;
    /** true 表示清除已保存的 API Key */
    private Boolean clearApiKey;
}