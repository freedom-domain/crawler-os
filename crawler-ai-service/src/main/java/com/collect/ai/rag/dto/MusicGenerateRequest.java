package com.collect.ai.rag.dto;

import lombok.Data;

/** 音乐生成请求：参数与 ACE music /v1/tasks/run 接口对齐，空值使用服务端默认。 */
@Data
public class MusicGenerateRequest {
    /** 记录名称（可选，留空按风格描述自动生成，可事后重命名） */
    private String name;
    /** 音乐风格（可选，生成表单/一键生成选定后随记录保存） */
    private String style;
    /** 歌曲主题（可选，继承生成配置选择或自动生成任务选择，随记录保存） */
    private String theme;
    /** 歌曲情绪（可选，继承生成配置选择或自动生成任务选择，随记录保存） */
    private String mood;
    /** 音乐风格描述（必填） */
    private String prompt;
    /** 歌词（可选，空字符串表示纯音乐） */
    private String lyrics;
    /** 时长（秒），默认 200 */
    private Integer durationSec;
    /** 随机种子，默认 42 */
    private Integer seed;
    /** 推理步数（num_inference_steps），默认 15 */
    private Integer steps;
    /** 采样器模式，默认 ab3 */
    private String samplerMode;
    /** 循环深度，默认 2 */
    private Integer loopDepth;
    /** 歌词语言，默认 auto */
    private String language;
    /** 协议档案 ID（可选，见 ai_music_protocol 管理）；空值使用第一个启用的档案 */
    private Long protocolId;
}
