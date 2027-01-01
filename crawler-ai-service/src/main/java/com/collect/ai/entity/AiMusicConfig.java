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
    /** whisperX 对齐服务基础地址（NULL 沿用 yml/环境变量默认；空字符串表示停用歌词对齐） */
    private String whisperxBaseUrl;
    /** whisperX 默认语言代码（NULL 沿用默认；空=服务端自动检测） */
    private String whisperxLanguage;
    /** whisperX 对齐请求超时秒数（NULL 沿用默认 600） */
    private Integer whisperxTimeoutSeconds;
    /** 歌词对齐引擎：whisperx=转写匹配、stars=歌声强制对齐（NULL 沿用默认 whisperx） */
    private String alignEngine;
    /** STARS 对齐服务基础地址（NULL 沿用默认；空字符串表示停用 STARS 对齐） */
    private String starsBaseUrl;
    /** STARS 模型：chinese=中文、bilingual=中英双语（NULL 沿用默认 chinese） */
    private String starsModel;
    /** STARS 对齐请求超时秒数（NULL 沿用默认 1200） */
    private Integer starsTimeoutSeconds;
    /** 后端写对齐音频的目录（与 STARS 容器共享挂载；NULL 沿用默认） */
    private String starsMusicDir;
    /** STARS 容器内可见的音频目录路径（对应 starsMusicDir；NULL 沿用默认） */
    private String starsRemoteMusicDir;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
