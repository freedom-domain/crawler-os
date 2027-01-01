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
    /** 生成参数全局兜底默认：时长（秒）；音乐生成模型（协议档案）可按模型配置覆盖 */
    private int defaultDurationSec = 200;
    /** 生成参数全局兜底默认：时长上限（秒），与音乐模型单次生成能力一致（ACE Music 模型 0.08–600）；模型可按模型配置覆盖 */
    private int maxDurationSec = 600;
    /** 生成参数全局兜底默认：时长下限（秒）；模型可按模型配置覆盖 */
    private int minDurationSec = 1;
    /** 生成参数全局兜底默认：推理步数；模型可覆盖 */
    private int defaultSteps = 15;
    /** 生成参数全局兜底默认：采样器模式（ace 旧版协议专有参数）；模型可覆盖 */
    private String defaultSamplerMode = "ab3";
    /** 生成参数全局兜底默认：循环深度（ace 旧版协议专有参数）；模型可覆盖 */
    private int defaultLoopDepth = 2;
    /** 生成参数全局兜底默认：歌词语言；模型可覆盖 */
    private String defaultLanguage = "auto";
    /** 自动生成任务最大排队数：「排队中/生成中」记录数达到该值时，定时任务本轮等待、不触发新生成（避免单线程生成队列积压）；≤0 表示不限制 */
    private int autoGenMaxQueue = 5;
    /** 歌词对齐引擎：whisperx=whisperX 转写匹配（默认）、stars=STARS 歌声强制对齐（见 StarsProperties） */
    private String alignEngine = "whisperx";
}
