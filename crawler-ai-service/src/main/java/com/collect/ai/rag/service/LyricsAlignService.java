package com.collect.ai.rag.service;

import com.collect.ai.entity.AiMusicGeneration;
import com.collect.ai.mapper.AiMusicGenerationMapper;
import com.collect.ai.rag.config.WhisperxProperties;
import com.collect.common.exception.BizException;
import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * whisperX 歌词对齐：把生成音频发送到 whisperX 转写服务（官方 CLI 的 HTTP 封装，POST /transcribe），
 * 取回转写结果的词级时间戳，再经 {@link LyricsTimelineMatcher} 与已知歌词逐行匹配，
 * 行级时间轴保存到 ai_music_generation.lyrics_timeline（播放器据此精确同步歌词）。
 *
 * whisperX 服务只做转写、不支持「传入歌词强制对齐」，对齐质量取决于识别结果与歌词的吻合程度：
 * 匹配到的行取段/词级时间，未匹配的行按字符权重插值。服务地址/语言/超时来自 app.ai.whisperx
 * （音乐生成「接口配置」页可编辑、保存即生效）；地址为空时功能不可用。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LyricsAlignService {

    /** 音频大小上限：对齐需整段上传转写，超大文件直接拒绝 */
    private static final long MAX_AUDIO_BYTES = 200L * 1024 * 1024;
    /** 转写响应大小上限：转写 JSON 远小于音频，8MB 足够 */
    private static final int MAX_RESPONSE_BYTES = 8 * 1024 * 1024;
    /** 失败信息附加的服务日志尾部长度：whisperX 500 响应 detail.log 为完整 CLI 日志，截尾即可定位问题 */
    private static final int MAX_ERROR_LOG_CHARS = 300;

    /** 固定 HTTP/1.1：whisperX 服务（uvicorn）不支持 h2c 升级，JDK 客户端默认的升级探测会触发其 "Unsupported upgrade request" 告警 */
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private final AiMusicGenerationMapper generationMapper;
    private final MinioClient minioClient;
    private final WhisperxProperties properties;
    private final ObjectMapper objectMapper;

    /**
     * 对齐单条生成记录的歌词：转写音频 → 与歌词匹配 → 时间轴落库。
     * 仅记录所有者或管理员可操作；排队/生成中、无歌词或无音频的记录不可对齐。
     */
    public void align(Long id, Long userId, boolean admin) {
        AiMusicGeneration record = id == null ? null : generationMapper.selectById(id);
        if (record == null) {
            throw new BizException("生成记录不存在");
        }
        if (!admin && !Objects.equals(record.getUserId(), userId)) {
            throw new BizException("无权操作该生成记录");
        }
        if (MusicGenerationService.STATUS_QUEUED.equals(record.getStatus())
                || MusicGenerationService.STATUS_GENERATING.equals(record.getStatus())) {
            throw new BizException("记录正在生成中，暂无法对齐歌词，请等待生成完成");
        }
        if (!StringUtils.hasText(record.getLyrics())) {
            throw new BizException("该生成记录没有歌词，无法对齐");
        }
        if (!StringUtils.hasText(record.getAudioObject())) {
            throw new BizException("该生成记录没有音频文件，无法对齐");
        }
        if (!StringUtils.hasText(properties.getBaseUrl())) {
            throw new BizException("whisperX 歌词对齐服务未配置，请在「音乐生成 → 接口配置」填写服务地址");
        }

        byte[] audio = fetchAudio(record);
        LyricsTimelineMatcher.Transcript transcript = transcribe(audio, record);
        double fallbackDuration = record.getDurationSec() == null ? 0 : record.getDurationSec();
        LyricsTimelineMatcher.Timeline timeline =
                LyricsTimelineMatcher.match(record.getLyrics(), transcript, fallbackDuration);
        record.setLyricsTimeline(writeTimelineJson(timeline));
        record.setUpdateTime(LocalDateTime.now());
        generationMapper.updateById(record);
        log.info("whisperX 歌词对齐完成: id={}, language={}, lines={}, durationSec={}",
                id, timeline.language(), timeline.lines().size(), timeline.duration());
    }

    /** 从 MinIO 读取完整音频：先 stat 校验大小上限，再整段读入（转写需要完整文件） */
    private byte[] fetchAudio(AiMusicGeneration record) {
        StatObjectResponse stat;
        try {
            stat = minioClient.statObject(StatObjectArgs.builder()
                    .bucket(record.getAudioBucket()).object(record.getAudioObject()).build());
        } catch (Exception e) {
            throw new BizException("读取生成音频失败: " + e.getMessage());
        }
        if (stat.size() > MAX_AUDIO_BYTES) {
            throw new BizException("音频文件超过 200MB，无法对齐歌词");
        }
        try (InputStream stream = minioClient.getObject(GetObjectArgs.builder()
                .bucket(record.getAudioBucket()).object(record.getAudioObject()).build())) {
            return stream.readAllBytes();
        } catch (Exception e) {
            throw new BizException("读取生成音频失败: " + e.getMessage());
        }
    }

    /**
     * 调用 whisperX POST /transcribe：先按词级对齐转写（时间精度更高）；
     * 对齐模型不可用（如 wav2vec2 缓存损坏、显存不足）时自动降级 no_align 重试——
     * 转写仍可用，只是行级时间取段级（本服务匹配逻辑对无词级时间的段完全兼容）。
     */
    private LyricsTimelineMatcher.Transcript transcribe(byte[] audio, AiMusicGeneration record) {
        try {
            return doTranscribe(audio, record, false);
        } catch (BizException e) {
            log.warn("whisperX 词级对齐转写失败，自动降级 no_align 重试: {}", e.getMessage());
            return doTranscribe(audio, record, true);
        }
    }

    private LyricsTimelineMatcher.Transcript doTranscribe(byte[] audio, AiMusicGeneration record, boolean noAlign) {
        String boundary = "----CrawlerLyricsAlign" + UUID.randomUUID().toString().replace("-", "");
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri("transcribe"))
                .timeout(Duration.ofSeconds(Math.max(properties.getTimeoutSeconds(), 10)))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(buildMultipartBody(boundary, audio, record.getAudioFormat(), noAlign)));
        if (StringUtils.hasText(properties.getApiKey())) {
            builder.header("Authorization", "Bearer " + properties.getApiKey().trim());
        }
        HttpResponse<String> response;
        try {
            response = HTTP_CLIENT.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException("whisperX 转写请求被中断");
        } catch (Exception e) {
            throw new BizException("whisperX 转写请求失败: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
        String body = truncate(response.body(), MAX_RESPONSE_BYTES);
        if (response.statusCode() != 200) {
            throw new BizException(describeError(response.statusCode(), body));
        }
        return parseTranscript(body, objectMapper);
    }

    /** 拼接 whisperX 服务地址与端点路径：基础地址去掉尾部斜杠后拼接 */
    private URI uri(String path) {
        String base = properties.getBaseUrl().trim();
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return URI.create(base + "/" + path);
    }

    /** 构造 multipart/form-data 请求体：output_format/no_align/language 字段 + 音频文件 part */
    private byte[] buildMultipartBody(String boundary, byte[] audio, String audioFormat, boolean noAlign) {
        String format = StringUtils.hasText(audioFormat) ? audioFormat.trim().toLowerCase() : "wav";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeTextField(out, boundary, "output_format", "json");
        writeTextField(out, boundary, "no_align", noAlign ? "true" : "false");
        if (StringUtils.hasText(properties.getLanguage())) {
            writeTextField(out, boundary, "language", properties.getLanguage().trim());
        }
        byte[] head = ("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"audio." + format + "\"\r\n"
                + "Content-Type: " + contentTypeFor(format) + "\r\n\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] tail = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
        out.writeBytes(head);
        out.writeBytes(audio);
        out.writeBytes(tail);
        return out.toByteArray();
    }

    private void writeTextField(ByteArrayOutputStream out, String boundary, String name, String value) {
        out.writeBytes(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n"
                + value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    private static String contentTypeFor(String format) {
        return switch (format) {
            case "wav" -> "audio/wav";
            case "ogg" -> "audio/ogg";
            case "flac" -> "audio/flac";
            case "aac" -> "audio/aac";
            case "m4a" -> "audio/mp4";
            default -> "audio/mpeg";
        };
    }

    /**
     * 解析转写结果为归一化结构。whisperX 封装的成功响应为同步内联结果（实测格式）：
     * {status:"ok", job_id, model, result:{segments:[{start,end,text,words?}], language, duration?}, files:[...]}；
     * 兼容 segments/language 直接在顶层的形态。仅返回 job_id 而无内联 result 的异步形态暂不支持，给出明确错误。
     */
    static LyricsTimelineMatcher.Transcript parseTranscript(String body, ObjectMapper mapper) {
        JsonNode root;
        try {
            root = mapper.readTree(body);
        } catch (Exception e) {
            throw new BizException("whisperX 响应不是有效 JSON: " + truncate(body, 200));
        }
        JsonNode result = root.path("result");
        JsonNode segments = result.path("segments");
        if (!segments.isArray() || segments.isEmpty()) {
            // 兼容顶层形态（segments 不在 result 内）
            segments = root.path("segments");
        }
        if (!segments.isArray() || segments.isEmpty()) {
            String jobId = textOrNull(root.path("job_id"));
            if (jobId == null) {
                jobId = textOrNull(root.path("jobId"));
            }
            if (jobId != null) {
                throw new BizException("whisperX 服务返回了异步任务响应（job_id=" + jobId
                        + "，无内联 result），平台暂未实现从 /outputs 下载结果文件");
            }
            throw new BizException("whisperX 服务响应没有转写结果（segments），可能为纯音乐或识别失败");
        }
        String language = textOrNull(result.path("language"));
        if (language == null) {
            language = textOrNull(root.path("language"));
        }
        JsonNode durationNode = result.path("duration").isNumber() ? result.path("duration") : root.path("duration");
        Double duration = durationNode.isNumber() ? durationNode.asDouble() : null;
        List<LyricsTimelineMatcher.Segment> parsedSegments = new ArrayList<>();
        for (JsonNode segment : segments) {
            List<LyricsTimelineMatcher.Word> words = new ArrayList<>();
            JsonNode wordsNode = segment.path("words");
            if (wordsNode.isArray()) {
                for (JsonNode word : wordsNode) {
                    String wordText = textOrNull(word.path("word"));
                    if (wordText == null) {
                        wordText = textOrNull(word.path("text"));
                    }
                    if (wordText == null || !word.path("start").isNumber() || !word.path("end").isNumber()) {
                        continue;
                    }
                    words.add(new LyricsTimelineMatcher.Word(wordText,
                            word.path("start").asDouble(), word.path("end").asDouble()));
                }
            }
            double start = segment.path("start").isNumber() ? segment.path("start").asDouble() : 0;
            double end = segment.path("end").isNumber() ? segment.path("end").asDouble() : start;
            parsedSegments.add(new LyricsTimelineMatcher.Segment(start, end, segment.path("text").asText(""), words));
        }
        return new LyricsTimelineMatcher.Transcript(language, duration, parsedSegments);
    }

    private static String textOrNull(JsonNode node) {
        String text = node.asText("").trim();
        return text.isEmpty() ? null : text;
    }

    /**
     * 描述转写失败：whisperX 服务失败时返回 {"detail":{"message","exit_code","log"}}，
     * log 为完整 CLI 日志——附尾部片段便于定位 GPU 显存不足、模型下载失败等环境问题。
     */
    private String describeError(int statusCode, String body) {
        String detail = "";
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode detailNode = root.path("detail");
            String message = detailNode.path("message").asText("").trim();
            String log = detailNode.path("log").asText("").trim();
            if (!StringUtils.hasText(message)) {
                message = detailNode.path("error").path("message").asText("").trim();
            }
            detail = message;
            if (!StringUtils.hasText(detail)) {
                detail = truncate(body, MAX_ERROR_LOG_CHARS);
            } else if (StringUtils.hasText(log)) {
                String logTail = log;
                if (logTail.length() > MAX_ERROR_LOG_CHARS) {
                    logTail = logTail.substring(logTail.length() - MAX_ERROR_LOG_CHARS);
                }
                detail = detail + "；服务日志尾部：…" + logTail;
            }
        } catch (Exception e) {
            detail = truncate(body, MAX_ERROR_LOG_CHARS);
        }
        return "whisperX 转写失败（HTTP " + statusCode + "）"
                + (StringUtils.hasText(detail) ? "：" + detail : "（服务端无响应内容）");
    }

    /** 时间轴序列化为 JSON 落库（播放器直接解析；结构见迁移 120 注释） */
    private String writeTimelineJson(LyricsTimelineMatcher.Timeline timeline) {
        try {
            return objectMapper.writeValueAsString(timeline);
        } catch (Exception e) {
            throw new BizException("歌词时间轴序列化失败: " + e.getMessage());
        }
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength) + "…";
    }
}
