package com.collect.ai.rag.dto;

import lombok.Data;

/** 音乐生成接口配置更新请求：仅更新非 null 字段。 */
@Data
public class MusicConfigRequest {
    /** AI 辅助 token 预算（可空=不修改）：名称/描述/歌词/一键生成/时长推荐 */
    private Integer musicAssistNameTokens;
    private Integer musicAssistDescriptionTokens;
    private Integer musicAssistLyricsTokens;
    private Integer musicAssistAllTokens;
    private Integer musicAssistDurationTokens;
    /** whisperX 对齐服务地址（可空=不修改；空字符串=停用歌词对齐功能） */
    private String whisperxBaseUrl;
    /** whisperX 默认语言代码（可空=不修改；空=服务端自动检测） */
    private String whisperxLanguage;
    /** whisperX 对齐请求超时秒数（可空=不修改；范围 10-7200） */
    private Integer whisperxTimeoutSeconds;
    /** 歌词对齐引擎（可空=不修改：whisperx / stars） */
    private String alignEngine;
    /** STARS 对齐服务地址（可空=不修改；空字符串=停用 STARS 对齐功能） */
    private String starsBaseUrl;
    /** STARS 模型（可空=不修改：chinese / bilingual） */
    private String starsModel;
    /** STARS 对齐请求超时秒数（可空=不修改；范围 10-7200） */
    private Integer starsTimeoutSeconds;
    /** 后端写对齐音频的目录（可空=不修改；须为绝对路径，与 STARS 容器共享挂载） */
    private String starsMusicDir;
    /** STARS 容器内可见的音频目录路径（可空=不修改；须为绝对路径） */
    private String starsRemoteMusicDir;
}
