package com.collect.ai.rag.dto;

import lombok.Data;

import java.util.List;
import java.util.Map;

/** audio.cpp 模型加载/卸载相关 DTO：模型列表条目、加载/卸载请求与响应。 */
public final class AudioCppModelDtos {

    private AudioCppModelDtos() {}

    /** 模型加载/卸载请求：providerId 为 audio.cpp 供应商，model 为 audio.cpp 服务端注册的模型 ID（server.json 的 models[].id）。 */
    @Data
    public static class Request {
        private Long providerId;
        private String model;
    }

    /** 新增模型请求：在 audio.cpp 服务端注册并加载一个此前未配置的模型（转调 POST /v1/models/load）。 */
    @Data
    public static class AddRequest {
        private Long providerId;
        /** 模型 ID（服务端唯一标识，推理请求时作为 model 传入） */
        private String id;
        /** 服务端本地模型路径：GGUF 文件或完整模型包目录 */
        private String path;
        /** 模型家族实现名（决定加载器），如 pocket_tts、qwen3_asr */
        private String family;
        /** 任务路由（tts/asr/...），留空默认 tts */
        private String task;
        /** 运行模式 offline/streaming，留空默认 offline */
        private String mode;
        /** 后端设备索引（可选，留空用服务端默认设备） */
        private Integer device;
    }

    /** audio.cpp 模型条目（来自服务端 GET /v1/models）：loaded 表示当前是否已加载进内存。 */
    @Data
    public static class ModelInfo {
        private String id;
        private String family;
        private String task;
        private String mode;
        private boolean loaded;
        /** 是否来自服务端配置文件（server.json）；false 表示通过加载接口动态注册 */
        private boolean configured;
        /** 服务端本地模型路径（加载接口需要） */
        private String path;
        private Integer device;
        /** 已配置的会话选项（include_session_options=true 时返回）：加载时原样回传，避免触发重配置 */
        private Map<String, String> sessionOptions;
    }

    /** 模型加载响应（POST /v1/models/load）：reconfigured 表示本次加载是否变更了模型配置（会先卸载再按新配置重载）。 */
    @Data
    public static class LoadResponse {
        private String id;
        private boolean loaded;
        private boolean reconfigured;
    }

    /** 模型卸载响应：unloaded=实际卸载的模型 ID，notFound=未注册（已跳过）的模型 ID。 */
    @Data
    public static class UnloadResponse {
        private List<String> unloaded;
        private List<String> notFound;
    }

    /** 同步/恢复响应（双向对账）：
     *  restored=重新注册到模型服务（DB 有而服务没有的）；
     *  mirrored=补录进数据库备份（服务上有而 DB 没有的全部模型，含 server.json 配置的）；
     *  failed=任一方向的失败（「模型 ID：原因」）。两边已对齐的模型不计入任何列表。 */
    @Data
    public static class SyncResponse {
        private List<String> restored;
        private List<String> mirrored;
        private List<String> failed;
    }
}
