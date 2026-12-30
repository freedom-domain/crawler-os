package com.collect.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 音乐自动生成任务运行记录：每次运行（定时/立即）快照本次的全部参数与结果。
 * 含「随机」解析后的实际主题/情绪/风格、AI 创作内容与生成种子、生成的音乐记录 ID；失败时记录原因。
 */
@Data
@TableName("ai_music_auto_gen_task_run")
public class AiMusicAutoGenTaskRun {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long taskId;
    private Long userId;
    /** 触发方式：SCHEDULED=定时触发，MANUAL=立即运行 */
    private String triggerType;
    /** 运行结果：SUCCESS=成功，FAILED=失败 */
    private String status;
    /** 歌曲主题（「随机」已解析为实际值） */
    private String theme;
    /** 歌曲情绪（「随机」已解析为实际值） */
    private String mood;
    /** 音乐风格（「随机」已解析为实际值） */
    private String style;
    private String instrument;
    private String prompt;
    private Long chatModelId;
    /** 任务配置时长（秒），NULL 用 AI 推荐 */
    private Integer durationSec;
    private String language;
    private Long protocolId;
    /** AI 创作的歌曲名称 */
    private String aiName;
    /** AI 创作的风格描述（作为生成的 prompt） */
    private String aiDescription;
    /** AI 创作的歌词 */
    private String aiLyrics;
    /** AI 推荐时长（秒） */
    private Integer aiDurationSec;
    /** 本次生成随机种子 */
    private Integer seed;
    /** 生成的音乐记录 ID（成功时） */
    private Long generationId;
    /** 失败原因 */
    private String errorMessage;
    private LocalDateTime createTime;
}