package com.collect.ai.rag.dto;

import lombok.Data;

/** AI 辅助生成请求：为音乐生成表单生成歌词 / 风格描述 / 名称；/assist-duration 复用本请求（仅使用 name/prompt/lyrics/chatModelId 上下文，type/style 不用）。 */
@Data
public class MusicAssistRequest {
    /** 生成类型：lyrics=歌词，description=音乐风格描述，name=歌曲名称 */
    private String type;
    /** 当前歌曲名称（作为上下文，可空） */
    private String name;
    /** 当前音乐风格描述（作为上下文，可空） */
    private String prompt;
    /** 用户选择/指定的音乐风格（一键生成用，可空；空则由风格描述决定） */
    private String style;
    /** 当前歌词（作为上下文，可空） */
    private String lyrics;
    /** 指定聊天模型 ID（可空；空则使用默认聊天模型） */
    private Long chatModelId;
}
