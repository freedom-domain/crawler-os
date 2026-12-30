package com.collect.ai.rag.dto;

import lombok.Data;

/**
 * 音乐生成模型（协议档案）创建/更新请求：名称/接口风格/供应商/模型名称/排序/启用。
 * 服务地址不再单独提交，取自所选供应商；API Key 留空沿用供应商密钥。
 */
@Data
public class MusicProtocolRequest {
    /** 模型名称（必填，≤64 字符） */
    private String name;
    /** 接口风格：acestep15=ACE-Step 1.5 异步任务 API，ace=旧版 /v1/tasks/run 同步 API（必填） */
    private String apiStyle;
    /** 供应商 ID（必填；服务地址与默认 API Key 来自该供应商） */
    private Long providerId;
    /** 模型名称（必填，≤128 字符） */
    private String model;
    /** API Key（可空：留空沿用供应商密钥；≤1024 字符） */
    private String apiKey;
    /** true 表示清除该模型已保存的 API Key */
    private Boolean clearApiKey;
    /** 排序（可空：新建排末尾，更新保持原值） */
    private Integer sortOrder;
    /** 启用（可空=停用；界面开关始终传值） */
    private Boolean enabled;
}