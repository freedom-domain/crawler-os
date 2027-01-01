package com.collect.ai.rag.dto;

import lombok.Data;

import java.time.LocalDateTime;

/** 音乐生成接口配置响应。 */
@Data
public class MusicConfigResponse {
    /** AI 辅助 token 预算：名称/描述/歌词/一键生成/时长推荐 */
    private Integer musicAssistNameTokens;
    private Integer musicAssistDescriptionTokens;
    private Integer musicAssistLyricsTokens;
    private Integer musicAssistAllTokens;
    private Integer musicAssistDurationTokens;
    /** whisperX 对齐服务地址（生效值：数据库未配置时按 yml/环境变量默认返回；空字符串表示功能停用） */
    private String whisperxBaseUrl;
    /** whisperX 默认语言代码（生效值；空=服务端自动检测） */
    private String whisperxLanguage;
    /** whisperX 对齐请求超时秒数（生效值） */
    private Integer whisperxTimeoutSeconds;
    /** 歌词对齐引擎（生效值：whisperx / stars） */
    private String alignEngine;
    /** STARS 对齐服务地址（生效值；空字符串表示功能停用） */
    private String starsBaseUrl;
    /** STARS 模型（生效值：chinese / bilingual） */
    private String starsModel;
    /** STARS 对齐请求超时秒数（生效值） */
    private Integer starsTimeoutSeconds;
    /** 后端写对齐音频的目录（生效值；与 STARS 容器共享挂载） */
    private String starsMusicDir;
    /** STARS 容器内可见的音频目录路径（生效值） */
    private String starsRemoteMusicDir;
    private LocalDateTime updateTime;
}
