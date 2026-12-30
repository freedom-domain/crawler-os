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
}
