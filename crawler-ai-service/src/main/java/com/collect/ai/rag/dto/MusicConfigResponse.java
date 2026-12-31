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
    private LocalDateTime updateTime;
}