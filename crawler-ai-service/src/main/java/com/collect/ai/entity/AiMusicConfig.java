package com.collect.ai.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 音乐生成接口配置（ACE music 服务地址/模型名称/API Key）：数据库持久化单行，启动时加载应用，保存即生效。 */
@Data
@TableName("ai_music_config")
public class AiMusicConfig {

    /** 配置标识：固定值 default（单行） */
    @TableId
    private String id;

    /** 音乐生成服务基础地址 */
    private String baseUrl;
    /** 模型名称，如 ace_music */
    private String model;
    /** API Key（服务未鉴权时留空） */
    private String apiKey;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}