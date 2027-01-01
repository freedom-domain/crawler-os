package com.collect.ai.rag.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.collect.ai.entity.AiMusicGeneration;
import com.collect.ai.entity.AiMusicProtocol;
import com.collect.ai.mapper.AiMusicGenerationMapper;
import com.collect.ai.rag.config.MusicProperties;
import com.collect.ai.rag.dto.MusicGenerateRequest;
import com.collect.ai.rag.dto.ModelProviderDtos;
import com.collect.ai.rag.dto.MusicGenerationResponse;
import com.collect.ai.rag.dto.MusicUpdateRequest;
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
import java.io.IOException;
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
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;

/** 音乐生成：支持 ACE-Step 1.5 异步任务 API（/release_task → /query_result → 音频下载）与旧版 /v1/tasks/run 同步 API 两种接口协议，保存到 MinIO 并记录历史与生成参数。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MusicGenerationService {

    private static final int MAX_PROMPT_LENGTH = 2000;
    private static final int MAX_LYRICS_LENGTH = 20000;
    private static final int MAX_NAME_LENGTH = 128;
    /** 音乐风格字段长度上限（与名称一致，风格下拉的选项均远小于该值） */
    private static final int MAX_STYLE_LENGTH = 128;
    /** 主题/情绪字段长度上限（与风格一致，主题/情绪下拉的选项均远小于该值） */
    private static final int MAX_THEME_MOOD_LENGTH = 128;
    /** 未填写名称时，按风格描述前 N 个字符自动生成默认名称 */
    private static final int DEFAULT_NAME_PROMPT_LIMIT = 30;
    private static final int MAX_INFERENCE_STEPS = 50;
    private static final int MAX_LOOP_DEPTH = 8;
    private static final int MAX_SAMPLER_MODE_LENGTH = 32;
    private static final int MAX_LANGUAGE_LENGTH = 16;
    /** 批量删除单次上限 */
    private static final int MAX_BATCH_DELETE_SIZE = 100;
    private static final long MAX_AUDIO_BYTES = 200L * 1024 * 1024;
    /** 音频大小上限对应的 base64 字符串长度（每 3 字节编码为 4 字符），用于放宽响应解析的字符串限制 */
    private static final int MAX_BASE64_LENGTH = (int) ((MAX_AUDIO_BYTES / 3 + 1) * 4);
    /**
     * 共享 HTTP 客户端：强制 HTTP/1.1。Java HttpClient 默认偏好 HTTP/2，对明文 HTTP 会发送
     * h2c 升级头（Connection: Upgrade + Upgrade: h2c + HTTP2-Settings），ACE-Step 1.5 服务
     * 对此类升级请求会误解析请求体（返回 400 Malformed JSON payload），纯 HTTP/1.1（等同 curl）正常。
     */
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .version(HttpClient.Version.HTTP_1_1)
            .build();
    /** ACE-Step 1.5 协议常量：参考客户端默认 BPM、任务轮询间隔/超时、请求与音频下载超时 */
    private static final int ACESTEP15_DEFAULT_BPM = 120;
    private static final long ACESTEP15_POLL_INTERVAL_MS = 3000;
    private static final long ACESTEP15_POLL_TIMEOUT_MS = Duration.ofMinutes(30).toMillis();
    private static final Duration ACESTEP15_REQUEST_TIMEOUT = Duration.ofSeconds(120);
    private static final Duration ACESTEP15_DOWNLOAD_TIMEOUT = Duration.ofSeconds(300);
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

    /** 生成状态：排队中。记录以此状态落库占位并等待执行线程调度，任务真正开始时转为 GENERATING */
    public static final String STATUS_QUEUED = "QUEUED";
    /** 生成状态：生成中。执行线程已开始合成，完成后更新为 COMPLETED；服务重启后残留的排队/生成中记录启动时清理 */
    public static final String STATUS_GENERATING = "GENERATING";
    /** 生成状态：已完成 */
    public static final String STATUS_COMPLETED = "COMPLETED";

    /** 生成方式：手动生成（生成表单/再次生成） */
    public static final String SOURCE_MANUAL = "MANUAL";
    /** 生成方式：自动生成任务（定时触发/立即运行） */
    public static final String SOURCE_TASK = "TASK";

    private final AiMusicGenerationMapper generationMapper;
    private final MinioClient minioClient;
    private final LyricsAlignService lyricsAlignService;
    private final MusicProtocolService musicProtocolService;
    private final MusicProperties musicProperties;
    private final ModelProviderService providerService;
    private final AudioCppModelService audioCppModelService;
    private final ObjectMapper objectMapper;

    @Value("${minio.music-bucket:crawler-music}")
    private String musicBucket;

    /**
     * 生成任务后台执行线程池：/generate 只做参数校验、落库占位与任务提交，立即返回「排队中」记录，
     * 避免分钟级生成期间长连接被网关超时切断（504）；单线程串行执行（音乐服务通常一次只处理一个任务），
     * 后提交的任务在队列中等待，状态保持 QUEUED 直至执行线程开始处理。
     * 守护线程：进程退出时在途任务被中断，残留的 QUEUED/GENERATING 记录由下次启动的 cleanStalePendingRecords 清理。
     */
    private final ExecutorService generateExecutor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "music-generate");
        thread.setDaemon(true);
        return thread;
    });

    /**
     * 在途生成任务登记：记录 ID → 任务 Future。记录被删除时据此取消任务（cancel(true) 中断执行线程），
     * 避免删除后线程继续合成浪费资源；任务执行结束（含排队期间被取消/跳过）后从登记移除（见 generate 的 FutureTask finally）。
     */
    private final Map<Long, Future<?>> runningGenerations = new ConcurrentHashMap<>();

    /** 提交一次音乐生成（手动生成入口：生成表单/再次生成）：生成方式记为 MANUAL。 */
    public MusicGenerationResponse generate(Long userId, MusicGenerateRequest request) {
        return generate(userId, request, SOURCE_MANUAL);
    }

    /** 提交一次音乐生成：校验参数并落库占位，生成任务在后台线程执行，请求立即返回。
     *  genSource 为生成方式：MANUAL=手动生成，TASK=自动生成任务（定时触发/立即运行）；空值回退 MANUAL。 */
    public MusicGenerationResponse generate(Long userId, MusicGenerateRequest request, String genSource) {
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
        // 先解析协议档案：生成参数默认值与时长上限按所选模型提供（ai_music_protocol），
        // 模型未配置时回退全局默认（MusicProperties）；请求显式给值时始终优先
        AiMusicProtocol protocol = musicProtocolService.resolveForGeneration(request.getProtocolId());
        // 所选音乐模型非 audio.cpp 托管时先卸载 audio.cpp 已加载的全部模型：
        // audio.cpp 模型加载后驻留显存，本次生成不用却占用其他任务（如 STARS 对齐）所需显存；
        // 卸载失败（服务不可达等）仅告警，不阻塞生成提交
        releaseAudioCppModelsIfUnused(protocol);
        int durationSec = firstInt(request.getDurationSec(), protocol.getDefaultDurationSec(),
                musicProperties.getDefaultDurationSec());
        // 时长下限/上限与音乐模型单次生成能力一致（按模型配置，默认 1–600 秒），
        // 在提交阶段拦截，避免音乐服务返回原始 400（如 ACE Music duration_sec must be 0.08–600）
        int minDurationSec = protocol.getMinDurationSec() != null
                ? protocol.getMinDurationSec() : musicProperties.getMinDurationSec();
        if (durationSec < minDurationSec) {
            throw new BizException("时长不能低于 " + minDurationSec + " 秒（音乐模型单次生成下限，可在音乐生成模型配置调整）");
        }
        int maxDurationSec = protocol.getMaxDurationSec() != null
                ? protocol.getMaxDurationSec() : musicProperties.getMaxDurationSec();
        if (durationSec > maxDurationSec) {
            throw new BizException("时长不能超过 " + maxDurationSec + " 秒（音乐模型单次生成上限，可在音乐生成模型配置调整）");
        }
        int seed = request.getSeed() == null ? 42 : request.getSeed();
        int steps = firstInt(request.getSteps(), protocol.getDefaultSteps(), musicProperties.getDefaultSteps());
        if (steps < 1 || steps > MAX_INFERENCE_STEPS) {
            throw new BizException("推理步数必须在 1-" + MAX_INFERENCE_STEPS + " 之间");
        }
        String samplerMode = firstText(request.getSamplerMode(), protocol.getDefaultSamplerMode(),
                musicProperties.getDefaultSamplerMode());
        if (samplerMode.length() > MAX_SAMPLER_MODE_LENGTH) {
            throw new BizException("采样器模式长度不能超过 " + MAX_SAMPLER_MODE_LENGTH + " 个字符");
        }
        int loopDepth = firstInt(request.getLoopDepth(), protocol.getDefaultLoopDepth(),
                musicProperties.getDefaultLoopDepth());
        if (loopDepth < 1 || loopDepth > MAX_LOOP_DEPTH) {
            throw new BizException("循环深度必须在 1-" + MAX_LOOP_DEPTH + " 之间");
        }
        String language = firstText(request.getLanguage(), protocol.getDefaultLanguage(),
                musicProperties.getDefaultLanguage());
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
        String style = request.getStyle() == null ? "" : request.getStyle().trim();
        if (style.length() > MAX_STYLE_LENGTH) {
            throw new BizException("音乐风格不能超过 " + MAX_STYLE_LENGTH + " 个字符");
        }
        // 主题/情绪继承生成配置（一键生成选定）或自动生成任务选择，随记录保存
        String theme = request.getTheme() == null ? "" : request.getTheme().trim();
        if (theme.length() > MAX_THEME_MOOD_LENGTH) {
            throw new BizException("歌曲主题不能超过 " + MAX_THEME_MOOD_LENGTH + " 个字符");
        }
        String mood = request.getMood() == null ? "" : request.getMood().trim();
        if (mood.length() > MAX_THEME_MOOD_LENGTH) {
            throw new BizException("歌曲情绪不能超过 " + MAX_THEME_MOOD_LENGTH + " 个字符");
        }
        MusicServiceProfile profile = new MusicServiceProfile(
                protocol.getApiStyle(), protocol.getBaseUrl(), protocol.getModel(), protocol.getApiKey(),
                protocol.getAudioFormat());

        // 先落库"生成中"记录：页面刷新后前端可据此从历史中回显未完成任务并轮询结果
        LocalDateTime now = LocalDateTime.now();
        AiMusicGeneration record = new AiMusicGeneration();
        record.setUserId(userId);
        record.setName(name);
        // 记录仅存模型档案 ID（显示时实时解析档案名称；改名跟随、档案删除则模型列显示空）
        record.setModelId(protocol.getId());
        record.setStyle(style);
        record.setTheme(theme);
        record.setMood(mood);
        record.setPrompt(prompt);
        record.setLyrics(lyrics);
        record.setDurationSec(durationSec);
        record.setSeed(seed);
        record.setNumInferenceSteps(steps);
        record.setSamplerMode(samplerMode);
        record.setLoopDepth(loopDepth);
        record.setLanguage(language);
        record.setStatus(STATUS_QUEUED);
        record.setGenSource(genSource == null ? SOURCE_MANUAL : genSource);
        record.setCreateTime(now);
        record.setUpdateTime(now);
        generationMapper.insert(record);

        // 提交后台生成任务：请求立即返回「排队中」记录，完成状态由前端轮询历史跟踪，
        // 避免分钟级生成期间长连接被网关超时切断（504）。
        // 任务先登记到在途表再执行（键为记录 ID），记录被删除时可据此取消/中断；执行结束（含跳过）后移除
        FutureTask<Void> task = new FutureTask<>(() -> {
            try {
                runGeneration(record, prompt, lyrics, durationSec, seed, steps,
                        samplerMode, loopDepth, language, profile);
            } finally {
                runningGenerations.remove(record.getId());
            }
            return null;
        });
        runningGenerations.put(record.getId(), task);
        generateExecutor.execute(task);
        return toResponse(record);
    }

    /**
     * 后台生成任务：合成音频并写入 MinIO、更新记录为已完成。
     * 生成/上传失败或任务被取消（记录删除触发 cancel 中断）时清理已上传文件并删除记录，
     * 前端轮询发现记录不存在即提示用户。
     */
    private void runGeneration(AiMusicGeneration record, String prompt, String lyrics, int durationSec, int seed,
                               int steps, String samplerMode, int loopDepth, String language,
                               MusicServiceProfile profile) {
        // 执行线程真正开始处理：排队中 → 生成中；更新失败说明记录在排队期间被用户删除（即取消），
        // 直接跳过，避免浪费合成时间
        record.setStatus(STATUS_GENERATING);
        record.setUpdateTime(LocalDateTime.now());
        if (generationMapper.updateById(record) == 0) {
            log.info("生成记录 {} 已不存在（排队期间被取消），跳过本次任务", record.getId());
            return;
        }
        String audioObjectName = null;
        try {
            MusicResult music = synthesize(prompt, lyrics, durationSec, seed, steps, samplerMode, loopDepth, language, profile);
            // 音频保存到 music/<uuid>.<扩展名>，扩展名跟随服务返回的音频格式（ACE-Step 1.5 为 mp3，旧协议为 wav）；
            // 歌词只保存到数据库记录 lyrics 字段，不再上传 MinIO .txt（歌词读取一律走数据库）
            String baseName = UUID.randomUUID().toString().replace("-", "");
            String audioExtension = "mp3".equalsIgnoreCase(music.format()) ? ".mp3" : ".wav";
            audioObjectName = "music/" + baseName + audioExtension;
            uploadAudio(music.bytes(), audioObjectName, music.format());
            record.setAudioBucket(musicBucket);
            record.setAudioObject(audioObjectName);
            record.setAudioFormat(music.format());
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
            } else {
                // 生成完成：自动提交一次歌词对齐（异步；无歌词/服务未配置等条件不满足时静默跳过）
                lyricsAlignService.autoAlignAfterGeneration(record.getId());
            }
        } catch (Exception e) {
            // 生成或上传失败：清理已上传对象并删除记录，前端轮询发现记录不存在即提示用户
            log.warn("音乐生成失败: id={}, 原因={}", record.getId(), e.getMessage());
            if (audioObjectName != null) {
                removeObjectQuietly(musicBucket, audioObjectName);
            }
            generationMapper.deleteById(record.getId());
        }
    }

    /** 分页查询当前用户的生成历史，按 ID 倒序；keyword 匹配风格描述；favorite=true 仅返回已收藏曲目（不传/false 不限制）。 */
    public IPage<MusicGenerationResponse> page(Long userId, long current, long size, String keyword, String style, Boolean favorite) {
        String kw = keyword == null ? "" : keyword.trim();
        String styleValue = style == null ? "" : style.trim();
        LambdaQueryWrapper<AiMusicGeneration> query = new LambdaQueryWrapper<AiMusicGeneration>()
                .eq(AiMusicGeneration::getUserId, userId)
                // 收藏筛选：仅 favorite=true 时生效（收藏为记录级全局标记，见 setFavorite）
                .eq(Boolean.TRUE.equals(favorite), AiMusicGeneration::getIsFavorite, 1)
                // 风格下拉筛选：精确匹配（下拉值来自风格枚举；无风格的存量记录不匹配任何选项）
                .eq(StringUtils.hasText(styleValue), AiMusicGeneration::getStyle, styleValue)
                // 关键字模糊匹配名称/风格/风格描述任一字段（OR 分组，避免与其他条件混淆优先级）
                .and(StringUtils.hasText(kw), w -> w
                        .like(AiMusicGeneration::getName, kw)
                        .or().like(AiMusicGeneration::getStyle, kw)
                        .or().like(AiMusicGeneration::getPrompt, kw))
                .orderByDesc(AiMusicGeneration::getId);
        IPage<AiMusicGeneration> records = generationMapper.selectPage(
                new Page<>(safeCurrent(current), safeSize(size)), query);
        // 按 modelId 批量解析模型档案名称（单次查询），避免列表逐行查库
        Map<Long, String> modelNames = musicProtocolService.namesByIds(records.getRecords().stream()
                .map(AiMusicGeneration::getModelId)
                .filter(Objects::nonNull)
                .toList());
        // 不可变 Map（Map.of/Collectors.toMap 产物之一）的 get(null) 抛 NPE：历史记录无 modelId 必须先判空
        return records.convert(record -> record.getModelId() == null
                ? toResponse(record, null)
                : toResponse(record, modelNames.get(record.getModelId())));
    }

    /** 查询单条生成记录（前端轮询生成中任务用）；仅记录所有者或管理员可访问。 */
    public MusicGenerationResponse getRecord(Long id, Long userId, boolean admin) {
        AiMusicGeneration record = requireRecord(id);
        if (!admin && !Objects.equals(record.getUserId(), userId)) {
            throw new BizException("无权访问该生成记录");
        }
        MusicGenerationResponse response = toResponse(record);
        // 详情响应携带完整对齐时间轴（列表不携带，避免分页响应过大）
        response.setLyricsTimeline(record.getLyricsTimeline());
        return response;
    }

    /** 统计当前「排队中/生成中」记录数（即排队长度）：供自动生成任务判断是否达到最大排队数。QUEUED=等待执行线程调度，GENERATING=正在合成。 */
    public long countPendingGenerations() {
        Long count = generationMapper.selectCount(new LambdaQueryWrapper<AiMusicGeneration>()
                .in(AiMusicGeneration::getStatus, STATUS_QUEUED, STATUS_GENERATING));
        return count == null ? 0L : count;
    }

    /**
     * 服务启动时清理残留的"排队中/生成中"记录：服务重启后不可能有在途任务，
     * 现存 QUEUED/GENERATING 记录均为异常退出留下的脏数据
     * （其 MinIO 文件尚未上传，无需额外清理）。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void cleanStalePendingRecords() {
        try {
            int deleted = generationMapper.delete(new LambdaQueryWrapper<AiMusicGeneration>()
                    .in(AiMusicGeneration::getStatus, STATUS_QUEUED, STATUS_GENERATING));
            if (deleted > 0) {
                log.warn("已清理 {} 条异常退出残留的排队/生成中记录", deleted);
            }
        } catch (Exception e) {
            log.warn("清理残留排队/生成中记录失败: {}", e.getMessage());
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

    /** 删除生成记录；仅记录所有者或管理员可删除，已收藏的曲目禁止删除（需先取消收藏）；
     *  MinIO 音频尽力删除，歌词 .txt 对象仅存量旧记录可能残留（新记录歌词只存数据库），一并尽力清理。 */
    public void delete(Long id, Long userId, boolean admin) {
        AiMusicGeneration record = requireRecord(id);
        if (!admin && !Objects.equals(record.getUserId(), userId)) {
            throw new BizException("无权删除该生成记录");
        }
        if (isFavorited(record)) {
            throw new BizException("该曲目已收藏，不能删除，请先取消收藏");
        }
        generationMapper.deleteById(record.getId());
        // 删除同时取消在途生成任务：排队中的任务不再执行，执行中的任务被中断，避免删除后继续合成浪费资源
        cancelRunningGeneration(record.getId());
        removeObjectQuietly(record.getAudioBucket(), record.getAudioObject());
        if (StringUtils.hasText(record.getLyricsObject())) {
            removeObjectQuietly(record.getAudioBucket(), record.getLyricsObject());
        }
    }

    /**
     * 批量删除生成记录：先逐条预校验存在性、所有者/管理员权限与收藏状态（任一不通过则整批失败，
     * 避免部分删除的中间状态；已收藏的曲目禁止删除），再逐条删除记录与 MinIO 音频对象
     * （尽力删除；歌词 .txt 对象仅存量旧记录可能残留）。返回实际删除的记录数。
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
        List<String> favoritedNames = new ArrayList<>();
        for (Long id : ids) {
            if (id == null || !seen.add(id)) continue;
            AiMusicGeneration record = requireRecord(id);
            if (!admin && !Objects.equals(record.getUserId(), userId)) {
                throw new BizException("无权删除该生成记录");
            }
            if (isFavorited(record)) {
                favoritedNames.add(StringUtils.hasText(record.getName()) ? record.getName() : "曲目 #" + record.getId());
                continue;
            }
            records.add(record);
        }
        if (!favoritedNames.isEmpty()) {
            String names = favoritedNames.size() > 5
                    ? String.join("、", favoritedNames.subList(0, 5)) + " 等 " + favoritedNames.size() + " 首"
                    : String.join("、", favoritedNames);
            throw new BizException("已收藏的曲目不能删除，请先取消收藏：" + names);
        }
        for (AiMusicGeneration record : records) {
            generationMapper.deleteById(record.getId());
            // 删除同时取消在途生成任务（与单条删除一致）
            cancelRunningGeneration(record.getId());
            removeObjectQuietly(record.getAudioBucket(), record.getAudioObject());
            if (StringUtils.hasText(record.getLyricsObject())) {
                removeObjectQuietly(record.getAudioBucket(), record.getLyricsObject());
            }
        }
        return records.size();
    }

    /**
     * 取消在途生成任务（记录删除时调用）：仍排队中的任务直接取消不再执行；
     * 执行中的任务中断工作线程，可中断的等待点（轮询 sleep / HTTP 响应等待）抛出「音乐生成被中断」，
     * 由 runGeneration 的失败路径清理已上传文件（记录已删除，重复删除为无操作）。
     */
    private void cancelRunningGeneration(Long recordId) {
        Future<?> future = runningGenerations.remove(recordId);
        if (future != null && !future.isDone()) {
            future.cancel(true);
            log.info("生成任务已取消（记录被删除）: recordId={}", recordId);
        }
    }

    /**
     * 发送 HTTP 请求并阻塞等待响应（可中断等待）：sendAsync().get() 响应线程中断，
     * 供「删除记录 → 取消生成任务」中断在途请求；同步 send 不响应中断。
     * ExecutionException 解包还原原始异常（IOException/RuntimeException），保持各调用点既有异常分支语义不变。
     */
    private <T> HttpResponse<T> sendInterruptible(HttpRequest request, HttpResponse.BodyHandler<T> handler)
            throws IOException, InterruptedException {
        try {
            return HTTP_CLIENT.sendAsync(request, handler).get();
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException ioException) {
                throw ioException;
            }
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new IOException(cause);
        }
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

    /**
     * 收藏/取消收藏曲目：仅记录所有者或管理员可操作。收藏为记录级标记（非按用户），
     * 收藏后的曲目禁止删除（单条/批量删除均拦截，需先取消收藏）；列表 favorite=true 按此筛选。
     * 生成中的记录暂不支持收藏（与编辑拦截一致，且避免与启动清理残留排队/生成中记录冲突）。
     */
    public MusicGenerationResponse setFavorite(Long id, Long userId, boolean admin, boolean favorite) {
        AiMusicGeneration record = requireRecord(id);
        if (!admin && !Objects.equals(record.getUserId(), userId)) {
            throw new BizException("无权操作该生成记录");
        }
        if (STATUS_QUEUED.equals(record.getStatus()) || STATUS_GENERATING.equals(record.getStatus())) {
            throw new BizException("生成中的记录暂不支持收藏，请等待生成完成");
        }
        record.setIsFavorite(favorite ? 1 : 0);
        record.setUpdateTime(LocalDateTime.now());
        generationMapper.updateById(record);
        return toResponse(record);
    }

    /**
     * 编辑生成记录信息：名称、主题、情绪、风格、风格描述与歌词，仅更新记录元数据，
     * 不重新生成音频；仅记录所有者或管理员可操作。排队/生成中的记录由后台线程更新，
     * 为避免编辑内容被生成完成时的记录回写覆盖，暂不允许编辑。
     */
    public MusicGenerationResponse update(Long id, Long userId, boolean admin, MusicUpdateRequest request) {
        AiMusicGeneration record = requireRecord(id);
        if (!admin && !Objects.equals(record.getUserId(), userId)) {
            throw new BizException("无权操作该生成记录");
        }
        if (STATUS_QUEUED.equals(record.getStatus()) || STATUS_GENERATING.equals(record.getStatus())) {
            throw new BizException("生成中的记录暂不支持编辑，请等待生成完成");
        }
        if (LyricsAlignService.ALIGN_STATUS_ALIGNING.equals(record.getAlignStatus())) {
            throw new BizException("歌词对齐进行中，暂不支持编辑，请等待对齐完成");
        }
        if (request == null) {
            throw new BizException("请提供编辑内容");
        }
        String name = request.getName() == null ? "" : request.getName().trim();
        if (!StringUtils.hasText(name)) {
            throw new BizException("名称不能为空");
        }
        if (name.length() > MAX_NAME_LENGTH) {
            throw new BizException("名称不能超过 " + MAX_NAME_LENGTH + " 个字符");
        }
        String style = request.getStyle() == null ? "" : request.getStyle().trim();
        if (style.length() > MAX_STYLE_LENGTH) {
            throw new BizException("音乐风格不能超过 " + MAX_STYLE_LENGTH + " 个字符");
        }
        String theme = request.getTheme() == null ? "" : request.getTheme().trim();
        if (theme.length() > MAX_THEME_MOOD_LENGTH) {
            throw new BizException("歌曲主题不能超过 " + MAX_THEME_MOOD_LENGTH + " 个字符");
        }
        String mood = request.getMood() == null ? "" : request.getMood().trim();
        if (mood.length() > MAX_THEME_MOOD_LENGTH) {
            throw new BizException("歌曲情绪不能超过 " + MAX_THEME_MOOD_LENGTH + " 个字符");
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
        boolean lyricsChanged = !Objects.equals(record.getLyrics(), lyrics);
        record.setName(name);
        record.setStyle(style);
        record.setTheme(theme);
        record.setMood(mood);
        record.setPrompt(prompt);
        record.setLyrics(lyrics);
        record.setUpdateTime(LocalDateTime.now());
        generationMapper.updateById(record);
        // 歌词已变更：旧的对齐时间轴与对齐状态不再匹配，显式清空重置（updateById 忽略 null 字段，需单独置值）
        if (lyricsChanged && (StringUtils.hasText(record.getLyricsTimeline())
                || StringUtils.hasText(record.getAlignStatus()))) {
            record.setLyricsTimeline(null);
            record.setAlignStatus("");
            record.setAlignError("");
            generationMapper.update(null, new LambdaUpdateWrapper<AiMusicGeneration>()
                    .eq(AiMusicGeneration::getId, record.getId())
                    .set(AiMusicGeneration::getLyricsTimeline, null)
                    .set(AiMusicGeneration::getAlignStatus, "")
                    .set(AiMusicGeneration::getAlignError, ""));
        }
        return toResponse(record);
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
                                   int steps, String samplerMode, int loopDepth, String language,
                                   MusicServiceProfile profile) {
        // 接口风格（来自协议档案）：acestep15 = ACE-Step 1.5 异步任务 API
        // （/release_task → /query_result → 音频下载）；ace = 旧版 /v1/tasks/run 同步 base64 API
        // （sampler_mode/loop_depth 为旧协议专有参数）
        if ("acestep15".equalsIgnoreCase(profile.apiStyle())) {
            return synthesizeAceStep15(prompt, lyrics, durationSec, seed, steps, language, profile);
        }
        URI uri = createTaskRunUri(profile.baseUrl());
        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", profile.model());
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
        if (StringUtils.hasText(profile.apiKey())) {
            requestBuilder.header("Authorization", "Bearer " + profile.apiKey().trim());
        }

        long startNanos = System.nanoTime();
        try {
            HttpResponse<String> response =
                    sendInterruptible(requestBuilder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            String responseBody = response.body() == null ? "" : response.body();
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                String detail = extractErrorMessage(responseBody);
                throw new BizException("音乐生成失败，服务返回 HTTP " + response.statusCode()
                        + (StringUtils.hasText(detail) ? "：" + detail : ""));
            }
            DecodedAudio audio = parseAudioResponse(responseBody);
            long elapsedMs = Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
            log.info("音乐生成完成: model={}, durationSec={}, seed={}, steps={}, status={}, audioBytes={}, elapsedMs={}",
                    profile.model(), durationSec, seed, steps, response.statusCode(),
                    audio.bytes().length, elapsedMs);
            return new MusicResult(audio.bytes(), audio.sampleRate(), audio.channels(), elapsedMs, "wav");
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

    /**
     * ACE-Step 1.5 协议合成：提交任务（/release_task）→ 轮询结果（/query_result）→ 下载音频。
     * 与旧版 /v1/tasks/run 同步 base64 协议相对；sampler_mode/loop_depth 为旧协议专有参数，此协议不发送。
     */
    private MusicResult synthesizeAceStep15(String prompt, String lyrics, int durationSec, int seed,
                                            int steps, String language, MusicServiceProfile profile) {
        long startNanos = System.nanoTime();
        // 音频格式从模型配置读取（仅 ACE-Step 1.5 支持），未配置按 mp3
        String audioFormat = StringUtils.hasText(profile.audioFormat()) ? profile.audioFormat().trim() : "mp3";
        String taskId = releaseAceStepTask(prompt, lyrics, durationSec, seed, steps, language, audioFormat, profile);
        String audioFile = waitForAceStepTask(taskId, profile);
        byte[] audio = downloadAceStepAudio(audioFile, profile);
        long elapsedMs = Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
        log.info("ACE-Step 1.5 音乐生成完成: model={}, taskId={}, durationSec={}, seed={}, steps={}, audioFormat={}, audioBytes={}, elapsedMs={}",
                profile.model(), taskId, durationSec, seed, steps, audioFormat, audio.length, elapsedMs);
        return new MusicResult(audio, null, null, elapsedMs, audioFormat);
    }

    /** 提交 ACE-Step 1.5 生成任务：参数与参考客户端对齐（bpm/thinking/batch_size 按参考默认值）；audio_format 取自模型配置。 */
    private String releaseAceStepTask(String prompt, String lyrics, int durationSec, int seed,
                                      int steps, String language, String audioFormat, MusicServiceProfile profile) {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("prompt", prompt);
        body.put("lyrics", lyrics == null ? "" : lyrics);
        body.put("audio_duration", durationSec);
        body.put("bpm", ACESTEP15_DEFAULT_BPM);
        body.put("vocal_language", StringUtils.hasText(language) ? language : "auto");
        body.put("model", profile.model());
        body.put("thinking", true);
        body.put("inference_steps", steps);
        body.put("use_random_seed", seed < 0);
        body.put("seed", seed);
        body.put("audio_format", audioFormat);
        body.put("batch_size", 1);

        JsonNode data = postAceStepEnvelope("/release_task", body, profile);
        String taskId = data.path("task_id").asText("");
        if (!StringUtils.hasText(taskId)) {
            throw new BizException("ACE-Step 1.5 任务提交失败：响应未包含 task_id");
        }
        return taskId;
    }

    /** 轮询 ACE-Step 1.5 任务状态：status 1=成功（返回音频文件地址）、2=失败，其余等待重试；30 分钟超时。 */
    private String waitForAceStepTask(String taskId, MusicServiceProfile profile) {
        long deadline = System.currentTimeMillis() + ACESTEP15_POLL_TIMEOUT_MS;
        while (true) {
            ObjectNode body = objectMapper.createObjectNode();
            body.putArray("task_id_list").add(taskId);
            JsonNode data = postAceStepEnvelope("/query_result", body, profile);
            JsonNode task = data.isArray() && !data.isEmpty() ? data.get(0) : (data.isObject() ? data : null);
            if (task != null) {
                int status = task.path("status").asInt(0);
                if (status == 1) {
                    return extractAceStepAudioFile(task.path("result"));
                }
                if (status == 2) {
                    throw new BizException("音乐生成失败：" + truncateForMessage(aceStepResultText(task.path("result"))));
                }
            }
            if (System.currentTimeMillis() > deadline) {
                throw new BizException("音乐生成超时（超过 30 分钟），请检查音乐生成服务状态");
            }
            try {
                Thread.sleep(ACESTEP15_POLL_INTERVAL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new BizException("音乐生成被中断");
            }
        }
    }

    /**
     * 从任务结果提取音频文件地址：result 可能为 JSON 字符串/对象/数组，
     * 取第一个成功项（status=1）的 file 字段（http URL 或服务内路径）。
     */
    private String extractAceStepAudioFile(JsonNode resultNode) {
        JsonNode node = resultNode;
        if (node == null || node.isMissingNode() || node.isNull()) {
            throw new BizException("音乐生成成功，但服务未返回结果");
        }
        if (node.isTextual()) {
            try {
                node = objectMapper.readTree(node.asText());
            } catch (Exception e) {
                throw new BizException("音乐生成结果解析失败" + formatParseDetail(e));
            }
        }
        JsonNode items = node.isArray() ? node : objectMapper.createArrayNode().add(node);
        for (JsonNode item : items) {
            if (item.path("status").asInt(0) == 1) {
                String file = item.path("file").asText("");
                if (StringUtils.hasText(file)) {
                    return file;
                }
            }
        }
        throw new BizException("音乐生成成功，但服务未返回可用音频文件");
    }

    /** 下载 ACE-Step 1.5 音频：file 为 http URL 或服务内路径（拼接服务基础地址，与 urljoin 语义一致）；300 秒超时。 */
    private byte[] downloadAceStepAudio(String file, MusicServiceProfile profile) {
        URI uri = file.startsWith("http") ? URI.create(file) : resolveAceStepUri(profile.baseUrl(), file);
        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder()
                .uri(uri)
                .timeout(ACESTEP15_DOWNLOAD_TIMEOUT)
                .GET();
        if (StringUtils.hasText(profile.apiKey())) {
            requestBuilder.header("Authorization", "Bearer " + profile.apiKey().trim());
        }
        try {
            HttpResponse<byte[]> response = sendInterruptible(requestBuilder.build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new BizException("音频下载失败，目标 " + uri + "，服务返回 HTTP " + response.statusCode());
            }
            byte[] bytes = response.body();
            if (bytes == null || bytes.length == 0) {
                throw new BizException("音频下载失败：服务返回空内容");
            }
            return bytes;
        } catch (BizException e) {
            throw e;
        } catch (HttpTimeoutException e) {
            throw new BizException("音频下载超时，请检查音乐生成服务与网络");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException("音乐生成被中断");
        } catch (Exception e) {
            throw new BizException("音频下载失败，请检查音乐生成服务地址与网络连接");
        }
    }

    /** POST ACE-Step 1.5 端点并校验响应信封（{code, error, data}）：返回 data 节点（data 缺失时返回根节点）。 */
    private JsonNode postAceStepEnvelope(String endpoint, ObjectNode body, MusicServiceProfile profile) {
        URI uri = resolveAceStepUri(profile.baseUrl(), endpoint);
        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder()
                .uri(uri)
                .header("Content-Type", "application/json")
                .timeout(ACESTEP15_REQUEST_TIMEOUT)
                .POST(HttpRequest.BodyPublishers.ofString(writeAceStepBody(body), StandardCharsets.UTF_8));
        if (StringUtils.hasText(profile.apiKey())) {
            requestBuilder.header("Authorization", "Bearer " + profile.apiKey().trim());
        }
        try {
            HttpResponse<String> response = sendInterruptible(requestBuilder.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            String responseBody = response.body() == null ? "" : response.body();
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                // 标准错误字段为空时附原始响应片段，连同目标 URL 一起报出，
                // 便于定位网关/框架错误页与服务地址配置问题
                String detail = extractErrorMessage(responseBody);
                if (!StringUtils.hasText(detail)) {
                    detail = truncateForMessage(responseBody);
                }
                throw new BizException("ACE-Step 1.5 调用失败，目标 " + uri + "，服务返回 HTTP " + response.statusCode()
                        + (StringUtils.hasText(detail) ? "：" + detail : ""));
            }
            JsonNode root;
            try {
                root = objectMapper.readTree(responseBody);
            } catch (Exception e) {
                throw new BizException("ACE-Step 1.5 响应不是有效 JSON" + formatParseDetail(e));
            }
            int code = root.path("code").asInt(200);
            if (code != 200) {
                String error = root.path("error").asText("");
                throw new BizException("ACE-Step 1.5 返回错误"
                        + (StringUtils.hasText(error) ? "：" + truncateForMessage(error) : ""));
            }
            JsonNode data = root.path("data");
            return data.isMissingNode() || data.isNull() ? root : data;
        } catch (BizException e) {
            throw e;
        } catch (HttpTimeoutException e) {
            throw new BizException("连接音乐生成服务超时，请检查服务地址与网络");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException("音乐生成被中断");
        } catch (Exception e) {
            throw new BizException("ACE-Step 1.5 调用失败，请检查音乐生成服务的地址、模型名称和网络连接");
        }
    }

    private String writeAceStepBody(ObjectNode body) {
        try {
            return objectMapper.writeValueAsString(body);
        } catch (Exception e) {
            throw new BizException("请求体序列化失败: " + e.getMessage());
        }
    }

    /** 从任务结果提取失败原因：可能为纯文本或 JSON，取文本或紧凑字符串。 */
    private static String aceStepResultText(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return "";
        }
        return node.isTextual() ? node.asText() : node.toString();
    }

    /** 截断错误信息：避免 result JSON 全文过长撑爆提示。 */
    private static String truncateForMessage(String value) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        return trimmed.length() <= 300 ? trimmed : trimmed.substring(0, 300) + "…";
    }

    /**
     * 解析 ACE-Step 1.5 端点或服务内文件路径为完整 URL：
     * 校验基础地址（与旧协议同规则）并保留部署路径前缀，路径拼接与 urljoin 语义一致。
     */
    private URI resolveAceStepUri(String serviceBaseUrl, String endpoint) {
        URI baseUri = URI.create(serviceBaseUrl.trim());
        String scheme = baseUri.getScheme();
        if (!Set.of("http", "https").contains(scheme == null ? "" : scheme.toLowerCase())
                || !StringUtils.hasText(baseUri.getHost())
                || baseUri.getUserInfo() != null
                || baseUri.getQuery() != null
                || baseUri.getFragment() != null) {
            throw new BizException("音乐生成服务地址必须是无凭据、无查询参数的 HTTP 或 HTTPS URL");
        }
        String basePath = baseUri.getPath() == null ? "" : baseUri.getPath().replaceAll("/+$", "");
        String path = endpoint == null ? "" : endpoint.replaceAll("^/+", "");
        return URI.create(scheme.toLowerCase() + "://" + baseUri.getHost()
                + (baseUri.getPort() == -1 ? "" : ":" + baseUri.getPort())
                + basePath + (StringUtils.hasText(path) ? "/" + path : ""));
    }

    private void uploadAudio(byte[] audio, String objectName, String format) {
        try {
            boolean exists = minioClient.bucketExists(BucketExistsArgs.builder().bucket(musicBucket).build());
            if (!exists) {
                minioClient.makeBucket(MakeBucketArgs.builder().bucket(musicBucket).build());
            }
            minioClient.putObject(PutObjectArgs.builder()
                    .bucket(musicBucket).object(objectName)
                    .stream(new ByteArrayInputStream(audio), audio.length, -1)
                    .contentType("mp3".equalsIgnoreCase(format) ? "audio/mpeg" : "audio/wav")
                    .build());
        } catch (Exception e) {
            throw new BizException("保存生成音频失败: " + e.getMessage());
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

    /** 收藏标记判断（NULL 视为未收藏，兼容迁移前存量记录） */
    private static boolean isFavorited(AiMusicGeneration record) {
        return record.getIsFavorite() != null && record.getIsFavorite() == 1;
    }

    private MusicGenerationResponse toResponse(AiMusicGeneration record) {
        return toResponse(record, resolveModelName(record));
    }

    /** 单条记录按 modelId 解析档案名称（ID 为空直接 null，不查库） */
    private String resolveModelName(AiMusicGeneration record) {
        Long modelId = record.getModelId();
        if (modelId == null) {
            return null;
        }
        return musicProtocolService.namesByIds(List.of(modelId)).get(modelId);
    }

    /** resolvedModelName：按 modelId 实时解析的档案名称；解析不到（档案删除/历史记录无 ID）显示空 */
    private MusicGenerationResponse toResponse(AiMusicGeneration record, String resolvedModelName) {
        MusicGenerationResponse response = new MusicGenerationResponse();
        response.setId(record.getId());
        response.setName(record.getName());
        response.setModelName(resolvedModelName);
        response.setStyle(record.getStyle());
        response.setTheme(record.getTheme());
        response.setMood(record.getMood());
        response.setPrompt(record.getPrompt());
        response.setLyrics(record.getLyrics());
        response.setLyricsAligned(StringUtils.hasText(record.getLyricsTimeline()));
        response.setAlignStatus(record.getAlignStatus() == null ? "" : record.getAlignStatus());
        response.setAlignError(record.getAlignError() == null ? "" : record.getAlignError());
        response.setDurationSec(record.getDurationSec());
        response.setSeed(record.getSeed());
        response.setSteps(record.getNumInferenceSteps());
        response.setSamplerMode(record.getSamplerMode());
        response.setLoopDepth(record.getLoopDepth());
        response.setLanguage(record.getLanguage());
        response.setStatus(record.getStatus());
        response.setGenSource(record.getGenSource());
        response.setIsFavorite(record.getIsFavorite() == null ? 0 : record.getIsFavorite());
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
            if (!StringUtils.hasText(message)) {
                // FastAPI 校验错误格式：{"detail": "..."} 或 {"detail": [{"loc": [...], "msg": "..."}]}
                JsonNode detail = root.path("detail");
                if (detail.isArray() && !detail.isEmpty()) {
                    StringBuilder parts = new StringBuilder();
                    for (JsonNode item : detail) {
                        if (parts.length() > 0) {
                            parts.append("; ");
                        }
                        parts.append(item.path("loc").toString()).append(" ").append(item.path("msg").asText(""));
                    }
                    message = parts.toString();
                } else {
                    message = detail.asText("");
                }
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

    /** 生成参数回退链：请求显式给值 > 模型（协议档案）配置值 > 全局默认（MusicProperties） */
    private static int firstInt(Integer requestValue, Integer modelValue, int fallback) {
        if (requestValue != null) return requestValue;
        if (modelValue != null) return modelValue;
        return fallback;
    }

    private static String firstText(String requestValue, String modelValue, String fallback) {
        if (StringUtils.hasText(requestValue)) return requestValue.trim();
        if (StringUtils.hasText(modelValue)) return modelValue.trim();
        return fallback;
    }

    private static long safeCurrent(long current) {
        return Math.max(1, current);
    }

    private static long safeSize(long size) {
        return Math.min(100, Math.max(1, size));
    }

    /** 本次生成的服务档案：接口风格 + 服务地址 + 模型名称 + API Key（协议档案解析出的不可变快照） */
    /** 生成协议供应商非 audio.cpp 类型时，卸载全部 audio.cpp 供应商已加载模型（释放显存）；
     *  当前协议即 audio.cpp 则保留。卸载异常按供应商捕获告警，不影响生成提交流程。 */
    private void releaseAudioCppModelsIfUnused(AiMusicProtocol protocol) {
        try {
            List<ModelProviderDtos.Response> providers = providerService.list();
            String currentType = providers.stream()
                    .filter(p -> Objects.equals(p.getId(), protocol.getProviderId()))
                    .map(ModelProviderDtos.Response::getProviderType)
                    .findFirst().orElse("");
            if (ModelProviderService.isAudioCpp(currentType)) {
                // 当前用 audio.cpp：仅保留本次模型，卸载其已加载的其他模型释放显存
                List<String> unloaded = audioCppModelService.unloadOthers(protocol.getProviderId(), protocol.getModel());
                if (!unloaded.isEmpty()) {
                    log.info("当前音乐模型由 audio.cpp 托管，已卸载其他已加载模型 {} 个释放显存：{}", unloaded.size(), unloaded);
                }
                return;
            }
            for (ModelProviderDtos.Response provider : providers) {
                if (!ModelProviderService.isAudioCpp(provider.getProviderType())) {
                    continue;
                }
                try {
                    audioCppModelService.unloadAll(provider.getId());
                    log.info("当前音乐模型非 audio.cpp 托管，已卸载 audio.cpp 供应商「{}」的全部模型释放显存", provider.getName());
                } catch (Exception e) {
                    log.warn("卸载 audio.cpp 供应商「{}」模型失败，继续生成流程", provider.getName(), e);
                }
            }
        } catch (Exception e) {
            log.warn("检测 audio.cpp 模型驻留状态失败，跳过卸载", e);
        }
    }

    private record MusicServiceProfile(String apiStyle, String baseUrl, String model, String apiKey, String audioFormat) {}

    private record MusicResult(byte[] bytes, Integer sampleRate, Integer channels, Long elapsedMs, String format) {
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
