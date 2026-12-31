package com.collect.ai.rag.dto;

import lombok.Data;

/** 音乐生成记录编辑请求：仅更新记录信息，不重新生成音频。 */
@Data
public class MusicUpdateRequest {
    /** 记录名称（必填） */
    private String name;
    /** 音乐风格（可选） */
    private String style;
    /** 歌曲主题（可选） */
    private String theme;
    /** 歌曲情绪（可选） */
    private String mood;
    /** 音乐风格描述（必填） */
    private String prompt;
    /** 歌词（可选，空字符串表示纯音乐） */
    private String lyrics;
}
