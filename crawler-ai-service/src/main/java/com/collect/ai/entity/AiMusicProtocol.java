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

    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
