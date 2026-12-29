package com.collect.ai.rag.dto;

import lombok.Data;

/** AI 一键生成结果：歌曲名称、推荐时长、音乐风格描述、歌词。 */
@Data
public class MusicAssistAllResponse {
    private String name;
    /** 推荐歌曲时长（秒） */
    private Integer durationSec;
    private String description;
    private String lyrics;
}
