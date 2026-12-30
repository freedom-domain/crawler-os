package com.collect.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 音乐生成协议档案：接口风格对应的服务地址与模型名称，可增删改查管理，生成表单按此选择。 */
@Data
@TableName("ai_music_protocol")
public class AiMusicProtocol {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 协议名称（生成表单下拉显示） */
    private String name;

    /** 接口风格：acestep15=ACE-Step 1.5 异步任务 API，ace=旧版 /v1/tasks/run 同步 API */
    private String apiStyle;

    /** 供应商 ID（关联后服务地址与 API Key 跟随供应商；为空表示档案直接使用自身配置，启动种子档案为空） */
    private Long providerId;

    /** 服务基础地址（关联供应商时保存供应商地址快照，供应商变更时同步） */
    private String baseUrl;

    /** 模型名称 */
    private String model;

    /** API Key（未单独配置时沿用供应商密钥，服务未鉴权时留空） */
    private String apiKey;

    /** 排序（生成表单下拉升序） */
    private Integer sortOrder;

    /** 启用：1=启用 0=停用 */
    private Integer enabled;

    /** 默认模型：1=默认（生成表单默认选中，全局唯一） */
    private Integer isDefault;

    /** 生成参数默认：时长（秒），NULL 按 MusicProperties 全局默认 */
    private Integer defaultDurationSec;
    /** 生成参数：时长上限（秒），与模型单次生成上限一致，NULL 按 MusicProperties 全局默认 */
    private Integer maxDurationSec;
    /** 生成参数：时长下限（秒），NULL 按 MusicProperties 全局默认 */
    private Integer minDurationSec;
    /** 生成参数默认：推理步数 */
    private Integer defaultSteps;
    /** 生成参数默认：采样器模式（ace 旧版协议专有参数） */
    private String defaultSamplerMode;
    /** 生成参数默认：循环深度（ace 旧版协议专有参数） */
    private Integer defaultLoopDepth;
    /** 生成参数默认：歌词语言 */
    private String defaultLanguage;
    /** 音频格式：mp3/wav，仅 ACE-Step 1.5 协议生效，NULL 按默认 mp3 */
    private String audioFormat;

    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
