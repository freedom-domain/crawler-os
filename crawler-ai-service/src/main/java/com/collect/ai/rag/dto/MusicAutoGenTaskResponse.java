package com.collect.ai.rag.dto;

import lombok.Data;

import java.time.LocalDateTime;

/** 音乐自动生成任务 响应。 */
@Data
public class MusicAutoGenTaskResponse {
    private Long id;
    private String name;
    private String title;
    private Long chatModelId;
    private String theme;
    private String mood;
    private String style;
    private String instrument;
    private String prompt;
    private String lyrics;
    private Integer durationSec;
    private String language;
    private Long protocolId;
    private Boolean enabled;
    private Integer intervalMin;
    /** 上次触发时间（null 表示尚未触发） */
    private LocalDateTime lastRunTime;
    /** 下次触发时间（按上次触发 + 间隔推算；尚未触发时为 null，表示到期即触发） */
    private LocalDateTime nextRunTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
