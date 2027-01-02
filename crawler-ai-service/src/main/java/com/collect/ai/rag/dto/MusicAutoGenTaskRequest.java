package com.collect.ai.rag.dto;

import lombok.Data;

/**
 * 音乐自动生成任务 创建/更新请求（定时版 AI 一键生成）：保存「AI 一键生成」的选择参数
 * 与生成配置；触发时先由 AI 据选择参数创作歌词/风格描述，再传给音乐生成。
 * 至少需要主题/情绪/风格/乐器/风格描述之一（与 AI 一键生成校验一致）。
 */
@Data
public class MusicAutoGenTaskRequest {
    /** 任务名称（可选，列表展示用） */
    private String name;
    /** 歌曲标题（可选：填写后直接作为歌曲标题，不再 AI 生成名称） */
    private String title;
    /** AI 聊天模型 ID（一键生成创作歌词/描述用），空用系统默认模型 */
    private Long chatModelId;
    /** 歌曲主题（AI 创作输入，可空；可多选「、」连接，触发时从所选随机挑一个；__random__=选项池随机） */
    private String theme;
    /** 歌曲情绪（AI 创作输入，可空；可多选「、」连接，触发时从所选随机挑一个；__random__=选项池随机） */
    private String mood;
    /** 音乐风格（AI 创作输入，也随生成保存进记录；可多选「、」连接，触发时从所选随机挑一个；__random__=选项池随机） */
    private String style;
    /** 主导乐器（可多选，用「、」连接，AI 创作输入，可空） */
    private String instrument;
    /** 音乐风格描述（可选补充细节，AI 创作输入，可空） */
    private String prompt;
    /** 任务预置歌词内容（可空：留空由 AI 创作歌词） */
    private String lyrics;
    /** 歌词模式（预置歌词时生效，空默认 ARRANGE）：ARRANGE=文字不变、AI 仅改编排；REWRITE=文字作参考、AI 生成新内容并编排 */
    private String lyricsMode;
    /** 时长（秒），空用 AI 推荐时长 */
    private Integer durationSec;
    /** 歌词语言代码，空按所选模型默认 */
    private String language;
    /** 协议档案 ID（可选；可多选「、」连接，触发时从所选随机挑一个；__random__=全部协议随机；空使用默认协议） */
    private String protocolId;
    /** 生成间隔（分钟），必填，1 分钟 ~ 1 周 */
    private Integer intervalMin;
    /** 是否启用（缺省启用） */
    private Boolean enabled;
}
