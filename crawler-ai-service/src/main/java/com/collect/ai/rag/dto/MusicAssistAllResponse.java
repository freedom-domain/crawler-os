package com.collect.ai.rag.dto;

import lombok.Data;

/** AI 一键生成结果：歌曲名称、音乐风格描述、歌词。 */
@Data
public class MusicAssistAllResponse {
    private String name;
    private String description;
    private String lyrics;
}