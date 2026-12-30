package com.collect.ai.rag.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.collect.ai.entity.AiTtsGeneration;
import com.collect.ai.entity.AiTtsModel;
import com.collect.ai.mapper.AiTtsGenerationMapper;
import com.collect.ai.rag.dto.TtsGenerateRequest;
import com.collect.ai.rag.dto.TtsGenerationResponse;
import com.collect.common.exception.BizException;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** 语音合成生成：调用 OpenAI 兼容的 /audio/speech 接口合成音频，保存到 MinIO 并记录历史。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TtsGenerationService {

    private static final int MAX_TEXT_LENGTH = 4096;
    private static final int MAX_VOICE_LENGTH = 64;
    private static final long MAX_AUDIO_BYTES = 64L * 1024 * 1024;
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    private static final Map<String, String> AUDIO_EXTENSIONS = Map.of(
            "audio/mpeg", "mp3", "audio/mp3", "mp3", "audio/wav", "wav", "audio/x-wav", "wav",
            "audio/ogg", "ogg", "audio/flac", "flac", "audio/aac", "aac",
            "audio/mp4", "m4a", "audio/x-m4a", "m4a");

    private final AiTtsGenerationMapper generationMapper;
    private final TtsModelService ttsModelService;
    private final MinioClient minioClient;
    private final ObjectMapper objectMapper;

    @Value("${minio.tts-bucket:crawler-tts}")
    private String ttsBucket;

    /** 提交一次语音合成：校验文本与模型配置，调用 TTS 服务，音频写入 MinIO 后落库。 */
    public TtsGenerationResponse generate(Long userId, TtsGenerateRequest request) {
        if (request == null || request.getModelId() == null) {
            throw new BizException("请选择语音合成模型");
        }
        String text = request.getText() == null ? "" : request.getText().trim();
        if (!StringUtils.hasText(text)) {
            throw new BizException("请输入要合成的文本");
        }
        if (text.codePointCount(0, text.length()) > MAX_TEXT_LENGTH) {
            throw new BizException("合成文本不能超过 " + MAX_TEXT_LENGTH + " 个字符");
        }
        String voice = request.getVoice() == null ? "" : request.getVoice().trim();
        if (voice.length() > MAX_VOICE_LENGTH) {
            throw new BizException("音色参数长度不能超过 " + MAX_VOICE_LENGTH + " 个字符");
        }
        AiTtsModel model = ttsModelService.requireModelEntity(request.getModelId());
        // audio.cpp 本地服务默认无鉴权，无需 API Key；其余供应商必须配置密钥
        if (!ModelProviderService.isAudioCpp(model.getTtsProvider()) && !StringUtils.hasText(model.getApiKey())) {
            throw new BizException("语音合成模型「" + model.getName() + "」未配置 API Key");
        }
        AudioResult audio = synthesize(model, text, voice);
        String objectName = uploadAudio(audio.bytes(), audio.extension());

        LocalDateTime now = LocalDateTime.now();
        AiTtsGeneration record = new AiTtsGeneration();
        record.setUserId(userId);
        record.setTtsModelId(model.getId());
        record.setModelName(model.getName());
        record.setVoice(voice);
        record.setContent(text);
        record.setAudioBucket(ttsBucket);
        record.setAudioObject(objectName);
        record.setAudioFormat(audio.extension());
        record.setAudioSize((long) audio.bytes().length);
        record.setCreateTime(now);
        record.setUpdateTime(now);
        generationMapper.insert(record);
        return toResponse(record);
    }

    /** 分页查询当前用户的合成历史，按 ID 倒序；keyword 匹配合成文本。 */
    public IPage<TtsGenerationResponse> page(Long userId, long current, long size, String keyword) {
        LambdaQueryWrapper<AiTtsGeneration> query = new LambdaQueryWrapper<AiTtsGeneration>()
                .eq(AiTtsGeneration::getUserId, userId)
                .like(StringUtils.hasText(keyword), AiTtsGeneration::getContent,
                        keyword == null ? "" : keyword.trim())
                .orderByDesc(AiTtsGeneration::getId);
        IPage<AiTtsGeneration> records = generationMapper.selectPage(
                new Page<>(safeCurrent(current), safeSize(size)), query);
        return records.convert(this::toResponse);
    }

    /** 读取合成音频字节；仅记录所有者或管理员可访问。 */
    public AudioAsset getAudio(Long id, Long userId, boolean admin) {
        AiTtsGeneration record = requireRecord(id);
        if (!admin && !Objects.equals(record.getUserId(), userId)) {
            throw new BizException("无权访问该合成记录");
        }
        try (InputStream input = minioClient.getObject(GetObjectArgs.builder()
                .bucket(record.getAudioBucket()).object(record.getAudioObject()).build())) {
            byte[] bytes = input.readNBytes((int) MAX_AUDIO_BYTES + 1);
            if (bytes.length > MAX_AUDIO_BYTES) {
                throw new BizException("音频文件超过大小限制");
            }
            return new AudioAsset(bytes, contentTypeFor(record.getAudioFormat()), record.getAudioFormat());
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException("读取合成音频失败: " + e.getMessage());
        }
    }

    /** 删除合成记录；仅记录所有者或管理员可删除，MinIO 音频尽力删除。 */
    public void delete(Long id, Long userId, boolean admin) {
        AiTtsGeneration record = requireRecord(id);
        if (!admin && !Objects.equals(record.getUserId(), userId)) {
            throw new BizException("无权删除该合成记录");
        }
        generationMapper.deleteById(record.getId());
        try {
            minioClient.removeObject(RemoveObjectArgs.builder()
                    .bucket(record.getAudioBucket()).object(record.getAudioObject()).build());
        } catch (Exception e) {
            log.warn("删除 TTS 音频对象失败（记录已删除）: bucket={}, object={}, error={}",
                    record.getAudioBucket(), record.getAudioObject(), e.getMessage());
        }
    }

    private AudioResult synthesize(AiTtsModel model, String text, String voice) {
        URI uri = createSpeechUri(model.getTtsProvider(), model.getTtsBaseUrl());
        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", model.getTtsModel());
        body.put("input", text);
        if (StringUtils.hasText(voice)) {
            body.put("voice", voice);
        }
        // audio.cpp 未启用可选 MP3 编码前端时按 WAV 返回，扩展名以响应 content-type 为准
        body.put("response_format", "mp3");
        String requestBody = objectMapper.writeValueAsString(body);
        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder()
                .uri(uri)
                .timeout(Duration.ofSeconds(180))
                .header("Content-Type", "application/json");
        if (StringUtils.hasText(model.getApiKey())) {
            requestBuilder.header("Authorization", "Bearer " + model.getApiKey().trim());
        }
        HttpRequest httpRequest = requestBuilder
                .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
                .build();
        long startNanos = System.nanoTime();
        try {
            HttpResponse<InputStream> response =
                    HTTP_CLIENT.send(httpRequest, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream responseBody = response.body()) {
                byte[] bytes = responseBody.readNBytes((int) MAX_AUDIO_BYTES + 1);
                if (bytes.length > MAX_AUDIO_BYTES) {
                    throw new BizException("合成音频超过大小限制");
                }
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    String detail = extractErrorMessage(bytes);
                    throw new BizException("语音合成失败，服务返回 HTTP " + response.statusCode()
                            + (StringUtils.hasText(detail) ? "：" + detail : ""));
                }
                if (bytes.length == 0) {
                    throw new BizException("语音合成失败，服务返回空音频");
                }
                String contentType = response.headers().firstValue("content-type")
                        .orElse("").toLowerCase().split(";")[0].trim();
                String extension = AUDIO_EXTENSIONS.getOrDefault(contentType, "mp3");
                long elapsedMs = Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
                log.info("TTS 合成完成: model={}, voice={}, status={}, audioBytes={}, format={}, elapsedMs={}",
                        model.getTtsModel(), voice, response.statusCode(), bytes.length, extension, elapsedMs);
                return new AudioResult(bytes, extension);
            }
        } catch (BizException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException("语音合成被中断");
        } catch (Exception e) {
            throw new BizException("语音合成失败，请检查模型的服务地址、API Key 和模型名称");
        }
    }

    /** 构建 /audio/speech 请求地址；audio.cpp 供应商的服务地址未带 /vN 版本前缀时自动补全（接口位于 /v1 下）。 */
    static URI createSpeechUri(String providerType, String baseUrl) {
        URI baseUri;
        try {
            baseUri = URI.create(baseUrl == null ? "" : baseUrl.trim());
        } catch (Exception e) {
            throw new BizException("TTS 模型服务地址格式不正确");
        }
        String scheme = baseUri.getScheme();
        if (!Set.of("http", "https").contains(scheme == null ? "" : scheme.toLowerCase())
                || !StringUtils.hasText(baseUri.getHost())
                || baseUri.getUserInfo() != null
                || baseUri.getQuery() != null
                || baseUri.getFragment() != null) {
            throw new BizException("TTS 模型服务地址必须是无凭据、无查询参数的 HTTP 或 HTTPS URL");
        }
        String path = baseUri.getPath() == null ? "" : baseUri.getPath().replaceAll("/+$", "");
        if (ModelProviderService.isAudioCpp(providerType) && !path.matches("(?i).*/v[0-9]+$")) {
            path = path + "/v1";
        }
        return URI.create(scheme.toLowerCase() + "://" + baseUri.getHost()
                + (baseUri.getPort() == -1 ? "" : ":" + baseUri.getPort())
                + path + "/audio/speech");
    }

    private String uploadAudio(byte[] audio, String extension) {
        String objectName = "tts/" + UUID.randomUUID().toString().replace("-", "") + "." + extension;
        try {
            boolean exists = minioClient.bucketExists(BucketExistsArgs.builder().bucket(ttsBucket).build());
            if (!exists) {
                minioClient.makeBucket(MakeBucketArgs.builder().bucket(ttsBucket).build());
            }
            minioClient.putObject(PutObjectArgs.builder()
                    .bucket(ttsBucket).object(objectName)
                    .stream(new ByteArrayInputStream(audio), audio.length, -1)
                    .contentType(contentTypeFor(extension))
                    .build());
            return objectName;
        } catch (Exception e) {
            throw new BizException("保存合成音频失败: " + e.getMessage());
        }
    }

    private AiTtsGeneration requireRecord(Long id) {
        AiTtsGeneration record = id == null ? null : generationMapper.selectById(id);
        if (record == null) {
            throw new BizException("合成记录不存在");
        }
        return record;
    }

    private TtsGenerationResponse toResponse(AiTtsGeneration record) {
        TtsGenerationResponse response = new TtsGenerationResponse();
        response.setId(record.getId());
        response.setTtsModelId(record.getTtsModelId());
        response.setModelName(record.getModelName());
        response.setVoice(record.getVoice());
        response.setContent(record.getContent());
        response.setAudioFormat(record.getAudioFormat());
        response.setAudioSize(record.getAudioSize());
        response.setCreateTime(record.getCreateTime());
        return response;
    }

    private static String contentTypeFor(String extension) {
        return switch (extension == null ? "" : extension) {
            case "wav" -> "audio/wav";
            case "ogg" -> "audio/ogg";
            case "flac" -> "audio/flac";
            case "aac" -> "audio/aac";
            case "m4a" -> "audio/mp4";
            default -> "audio/mpeg";
        };
    }

    private String extractErrorMessage(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return "";
        }
        try {
            JsonNode root = objectMapper.readTree(new String(bytes, StandardCharsets.UTF_8));
            JsonNode error = root.path("error");
            String message = error.isObject() ? error.path("message").asText("") : error.asText("");
            if (!StringUtils.hasText(message)) {
                message = root.path("message").asText("");
            }
            message = message.trim();
            if (message.length() > 300) {
                message = message.substring(0, 300);
            }
            return message;
        } catch (Exception e) {
            return "";
        }
    }

    private static long safeCurrent(long current) {
        return Math.max(1, current);
    }

    private static long safeSize(long size) {
        return Math.min(100, Math.max(1, size));
    }

    private record AudioResult(byte[] bytes, String extension) {
    }

    /** 音频读取结果：字节、内容类型与文件扩展名。 */
    public record AudioAsset(byte[] bytes, String contentType, String extension) {
    }
}
