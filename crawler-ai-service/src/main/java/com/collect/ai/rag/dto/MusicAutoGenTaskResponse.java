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
    /** 歌词模式（预置歌词时生效）：ARRANGE=文字不变、AI 仅改编排；REWRITE=文字作参考、AI 生成新内容并编排 */
    private String lyricsMode;
    private Integer durationSec;
    private String language;
    /** 协议档案 ID（可多选「、」连接/__random__ 哨兵；触发时从所选随机挑一个；空=默认协议） */
    private String protocolId;
    private Boolean enabled;
    private Integer intervalMin;
    /** 上次触发时间（null 表示尚未触发） */
    private LocalDateTime lastRunTime;
    /** 下次触发时间（按上次触发 + 间隔推算；尚未触发时为 null，表示到期即触发） */
    private LocalDateTime nextRunTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
