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
    private LocalDateTime updateTime;
}
