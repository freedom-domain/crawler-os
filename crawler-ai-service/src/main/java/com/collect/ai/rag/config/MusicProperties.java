package com.collect.ai.rag.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 音乐生成（ACE music）服务配置：服务地址、模型名称、API Key 与请求超时。 */
@Data
@Component
@ConfigurationProperties(prefix = "app.ai.music")
public class MusicProperties {

    /** 音乐生成服务基础地址，如 http://192.168.31.2:8989 */
    private String baseUrl = "http://192.168.31.2:8989";
    /** 模型名称，如 ace_music */
    private String model = "ace_music";
    /** API Key（服务未鉴权时留空） */
    private String apiKey = "";
}
