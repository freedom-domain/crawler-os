package com.collect.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("ai_model_provider")
public class AiModelProvider {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String name;
    private String providerType;
    private String baseUrl;
    private String apiKey;
    private String remark;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
