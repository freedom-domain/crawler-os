package com.collect.ai.rag.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.collect.ai.entity.AiMusicGeneration;
import com.collect.ai.mapper.AiMusicGenerationMapper;
import com.collect.ai.rag.config.MusicProperties;
import com.collect.ai.rag.dto.MusicGenerateRequest;
import com.collect.ai.rag.dto.MusicGenerationResponse;
import com.collect.common.exception.BizException;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 音乐生成：调用 ACE music 兼容的 /v1/tasks/run 接口生成音频，保存到 MinIO 并记录历史与生成参数。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MusicGenerationService {

    private static final int MAX_PROMPT_LENGTH = 2000;
    private static final int MAX_LYRICS_LENGTH = 20000;
    private static final int MAX_NAME_LENGTH = 128;
    /** 未填写名称时，按风格描述前 N 个字符自动生成默认名称 */
    private static final int DEFAULT_NAME_PROMPT_LIMIT = 30;
    private static final int MIN_DURATION_SEC = 1;
    private static final int MAX_DURATION_SEC = 600;
    private static final int MAX_INFERENCE_STEPS = 50;
    private static final int MAX_LOOP_DEPTH = 8;
    private static final int MAX_SAMPLER_MODE_LENGTH = 32;
    private static final int MAX_LANGUAGE_LENGTH = 16;
    /** 批量删除单次上限 */
    private static final int MAX_BATCH_DELETE_SIZE = 100;
    private static final long MAX_AUDIO_BYTES = 200L * 1024 * 1024;
    /** 音频大小上限对应的 base64 字符串长度（每 3 字节编码为 4 字符），用于放宽响应解析的字符串限制 */
    private static final int MAX_BASE64_LENGTH = (int) ((MAX_AUDIO_BYTES / 3 + 1) * 4);
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    /**
     * 音乐响应专用解析器：响应内嵌 base64 音频，长时长歌曲的 base64 字符串会超过
     * Jackson 默认 2000 万字符的字符串长度限制（StreamConstraintsException，表现为“响应不是有效 JSON”），
     * 这里按音频大小上限放宽。请求体构建仍使用注入的共享 mapper。
     */
    private static final ObjectMapper RESPONSE_MAPPER = JsonMapper.builder(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder()
                    .maxStringLength(MAX_BASE64_LENGTH)
                    .build())
            .build())
            .build();

    /** 生成状态：生成中。记录先以此状态落库占位，生成完成后更新；服务重启后残留的生成中记录启动时清理 */
    public static final String STATUS_GENERATING = "GENERATING";
    /** 生成状态：已完成 */
    public static final String STATUS_COMPLETED = "COMPLETED";

    private final AiMusicGenerationMapper generationMapper;
    private final MinioClient minioClient;
    private final MusicProperties musicProperties;
    private final ObjectMapper objectMapper;

    @Value("${minio.music-bucket:crawler-music}")
    private String musicBucket;

    /**
     * 生成任务后台执行线程池：/generate 只做参数校验、落库占位与任务提交，立即返回「生成中」记录，
     * 避免分钟级生成期间长连接被网关超时切断（504）；单线程串行执行（音乐服务通常一次只处理一个任务）。
     * 守护线程：进程退出时在途任务被中断，残留的 GENERATING 记录由下次启动的 cleanStaleGeneratingRecords 清理。
     */
    private final ExecutorService generateExecutor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "music-generate");
        thread.setDaemon(true);
        return thread;
    });

    /** 提交一次音乐生成：校验参数并落库占位，生成任务在后台线程执行，请求立即返回。 */
    public MusicGenerationResponse generate(Long userId, MusicGenerateRequest request) {
        if (request == null) {
            throw new BizException("请提供音乐生成参数");
        }
        String prompt = request.getPrompt() == null ? "" : request.getPrompt().trim();
        if (!StringUtils.hasText(prompt)) {
            throw new BizException("请输入音乐风格描述");
        }
        if (prompt.codePointCount(0, prompt.length()) > MAX_PROMPT_LENGTH) {
            throw new BizException("音乐风格描述不能超过 " + MAX_PROMPT_LENGTH + " 个字符");
        }
        String lyrics = request.getLyrics() == null ? "" : request.getLyrics();
        if (lyrics.codePointCount(0, lyrics.length()) > MAX_LYRICS_LENGTH) {
            throw new BizException("歌词不能超过 " + MAX_LYRICS_LENGTH + " 个字符");
        }
        int durationSec = request.getDurationSec() == null ? 200 : request.getDurationSec();
        if (durationSec < MIN_DURATION_SEC || durationSec > MAX_DURATION_SEC) {
            throw new BizException("时长必须在 " + MIN_DURATION_SEC + "-" + MAX_DURATION_SEC + " 秒之间");
        }
        int seed = request.getSeed() == null ? 42 : request.getSeed();
        int steps = request.getSteps() == null ? 15 : request.getSteps();
        if (steps < 1 || steps > MAX_INFERENCE_STEPS) {
            throw new BizException("推理步数必须在 1-" + MAX_INFERENCE_STEPS + " 之间");
        }
        String samplerMode = StringUtils.hasText(request.getSamplerMode())
                ? request.getSamplerMode().trim() : "ab3";
        if (samplerMode.length() > MAX_SAMPLER_MODE_LENGTH) {
            throw new BizException("采样器模式长度不能超过 " + MAX_SAMPLER_MODE_LENGTH + " 个字符");
        }
        int loopDepth = request.getLoopDepth() == null ? 2 : request.getLoopDepth();
        if (loopDepth < 1 || loopDepth > MAX_LOOP_DEPTH) {
            throw new BizException("循环深度必须在 1-" + MAX_LOOP_DEPTH + " 之间");
        }
        String language = StringUtils.hasText(request.getLanguage())
                ? request.getLanguage().trim() : "auto";
        if (language.length() > MAX_LANGUAGE_LENGTH) {
            throw new BizException("语言参数长度不能超过 " + MAX_LANGUAGE_LENGTH + " 个字符");
        }
        String name = request.getName() == null ? "" : request.getName().trim();
        if (name.length() > MAX_NAME_LENGTH) {
            throw new BizException("名称不能超过 " + MAX_NAME_LENGTH + " 个字符");
        }
        if (!StringUtils.hasText(name)) {
            name = defaultNameFromPrompt(prompt);
        }

        // 先落库"生成中"记录：页面刷新后前端可据此从历史中回显未完成任务并轮询结果
        LocalDateTime now = LocalDateTime.now();
        AiMusicGeneration record = new AiMusicGeneration();
        record.setUserId(userId);
        record.setName(name);
        record.setModelName(musicProperties.getModel());
        record.setPrompt(prompt);
        record.setLyrics(lyrics);
        record.setDurationSec(durationSec);
        record.setSeed(seed);
        record.setNumInferenceSteps(steps);
        record.setSamplerMode(samplerMode);
        record.setLoopDepth(loopDepth);
        record.setLanguage(language);
        record.setStatus(STATUS_GENERATING);
        record.setCreateTime(now);
        record.setUpdateTime(now);
        generationMapper.insert(record);

        // 提交后台生成任务：请求立即返回「生成中」记录，完成状态由前端轮询历史跟踪，
        // 避免分钟级生成期间长连接被网关超时切断（504）
        generateExecutor.submit(() -> runGeneration(record, prompt, lyrics, durationSec, seed, steps,
                samplerMode, loopDepth, language));
        return toResponse(record);
    }

    /**
     * 后台生成任务：合成音频并写入 MinIO、更新记录为已完成。
     * 生成/上传失败或任务被取消时清理已上传文件并删除记录，前端轮询发现记录不存在即提示用户。
     */
    private void runGeneration(AiMusicGeneration record, String prompt, String lyrics, int durationSec, int seed,
                               int steps, String samplerMode, int loopDepth, String language) {
        // 任务可能排队等待了一段时间：记录若在排队期间被用户删除（即取消），直接跳过，避免浪费合成时间
        if (generationMapper.selectById(record.getId()) == null) {
            log.info("生成记录 {} 已不存在（排队期间被取消），跳过本次任务", record.getId());
            return;
        }
        String audioObjectName = null;
        String lyricsObjectName = null;
        try {
            MusicResult music = synthesize(prompt, lyrics, durationSec, seed, steps, samplerMode, loopDepth, language);
            // 音频与歌词共用同一 UUID：music/<uuid>.wav 与 music/<uuid>.txt（无歌词时不生成歌词文件）
            String baseName = UUID.randomUUID().toString().replace("-", "");
            audioObjectName = "music/" + baseName + ".wav";
            lyricsObjectName = StringUtils.hasText(lyrics) ? "music/" + baseName + ".txt" : null;
            uploadAudio(music.bytes(), audioObjectName);
            if (lyricsObjectName != null) {
                uploadLyricsText(lyrics, lyricsObjectName);
            }
            record.setAudioBucket(musicBucket);
            record.setAudioObject(audioObjectName);
            record.setLyricsObject(lyricsObjectName);
            record.setAudioFormat("wav");
            record.setAudioSize((long) music.bytes().length);
            record.setSampleRate(music.sampleRate());
            record.setChannels(music.channels());
            record.setElapsedMs(music.elapsedMs());
            record.setStatus(STATUS_COMPLETED);
            record.setUpdateTime(LocalDateTime.now());
            if (generationMapper.updateById(record) == 0) {
                // 记录在生成期间被用户删除（即取消任务）：清理已上传文件，丢弃生成结果
                log.warn("生成记录 {} 在生成期间被删除，丢弃生成结果", record.getId());
                removeObjectQuietly(musicBucket, audioObjectName);
                removeObjectQuietly(musicBucket, lyricsObjectName);
            }
        } catch (Exception e) {
            // 生成或上传失败：清理已上传对象并删除记录，前端轮询发现记录不存在即提示用户
            log.warn("音乐生成失败: id={}, 原因={}", record.getId(), e.getMessage());
            if (audioObjectName != null) {
                removeObjectQuietly(musicBucket, audioObjectName);
            }
            if (lyricsObjectName != null) {
                removeObjectQuietly(musicBucket, lyricsObjectName);
            }
            generationMapper.deleteById(record.getId());
        }
    }

    /** 分页查询当前用户的生成历史，按 ID 倒序；keyword 匹配风格描述。 */
    public IPage<MusicGenerationResponse> page(Long userId, long current, long size, String keyword) {
        LambdaQueryWrapper<AiMusicGeneration> query = new LambdaQueryWrapper<AiMusicGeneration>()
                .eq(AiMusicGeneration::getUserId, userId)
                .like(StringUtils.hasText(keyword), AiMusicGeneration::getPrompt,
                        keyword == null ? "" : keyword.trim())
                .orderByDesc(AiMusicGeneration::getId);
        IPage<AiMusicGeneration> records = generationMapper.selectPage(
                new Page<>(safeCurrent(current), safeSize(size)), query);
        return records.convert(this::toResponse);
    }

    /** 查询单条生成记录（前端轮询生成中任务用）；仅记录所有者或管理员可访问。 */
    public MusicGenerationResponse getRecord(Long id, Long userId, boolean admin) {
        AiMusicGeneration record = requireRecord(id);
        if (!admin && !Objects.equals(record.getUserId(), userId)) {
            throw new BizException("无权访问该生成记录");
        }
        return toResponse(record);
    }

    /**
     * 服务启动时清理残留的"生成中"记录：生成是请求线程内的同步过程，
     * 服务重启后不可能有在途任务，现存 GENERATING 记录均为异常退出留下的脏数据
     * （其 MinIO 文件尚未上传，无需额外清理）。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void cleanStaleGeneratingRecords() {
        try {
            int deleted = generationMapper.delete(new LambdaQueryWrapper<AiMusicGeneration>()
                    .eq(AiMusicGeneration::getStatus, STATUS_GENERATING));
            if (deleted > 0) {
                log.warn("已清理 {} 条异常退出残留的生成中记录", deleted);
            }
        } catch (Exception e) {
            log.warn("清理残留生成中记录失败: {}", e.getMessage());
        }
    }

    /**
     * 流式读取生成音频：仅记录所有者或管理员可访问。
     * 先 stat 校验大小上限，再按 Range 头（单区间 bytes=start-end / start- / -suffix）从 MinIO 取流，
     * 避免整段音频读入内存；rangeHeader 为空返回整段。
     */
    public AudioStream getAudioStream(Long id, Long userId, boolean admin, String rangeHeader) {
        AiMusicGeneration record = requireRecord(id);
        if (!admin && !Objects.equals(record.getUserId(), userId)) {
            throw new BizException("无权访问该生成记录");
        }
        StatObjectResponse stat;
        try {
            stat = minioClient.statObject(StatObjectArgs.builder()
                    .bucket(record.getAudioBucket()).object(record.getAudioObject()).build());
        } catch (Exception e) {
            throw new BizException("读取生成音频失败: " + e.getMessage());
        }
        long totalSize = stat.size();
        if (totalSize > MAX_AUDIO_BYTES) {
            throw new BizException("音频文件超过大小限制");
        }
        long[] range = parseRange(rangeHeader, totalSize);
        GetObjectArgs.Builder getObject = GetObjectArgs.builder()
                .bucket(record.getAudioBucket()).object(record.getAudioObject());
        if (range != null) {
            getObject.offset(range[0]).length(range[1] - range[0] + 1);
        }
        try {
            InputStream stream = minioClient.getObject(getObject.build());
            long contentLength = range == null ? totalSize : range[1] - range[0] + 1;
            return new AudioStream(stream, contentLength, totalSize,
                    contentTypeFor(record.getAudioFormat()), record.getAudioFormat(),
                    range == null ? null : range[0], range == null ? null : range[1]);
        } catch (Exception e) {
            throw new BizException("读取生成音频失败: " + e.getMessage());
        }
    }

    /**
     * 解析单区间 Range 头：bytes=start-end / bytes=start- / bytes=-suffix（最后 N 字节）。
     * 缺失、多区间或非法格式返回 null（调用方按整段 200 返回）。
     */
    static long[] parseRange(String rangeHeader, long totalSize) {
        if (rangeHeader == null || rangeHeader.isBlank() || totalSize <= 0) {
            return null;
        }
        String spec = rangeHeader.trim();
        if (!spec.startsWith("bytes=") || spec.contains(",")) {
            return null;
        }
        String value = spec.substring(6).trim();
        int dash = value.indexOf('-');
        if (dash < 0) {
            return null;
        }
        try {
            String startText = value.substring(0, dash).trim();
            String endText = value.substring(dash + 1).trim();
            long start;
            long end;
            if (startText.isEmpty()) {
                long suffix = Long.parseLong(endText);
                if (suffix <= 0) {
                    return null;
                }
                start = Math.max(0, totalSize - suffix);
                end = totalSize - 1;
            } else {
                start = Long.parseLong(startText);
                end = endText.isEmpty() ? totalSize - 1 : Math.min(Long.parseLong(endText), totalSize - 1);
            }
            if (start > end || start >= totalSize) {
                return null;
            }
            return new long[]{start, end};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 删除生成记录；仅记录所有者或管理员可删除，MinIO 音频与歌词尽力删除。 */
    public void delete(Long id, Long userId, boolean admin) {
        AiMusicGeneration record = requireRecord(id);
        if (!admin && !Objects.equals(record.getUserId(), userId)) {
            throw new BizException("无权删除该生成记录");
        }
        generationMapper.deleteById(record.getId());
        removeObjectQuietly(record.getAudioBucket(), record.getAudioObject());
        if (StringUtils.hasText(record.getLyricsObject())) {
            removeObjectQuietly(record.getAudioBucket(), record.getLyricsObject());
        }
    }

    /**
     * 批量删除生成记录：先逐条预校验存在性与所有者/管理员权限（任一不通过则整批失败，
     * 避免部分删除的中间状态），再逐条删除记录与 MinIO 音频/歌词对象（尽力删除）。
     * 返回实际删除的记录数。
     */
    public int batchDelete(List<Long> ids, Long userId, boolean admin) {
        if (ids == null || ids.isEmpty()) {
            throw new BizException("请选择要删除的记录");
        }
        if (ids.size() > MAX_BATCH_DELETE_SIZE) {
            throw new BizException("单次最多删除 " + MAX_BATCH_DELETE_SIZE + " 条记录");
        }
        List<AiMusicGeneration> records = new ArrayList<>();
        Set<Long> seen = new LinkedHashSet<>();
        for (Long id : ids) {
            if (id == null || !seen.add(id)) continue;
            AiMusicGeneration record = requireRecord(id);
            if (!admin && !Objects.equals(record.getUserId(), userId)) {
                throw new BizException("无权删除该生成记录");
            }
            records.add(record);
        }
        for (AiMusicGeneration record : records) {
            generationMapper.deleteById(record.getId());
            removeObjectQuietly(record.getAudioBucket(), record.getAudioObject());
            if (StringUtils.hasText(record.getLyricsObject())) {
                removeObjectQuietly(record.getAudioBucket(), record.getLyricsObject());
            }
        }
        return records.size();
    }

    /** 重命名生成记录；仅记录所有者或管理员可操作。 */
    public String rename(Long id, Long userId, boolean admin, String name) {
        AiMusicGeneration record = requireRecord(id);
        if (!admin && !Objects.equals(record.getUserId(), userId)) {
            throw new BizException("无权操作该生成记录");
        }
        String trimmed = name == null ? "" : name.trim();
        if (!StringUtils.hasText(trimmed)) {
            throw new BizException("名称不能为空");
        }
        if (trimmed.length() > MAX_NAME_LENGTH) {
            throw new BizException("名称不能超过 " + MAX_NAME_LENGTH + " 个字符");
        }
        record.setName(trimmed);
        record.setUpdateTime(LocalDateTime.now());
        generationMapper.updateById(record);
        return trimmed;
    }

    /** 获取生成记录的歌词文本；仅记录所有者或管理员可访问。 */
    public String getLyrics(Long id, Long userId, boolean admin) {
        AiMusicGeneration record = requireRecord(id);
        if (!admin && !Objects.equals(record.getUserId(), userId)) {
            throw new BizException("无权访问该生成记录");
        }
        if (!StringUtils.hasText(record.getLyrics())) {
            throw new BizException("该生成记录没有歌词");
        }
        return record.getLyrics();
    }

    private MusicResult synthesize(String prompt, String lyrics, int durationSec, int seed,
                                   int steps, String samplerMode, int loopDepth, String language) {
        URI uri = createTaskRunUri(musicProperties.getBaseUrl());
        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", musicProperties.getModel());
        ObjectNode task = body.putObject("request");
        task.put("text", prompt);
        task.put("lyrics", lyrics);
        task.put("duration_sec", durationSec);
        task.put("seed", seed);
        task.put("num_inference_steps", steps);
        task.put("sampler_mode", samplerMode);
        task.put("loop_depth", loopDepth);
        task.put("language", language);
        task.put("stop_after", "audio");
        String requestBody = objectMapper.writeValueAsString(body);

        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder()
                .uri(uri)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8));
        if (StringUtils.hasText(musicProperties.getApiKey())) {
            requestBuilder.header("Authorization", "Bearer " + musicProperties.getApiKey().trim());
        }

        long startNanos = System.nanoTime();
        try {
            HttpResponse<String> response =
                    HTTP_CLIENT.send(requestBuilder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            String responseBody = response.body() == null ? "" : response.body();
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                String detail = extractErrorMessage(responseBody);
                throw new BizException("音乐生成失败，服务返回 HTTP " + response.statusCode()
                        + (StringUtils.hasText(detail) ? "：" + detail : ""));
            }
            DecodedAudio audio = parseAudioResponse(responseBody);
            long elapsedMs = Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
            log.info("音乐生成完成: model={}, durationSec={}, seed={}, steps={}, status={}, audioBytes={}, elapsedMs={}",
                    musicProperties.getModel(), durationSec, seed, steps, response.statusCode(),
                    audio.bytes().length, elapsedMs);
            return new MusicResult(audio.bytes(), audio.sampleRate(), audio.channels(), elapsedMs);
        } catch (BizException e) {
            throw e;
        } catch (HttpTimeoutException e) {
            // 未设请求超时（生成耗时不可预知），此处只会是连接阶段超时
            throw new BizException("连接音乐生成服务超时，请检查服务地址与网络");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException("音乐生成被中断");
        } catch (Exception e) {
            throw new BizException("音乐生成失败，请检查音乐生成服务的地址、模型名称和网络连接");
        }
    }

    /** 解析 /v1/tasks/run 响应：audio 为 base64 音频，sample_rate/channels 为可选元数据。 */
    private DecodedAudio parseAudioResponse(String responseBody) {
        JsonNode root;
        try {
            root = RESPONSE_MAPPER.readTree(responseBody);
        } catch (Exception e) {
            throw new BizException("音乐生成失败，服务响应不是有效 JSON" + formatParseDetail(e));
        }
        JsonNode audioNode = root.path("audio");
        if (!audioNode.isString() || audioNode.asText().isBlank()) {
            throw new BizException("服务端没有返回 audio 字段");
        }
        byte[] bytes;
        try {
            // MIME 解码器容忍换行等分隔符，与 Python base64.b64decode 的宽松行为一致
            bytes = Base64.getMimeDecoder().decode(audioNode.asText());
        } catch (IllegalArgumentException e) {
            throw new BizException("服务端返回的 audio 不是有效 base64 数据");
        }
        if (bytes.length == 0) {
            throw new BizException("音乐生成失败，服务返回空音频");
        }
        if (bytes.length > MAX_AUDIO_BYTES) {
            throw new BizException("生成音频超过大小限制");
        }
        JsonNode sampleRateNode = root.path("sample_rate");
        JsonNode channelsNode = root.path("channels");
        Integer sampleRate = sampleRateNode.isNumber() ? sampleRateNode.asInt() : null;
        Integer channels = channelsNode.isNumber() ? channelsNode.asInt() : null;
        return new DecodedAudio(bytes, sampleRate, channels);
    }

    private static URI createTaskRunUri(String baseUrl) {
        URI baseUri;
        try {
            baseUri = URI.create(baseUrl == null ? "" : baseUrl.trim());
        } catch (Exception e) {
            throw new BizException("音乐生成服务地址格式不正确");
        }
        String scheme = baseUri.getScheme();
        if (!Set.of("http", "https").contains(scheme == null ? "" : scheme.toLowerCase())
                || !StringUtils.hasText(baseUri.getHost())
                || baseUri.getUserInfo() != null
                || baseUri.getQuery() != null
                || baseUri.getFragment() != null) {
            throw new BizException("音乐生成服务地址必须是无凭据、无查询参数的 HTTP 或 HTTPS URL");
        }
        String path = baseUri.getPath() == null ? "" : baseUri.getPath().replaceAll("/+$", "");
        return URI.create(scheme.toLowerCase() + "://" + baseUri.getHost()
                + (baseUri.getPort() == -1 ? "" : ":" + baseUri.getPort())
                + path + "/v1/tasks/run");
    }

    private void uploadAudio(byte[] audio, String objectName) {
        try {
            boolean exists = minioClient.bucketExists(BucketExistsArgs.builder().bucket(musicBucket).build());
            if (!exists) {
                minioClient.makeBucket(MakeBucketArgs.builder().bucket(musicBucket).build());
            }
            minioClient.putObject(PutObjectArgs.builder()
                    .bucket(musicBucket).object(objectName)
                    .stream(new ByteArrayInputStream(audio), audio.length, -1)
                    .contentType("audio/wav")
                    .build());
        } catch (Exception e) {
            throw new BizException("保存生成音频失败: " + e.getMessage());
        }
    }

    /** 歌词随音频一同保存到 MinIO（同 UUID 的 .txt 文件），UTF-8 纯文本。 */
    private void uploadLyricsText(String lyrics, String objectName) {
        try {
            byte[] bytes = lyrics.getBytes(StandardCharsets.UTF_8);
            minioClient.putObject(PutObjectArgs.builder()
                    .bucket(musicBucket).object(objectName)
                    .stream(new ByteArrayInputStream(bytes), bytes.length, -1)
                    .contentType("text/plain; charset=utf-8")
                    .build());
        } catch (Exception e) {
            throw new BizException("保存歌词文件失败: " + e.getMessage());
        }
    }

    private void removeObjectQuietly(String bucket, String objectName) {
        if (!StringUtils.hasText(objectName)) {
            return;
        }
        try {
            minioClient.removeObject(RemoveObjectArgs.builder()
                    .bucket(bucket).object(objectName).build());
        } catch (Exception e) {
            log.warn("删除 MinIO 对象失败（记录已删除）: bucket={}, object={}, error={}",
                    bucket, objectName, e.getMessage());
        }
    }

    private AiMusicGeneration requireRecord(Long id) {
        AiMusicGeneration record = id == null ? null : generationMapper.selectById(id);
        if (record == null) {
            throw new BizException("生成记录不存在");
        }
        return record;
    }

    private MusicGenerationResponse toResponse(AiMusicGeneration record) {
        MusicGenerationResponse response = new MusicGenerationResponse();
        response.setId(record.getId());
        response.setName(record.getName());
        response.setModelName(record.getModelName());
        response.setPrompt(record.getPrompt());
        response.setLyrics(record.getLyrics());
        response.setDurationSec(record.getDurationSec());
        response.setSeed(record.getSeed());
        response.setSteps(record.getNumInferenceSteps());
        response.setSamplerMode(record.getSamplerMode());
        response.setLoopDepth(record.getLoopDepth());
        response.setLanguage(record.getLanguage());
        response.setStatus(record.getStatus());
        response.setAudioFormat(record.getAudioFormat());
        response.setAudioSize(record.getAudioSize());
        response.setSampleRate(record.getSampleRate());
        response.setChannels(record.getChannels());
        response.setElapsedMs(record.getElapsedMs());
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

    private static String formatParseDetail(Exception e) {
        String message = e.getMessage();
        if (message == null) {
            return "";
        }
        message = message.trim();
        if (message.isEmpty()) {
            return "";
        }
        if (message.length() > 200) {
            message = message.substring(0, 200);
        }
        return "：" + message;
    }

    private String extractErrorMessage(String body) {
        if (body == null || body.isBlank()) {
            return "";
        }
        try {
            JsonNode root = objectMapper.readTree(body);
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

    /** 未填写名称时的默认名称：取风格描述前 30 个字符（按码点截断，避免劈开代理对），超长加省略号。 */
    private static String defaultNameFromPrompt(String prompt) {
        if (prompt.codePointCount(0, prompt.length()) <= DEFAULT_NAME_PROMPT_LIMIT) {
            return prompt;
        }
        int endIndex = prompt.offsetByCodePoints(0, DEFAULT_NAME_PROMPT_LIMIT);
        return prompt.substring(0, endIndex) + "…";
    }

    private static long safeCurrent(long current) {
        return Math.max(1, current);
    }

    private static long safeSize(long size) {
        return Math.min(100, Math.max(1, size));
    }

    private record MusicResult(byte[] bytes, Integer sampleRate, Integer channels, Long elapsedMs) {
    }

    /** 解码后的音频与可选元数据。 */
    private record DecodedAudio(byte[] bytes, Integer sampleRate, Integer channels) {
    }

    /**
     * 流式音频结果：MinIO 输入流、本次响应字节数、音频总字节数、内容类型与扩展名、
     * Range 闭区间（rangeStart/rangeEnd 为 null 表示整段 200，否则为 206 部分内容）。
     */
    public record AudioStream(InputStream stream, long contentLength, long totalSize,
                              String contentType, String extension,
                              Long rangeStart, Long rangeEnd) {
    }
}
