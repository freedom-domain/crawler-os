package com.collect.ai.rag.dto;

import lombok.Data;

import java.time.LocalDateTime;

/** 音乐自动生成任务运行记录 响应：本次运行的全部参数快照与结果。 */
@Data
public class MusicAutoGenTaskRunResponse {
    private Long id;
    private Long taskId;
    /** 触发方式：SCHEDULED=定时触发，MANUAL=立即运行 */
    private String triggerType;
    /** 运行结果：SUCCESS=成功，FAILED=失败 */
    private String status;
    private String theme;
    private String mood;
    private String style;
    private String instrument;
    private String prompt;
    private Long chatModelId;
    private Integer durationSec;
    private String language;
    private Long protocolId;
    private String aiName;
    private String aiDescription;
    private String aiLyrics;
    private Integer aiDurationSec;
    private Integer seed;
    private Long generationId;
    private String errorMessage;
    private LocalDateTime createTime;
}