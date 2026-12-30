package com.collect.ai.rag.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.time.LocalDateTime;

/** 音乐生成记录响应：包含生成参数快照与音频存储信息。 */
@Data
public class MusicGenerationResponse {
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;
    private String name;
    private String modelName;
    /** 音乐风格（生成时选择，空字符串表示未选择） */
    private String style;
    /** 歌曲主题（生成配置/自动生成任务选定，空字符串表示未选择） */
    private String theme;
    /** 歌曲情绪（生成配置/自动生成任务选定，空字符串表示未选择） */
    private String mood;
    private String prompt;
    private String lyrics;
    private Integer durationSec;
    private Integer seed;
    private Integer steps;
    private String samplerMode;
    private Integer loopDepth;
    private String language;
    /** 生成状态：GENERATING=生成中，COMPLETED=已完成 */
    private String status;
    /** 生成方式：MANUAL=手动生成，TASK=自动生成任务（定时触发/立即运行） */
    private String genSource;
    private String audioFormat;
    private Long audioSize;
    private Integer sampleRate;
    private Integer channels;
    private Long elapsedMs;
    private LocalDateTime createTime;
}
