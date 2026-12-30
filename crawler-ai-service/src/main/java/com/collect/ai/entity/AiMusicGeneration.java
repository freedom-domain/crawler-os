package com.collect.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 音乐生成历史记录：保存生成参数快照与 MinIO 音频对象信息。 */
@Data
@TableName("ai_music_generation")
public class AiMusicGeneration {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;
    private String name;
    private String modelName;
    /** 音乐风格（生成时选择，空字符串表示未选择） */
    private String style;
    private String prompt;
    private String lyrics;
    private Integer durationSec;
    private Integer seed;
    private Integer numInferenceSteps;
    private String samplerMode;
    private Integer loopDepth;
    private String language;
    /** 生成状态：GENERATING=生成中（先落库占位），COMPLETED=已完成 */
    private String status;
    private String audioBucket;
    private String audioObject;
    private String lyricsObject;
    private String audioFormat;
    private Long audioSize;
    private Integer sampleRate;
    private Integer channels;
    private Long elapsedMs;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
