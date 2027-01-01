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
    /** 音乐生成模型档案 ID（ai_music_protocol.id）：记录存 ID，列表/详情实时解析档案名称显示；历史记录为 NULL */
    private Long modelId;
    /** 音乐风格（生成时选择，空字符串表示未选择） */
    private String style;
    /** 歌曲主题（生成配置/自动生成任务选定，空字符串表示未选择） */
    private String theme;
    /** 歌曲情绪（生成配置/自动生成任务选定，空字符串表示未选择） */
    private String mood;
    private String prompt;
    private String lyrics;
    /** whisperX 对齐的歌词时间轴 JSON（行级/词级时间戳）；NULL 表示未对齐，歌词被编辑后清空 */
    private String lyricsTimeline;
    /** 歌词对齐状态：空=未对齐，ALIGNING=对齐中，ALIGNED=已对齐，FAILED=失败（异步对齐状态机） */
    private String alignStatus;
    /** 歌词对齐失败原因（alignStatus=FAILED 时有值） */
    private String alignError;
    private Integer durationSec;
    private Integer seed;
    private Integer numInferenceSteps;
    private String samplerMode;
    private Integer loopDepth;
    private String language;
    /** 生成状态：GENERATING=生成中（先落库占位），COMPLETED=已完成 */
    private String status;
    /** 生成方式：MANUAL=手动生成（生成表单/再次生成），TASK=自动生成任务（定时触发/立即运行） */
    private String genSource;
    /** 收藏标记：1=已收藏（禁止删除，需先取消收藏），0=未收藏（NULL 视为未收藏，兼容存量记录） */
    private Integer isFavorite;
    private String audioBucket;
    private String audioObject;
    /** 歌词 .txt 的 MinIO 对象路径（存量旧字段：新记录歌词只存数据库 lyrics 字段，不再上传 MinIO；仅删除存量记录时清理该对象） */
    private String lyricsObject;
    private String audioFormat;
    private Long audioSize;
    private Integer sampleRate;
    private Integer channels;
    private Long elapsedMs;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
