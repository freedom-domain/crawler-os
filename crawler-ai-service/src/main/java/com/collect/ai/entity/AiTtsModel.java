package com.collect.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("ai_tts_model")
public class AiTtsModel {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String name;
    private Long providerId;
    private String ttsProvider;
    private String ttsBaseUrl;
    private String ttsModel;
    private String apiKey;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
