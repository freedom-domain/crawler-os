package com.collect.ai.rag.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 音乐生成服务配置：双协议档案——ACE-Step 1.5（主档案）与 ACE music 旧版（ace 前缀档案），API Key 共用。 */
@Data
@Component
@ConfigurationProperties(prefix = "app.ai.music")
public class MusicProperties {

    /** ACE-Step 1.5 服务基础地址（主档案），如 http://192.168.31.2:8191 */
    private String baseUrl = "http://192.168.31.2:8191";
    /** ACE-Step 1.5 模型名称，如 acestep-v15-turbo */
    private String model = "acestep-v15-turbo";
    /** ACE music（旧版）服务基础地址，如 http://192.168.31.2:8989 */
    private String aceBaseUrl = "http://192.168.31.2:8989";
    /** ACE music（旧版）模型名称，如 ace_music */
    private String aceModel = "ace_music";
    /** API Key（两种协议共用，服务未鉴权时留空） */
    private String apiKey = "";
    /** 音乐 AI 辅助 token 预算：AI 名称（含推理模型思考 token，实际生效按聊天模型上下文长度钳制） */
    private int musicAssistNameTokens = 1000;
    /** 音乐 AI 辅助 token 预算：AI 描述 */
    private int musicAssistDescriptionTokens = 1500;
    /** 音乐 AI 辅助 token 预算：AI 歌词 */
    private int musicAssistLyricsTokens = 3000;
    /** 音乐 AI 辅助 token 预算：一键生成（完整歌词 JSON + 思考预算） */
    private int musicAssistAllTokens = 8000;
    /** 音乐 AI 辅助 token 预算：AI 时长推荐 */
    private int musicAssistDurationTokens = 1000;
}
