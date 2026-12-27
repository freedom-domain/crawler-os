package com.collect.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("ai_tts_generation")
public class AiTtsGeneration {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;
    private Long ttsModelId;
    private String modelName;
    private String voice;
    private String content;
    private String audioBucket;
    private String audioObject;
    private String audioFormat;
    private Long audioSize;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}