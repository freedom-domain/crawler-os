package com.collect.ai.rag.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** STARS 歌声对齐服务配置：对生成音频与已知歌词做强制对齐（歌声转录/对齐框架，https://github.com/BurAndBY/STARS），
 *  产出字级/行级时间戳（lyrics_timeline 列），是 whisperX 转写匹配之外的对齐引擎选项。
 *  base-url 为空时 STARS 对齐不可用；music-dir/remote-music-dir 用于后端与 STARS 容器共享音频文件
 *  （STARS 服务只接受其容器内 /mnt 或 /data 下的音频路径，音频需先由后端从 MinIO 下载写入共享目录）。 */
@Data
@Component
@ConfigurationProperties(prefix = "app.ai.stars")
public class StarsProperties {

    /** STARS 对齐服务基础地址，如 http://192.168.31.2:8904；为空表示功能未配置 */
    private String baseUrl = "http://192.168.31.2:8904";
    /** 模型：chinese=中文、bilingual=中英双语（须与服务 /config 的 models 对应；英文歌词音素化暂不支持，仅中文模型可用） */
    private String model = "chinese";
    /** 对齐请求超时（秒）：GPU 推理通常分钟级，服务侧任务超时默认 7200 秒 */
    private int timeoutSeconds = 1200;
    /** 后端写对齐音频的目录：音频从 MinIO 下载写入此目录，须与 STARS 容器 bind-mount 共享 */
    private String musicDir = "/mnt/local/docker/stars/music";
    /** STARS 容器内可见的音频目录路径（与 musicDir 对应；宿主 /mnt/local/docker/stars 挂载为容器内 /data） */
    private String remoteMusicDir = "/data/music";
}