package com.collect.ai.rag.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** whisperX 歌词对齐服务配置：对音乐生成音频与歌词做强制对齐，产出行级/词级时间戳（ lyrics_timeline 列）。
 *  base-url 为空时「歌词对齐」功能不可用（对齐接口返回明确的未配置提示）。 */
@Data
@Component
@ConfigurationProperties(prefix = "app.ai.whisperx")
public class WhisperxProperties {

    /** whisperX 对齐服务基础地址，如 http://192.168.31.2:8200；为空表示功能未配置 */
    private String baseUrl = "";
    /** API Key（服务未鉴权时留空） */
    private String apiKey = "";
    /** 默认语言代码（如 zh/en）：空表示由服务端自动检测 */
    private String language = "";
    /** 对齐请求超时（秒）：CPU 上转写+对齐可达分钟级，默认放宽到 10 分钟 */
    private int timeoutSeconds = 600;
}