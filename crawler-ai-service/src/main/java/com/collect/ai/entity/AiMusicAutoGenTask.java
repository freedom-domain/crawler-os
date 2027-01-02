package com.collect.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 音乐自动生成任务（定时版 AI 一键生成）：保存「AI 一键生成」的选择参数
 * （AI 模型/主题/情绪/风格/乐器/风格描述）与生成配置；定时触发时先由 AI 创作
 * 歌词与风格描述，再传给音乐生成。生成记录归属 user_id（创建者）。
 */
@Data
@TableName("ai_music_auto_gen_task")
public class AiMusicAutoGenTask {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 创建者用户 ID（自动生成的记录归属该用户） */
    private Long userId;
    private String name;
    // 可空字段统一 updateStrategy=ALWAYS：updateById 默认 NOT_NULL 策略会跳过 null 值，
    // 导致编辑任务时清空这些字段（歌曲标题/歌词/主题等）保存不生效、旧值残留
    /** 歌曲标题（可空：填写后触发时直接作为歌曲标题，不再 AI 生成名称） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String title;
    /** AI 聊天模型 ID（一键生成创作歌词/描述用），NULL 用系统默认模型 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long chatModelId;
    /** 歌曲主题（AI 创作输入，可空；可多选「、」连接，触发时从所选随机挑一个；__random__=选项池随机） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String theme;
    /** 歌曲情绪（AI 创作输入，可空；可多选「、」连接，触发时从所选随机挑一个；__random__=选项池随机） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String mood;
    /** 音乐风格（AI 创作输入，也随生成保存进记录；可多选「、」连接，触发时从所选随机挑一个；__random__=选项池随机） */
    private String style;
    /** 主导乐器（可多选，用「、」连接，AI 创作输入，可空） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String instrument;
    /** 音乐风格描述（可选补充细节，AI 创作输入，可空） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String prompt;
    /** 任务预置歌词内容（留空由 AI 自由创作歌词） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String lyrics;
    /** 歌词模式（预置歌词时生效）：ARRANGE=文字保持不变、AI 仅改编排（段落结构/行序/重复/断句）；REWRITE=文字作参考、AI 生成新内容并编排 */
    private String lyricsMode;
    /** 时长（秒），NULL 用 AI 推荐时长 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer durationSec;
    /** 歌词语言代码，NULL 按所选模型默认 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String language;
    /** 协议档案 ID（可多选「、」连接，触发时从所选随机挑一个；__random__=全部协议随机；NULL=默认协议） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String protocolId;
    /** 生成间隔（分钟） */
    private Integer intervalMin;
    /** 是否启用：1=启用，0=停用 */
    private Integer enabled;
    /** 上次触发时间（NULL 表示尚未触发） */
    private LocalDateTime lastRunTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
