package com.collect.ai.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 音乐生成接口配置（AI 辅助 Token 预算）：数据库持久化单行，启动时加载应用，保存即生效。服务地址/模型名称/API Key 与生成参数默认值由协议档案管理（ai_music_protocol）。 */
@Data
@TableName("ai_music_config")
public class AiMusicConfig {

    /** 配置标识：固定值 default（单行） */
    @TableId
    private String id;

    /** AI 辅助 token 预算：AI 名称（含推理模型思考 token，NULL 按默认值） */
    private Integer musicAssistNameTokens;
    /** AI 辅助 token 预算：AI 描述 */
    private Integer musicAssistDescriptionTokens;
    /** AI 辅助 token 预算：AI 歌词 */
    private Integer musicAssistLyricsTokens;
    /** AI 辅助 token 预算：一键生成 */
    private Integer musicAssistAllTokens;
    /** AI 辅助 token 预算：AI 时长推荐 */
    private Integer musicAssistDurationTokens;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
