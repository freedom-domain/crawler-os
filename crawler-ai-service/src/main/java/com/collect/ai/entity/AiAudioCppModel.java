package com.collect.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** audio.cpp 模型备份：记录服务端模型定义（经平台新增的模型 + 「同步/恢复」补录的全部模型，含 server.json 配置的）。
 *  audio.cpp 的动态注册只存于服务端内存、重启即丢失，本表保存定义以便服务重启后通过「同步/恢复」重新注册，
 *  使数据库成为服务端模型列表的完整镜像。 */
@Data
@TableName("ai_audio_cpp_model")
public class AiAudioCppModel {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long providerId;
    private String modelId;
    private String path;
    private String family;
    private String task;
    private String mode;
    private Integer device;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
