package com.collect.ai.rag.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.collect.ai.entity.AiMusicGeneration;
import com.collect.ai.mapper.AiMusicGenerationMapper;
import com.collect.ai.rag.config.MusicProperties;
import com.collect.ai.rag.config.StarsProperties;
import com.collect.ai.rag.config.WhisperxProperties;
import com.collect.common.exception.BizException;
import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 歌词对齐：把生成音频与已知歌词对齐，行级时间轴保存到 ai_music_generation.lyrics_timeline
 * （播放器据此精确同步歌词）。支持两种引擎（默认用接口配置 app.ai.music.align-engine 所选，
 * 手动提交对齐时可单独指定引擎）：
 * <ul>
 *   <li>whisperX（默认）：发送音频到 whisperX 转写服务（官方 CLI 的 HTTP 封装，POST /transcribe），
 *       取回转写结果的词级时间戳，再经 {@link LyricsTimelineMatcher} 与歌词逐行匹配——
 *       whisperX 只做转写、不支持「传入歌词强制对齐」，对齐质量取决于识别结果与歌词的吻合程度：
 *       匹配到的行取段/词级时间，未匹配的行按字符权重插值；</li>
 *   <li>STARS（歌声强制对齐）：歌词经 {@link LyricsPhonemizer} 音素化（官方 metadata 口径），
 *       音频从 MinIO 下载写入与 STARS 容器共享的目录，提交 STARS 服务（/infer，官方推理 CLI 的 HTTP 封装）
 *       强制对齐，取回 TextGrid 字级时间构建时间轴——歌词逐字对齐演唱音频，歌声对齐精度更高，
 *       暂仅支持中文歌词（英文音素化需 MFA 英文词典）。</li>
 * </ul>
 *
 * 对齐为异步任务（转写/推理耗时可达分钟级）：submitAlign 同步校验后置 ALIGNING 并交后台线程执行，
 * 立即返回；完成后置 ALIGNED（时间轴落库）或 FAILED（原因见 align_error），前端轮询详情接口获取状态。
 *
 * 服务地址/语言/超时来自 app.ai.whisperx 与 app.ai.stars
 * （音乐生成「接口配置」页可编辑、保存即生效）；当前引擎地址为空时功能不可用。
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
    /** 对齐状态机（ai_music_generation.align_status）：空=未对齐/已重置 */
    public static final String ALIGN_STATUS_ALIGNING = "ALIGNING";
    public static final String ALIGN_STATUS_ALIGNED = "ALIGNED";
    public static final String ALIGN_STATUS_FAILED = "FAILED";
    /** 失败原因落库长度上限（align_error 列 512，留余量） */
    private static final int MAX_ERROR_LENGTH = 500;
    /** 歌词对齐引擎：whisperx=whisperX 转写匹配、stars=STARS 歌声强制对齐（与 app.ai.music.align-engine 取值一致） */
    public static final String ENGINE_WHISPERX = "whisperx";
    public static final String ENGINE_STARS = "stars";

    /** 固定 HTTP/1.1：whisperX 服务（uvicorn）不支持 h2c 升级，JDK 客户端默认的升级探测会触发其 "Unsupported upgrade request" 告警 */
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    /**
     * 对齐执行器：单线程守护——对齐任务耗时长（转写可达分钟级），单线程天然串行
     * （whisperX 服务本身是瓶颈，并行无益）；进程退出时在途任务被中断，
     * 残留 ALIGNING 记录由下次启动的 resetStaleAligning 清理。
     */
    private final ExecutorService alignExecutor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "lyrics-align");
        thread.setDaemon(true);
        return thread;
    });

    private final AiMusicGenerationMapper generationMapper;
    private final MinioClient minioClient;
    private final WhisperxProperties properties;
    private final StarsProperties starsProperties;
    private final MusicProperties musicProperties;
    private final ObjectMapper objectMapper;

    /**
     * 提交歌词对齐（异步，引擎取接口配置）：同步校验通过后标记 ALIGNING 并交后台线程执行，立即返回；
     * 前端轮询详情接口获取终态（ALIGNED=时间轴已落库，FAILED=align_error 为原因）。
     * 仅记录所有者或管理员可操作；排队/生成中/对齐中、无歌词或无音频的记录不可提交。
     */
    public void submitAlign(Long id, Long userId, boolean admin) {
        submitAlign(id, userId, admin, null);
    }

    /**
     * 提交歌词对齐（异步，可选引擎）：engineOverride 为本次对齐显式选择的引擎（whisperx/stars，大小写不敏感），
     * 空则用接口配置所选引擎（app.ai.music.align-engine）；校验对应引擎服务已配置后标记 ALIGNING 交后台执行。
     */
    public void submitAlign(Long id, Long userId, boolean admin, String engineOverride) {
        AiMusicGeneration record = requireRecord(id);
        if (!admin && !Objects.equals(record.getUserId(), userId)) {
            throw new BizException("无权操作该生成记录");
        }
        if (MusicGenerationService.STATUS_QUEUED.equals(record.getStatus())
                || MusicGenerationService.STATUS_GENERATING.equals(record.getStatus())) {
            throw new BizException("记录正在生成中，暂无法对齐歌词，请等待生成完成");
        }
        if (ALIGN_STATUS_ALIGNING.equals(record.getAlignStatus())) {
            throw new BizException("歌词对齐进行中，请等待完成");
        }
        if (!StringUtils.hasText(record.getLyrics())) {
            throw new BizException("该生成记录没有歌词，无法对齐");
        }
        if (!StringUtils.hasText(record.getAudioObject())) {
            throw new BizException("该生成记录没有音频文件，无法对齐");
        }
        String engine = resolveEngine(engineOverride);
        if (ENGINE_STARS.equals(engine)) {
            if (!StringUtils.hasText(starsProperties.getBaseUrl())) {
                throw new BizException("STARS 歌词对齐服务未配置，请在「音乐生成 → 接口配置」填写服务地址");
            }
            if (!StringUtils.hasText(starsProperties.getMusicDir()) || !StringUtils.hasText(starsProperties.getRemoteMusicDir())) {
                throw new BizException("STARS 音频共享目录未配置，请在「音乐生成 → 接口配置」填写后端写入目录与 STARS 容器内路径");
            }
        } else if (!StringUtils.hasText(properties.getBaseUrl())) {
            throw new BizException("whisperX 歌词对齐服务未配置，请在「音乐生成 → 接口配置」填写服务地址");
        }
        markAligningAndSubmit(record, engine);
        log.info("歌词对齐任务已提交: id={}, engine={}", record.getId(), engine);
    }

    /**
     * 生成完成后自动对齐：生成任务把记录置为 COMPLETED 后调用。
     * 条件不满足（无歌词/无音频/当前引擎未配置/已在对齐）时静默跳过仅记日志；
     * 提交异常一律吞掉，不影响生成结果。
     */
    public void autoAlignAfterGeneration(Long recordId) {
        try {
            AiMusicGeneration record = generationMapper.selectById(recordId);
            if (record == null) {
                return;
            }
            if (!StringUtils.hasText(record.getLyrics()) || !StringUtils.hasText(record.getAudioObject())) {
                log.info("生成后自动歌词对齐跳过（无歌词或无音频）: id={}", recordId);
                return;
            }
            String engine = resolveEngine(null);
            if (ENGINE_STARS.equals(engine)) {
                if (!StringUtils.hasText(starsProperties.getBaseUrl())) {
                    log.info("生成后自动歌词对齐跳过（STARS 未配置）: id={}", recordId);
                    return;
                }
            } else if (!StringUtils.hasText(properties.getBaseUrl())) {
                log.info("生成后自动歌词对齐跳过（whisperX 未配置）: id={}", recordId);
                return;
            }
            if (ALIGN_STATUS_ALIGNING.equals(record.getAlignStatus())) {
                return;
            }
            markAligningAndSubmit(record, engine);
            log.info("生成后自动歌词对齐已提交: id={}, engine={}", recordId, engine);
        } catch (Exception e) {
            log.warn("生成后自动歌词对齐提交失败: id={}, 原因={}", recordId, e.getMessage());
        }
    }

    /** 标记 ALIGNING 并提交后台任务（用户提交与生成后自动对齐共用；引擎随任务传递） */
    private void markAligningAndSubmit(AiMusicGeneration record, String engine) {
        record.setAlignStatus(ALIGN_STATUS_ALIGNING);
        record.setAlignError("");
        record.setUpdateTime(LocalDateTime.now());
        generationMapper.updateById(record);
        Long recordId = record.getId();
        alignExecutor.submit(() -> performAlign(recordId, engine));
    }

    /**
     * 后台执行对齐：重取记录（对齐期间歌词编辑被拦截，内容稳定）→ 按提交时的引擎对齐 → 落库。
     * 成功置 ALIGNED；失败置 FAILED 并记录原因（保留旧时间轴：歌词未变，旧结果仍可用）。
     */
    private void performAlign(Long id, String engine) {
        AiMusicGeneration record = generationMapper.selectById(id);
        if (record == null) {
            log.info("歌词对齐任务跳过（记录已删除）: id={}", id);
            return;
        }
        try {
            byte[] audio = fetchAudio(record);
            LyricsTimelineMatcher.Timeline timeline = ENGINE_STARS.equals(engine)
                    ? alignWithStars(record, audio)
                    : alignWithWhisperx(record, audio);
            long matched = timeline.lines().stream().filter(LyricsTimelineMatcher.TimelineLine::matched).count();
            record.setLyricsTimeline(writeTimelineJson(timeline));
            record.setAlignStatus(ALIGN_STATUS_ALIGNED);
            record.setAlignError("");
            record.setUpdateTime(LocalDateTime.now());
            generationMapper.updateById(record);
            log.info("歌词对齐完成: id={}, engine={}, language={}, lines={}, matched={}, durationSec={}",
                    id, engine, timeline.language(), timeline.lines().size(),
                    matched, timeline.duration());
        } catch (Exception e) {
            String reason = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            log.warn("歌词对齐失败: id={}, 原因={}", id, reason);
            try {
                record.setAlignStatus(ALIGN_STATUS_FAILED);
                record.setAlignError(truncate(reason, MAX_ERROR_LENGTH));
                record.setUpdateTime(LocalDateTime.now());
                generationMapper.updateById(record);
            } catch (Exception updateError) {
                log.warn("写入歌词对齐失败状态失败: id={}, 原因={}", id, updateError.getMessage());
            }
        }
    }

    /** whisperX 引擎：转写 + 与歌词匹配（原 whisperX 路径） */
    private LyricsTimelineMatcher.Timeline alignWithWhisperx(AiMusicGeneration record, byte[] audio) {
        LyricsTimelineMatcher.Transcript transcript = transcribe(audio, record);
        double fallbackDuration = record.getDurationSec() == null ? 0 : record.getDurationSec();
        return LyricsTimelineMatcher.match(record.getLyrics(), transcript, fallbackDuration);
    }

    /**
     * STARS 引擎（歌声强制对齐）：歌词音素化 → 音频写入共享目录 → POST /infer（官方 metadata 口径）→
     * 下载 TextGrid 对齐结果 → words 层字级时间构建行级时间轴。共享目录中的临时音频用后删除。
     */
    private LyricsTimelineMatcher.Timeline alignWithStars(AiMusicGeneration record, byte[] audio) {
        LyricsPhonemizer.Metadata metadata = LyricsPhonemizer.phonemize(record.getLyrics());
        if (metadata.isEmpty()) {
            throw new BizException("歌词没有可对齐的中文字符（STARS 对齐暂仅支持中文歌词，可在「接口配置」切回 whisperX 引擎）");
        }
        String itemBase = "song-" + record.getId();
        String extension = audioExtension(record.getAudioFormat());
        Path audioFile = writeStarsAudio(audio, itemBase + "." + extension);
        try {
            JsonNode inferResult = requestStarsInfer(itemBase, itemBase + "." + extension, metadata);
            String job = inferResult.path("job").asText("");
            JsonNode textGrid = findTextGridFile(inferResult.path("files"), inferResult.path("log_tail").asText(""));
            byte[] content = downloadStarsOutput(textGrid.path("url").asText(""), job);
            TextGridParser.ParsedTextGrid parsed = TextGridParser.parse(new String(content, StandardCharsets.UTF_8));
            if (parsed.words().isEmpty()) {
                throw new BizException("STARS 对齐结果（job=" + job + "）没有 words 层时间区间");
            }
            double fallbackDuration = record.getDurationSec() == null ? 0 : record.getDurationSec();
            double duration = parsed.xmax() > 0 ? parsed.xmax() : fallbackDuration;
            return LyricsTimelineMatcher.buildFromAlignedWords(record.getLyrics(), parsed.words(), duration);
        } finally {
            deleteStarsAudioQuietly(audioFile);
        }
    }

    /** 默认对齐引擎（接口配置 app.ai.music.align-engine 所选，归一为 whisperx/stars）：对齐引擎选择弹窗的默认值 */
    public String defaultEngine() {
        return normalizeEngine(musicProperties.getAlignEngine());
    }

    /** 解析对齐引擎：显式选择优先（whisperx/stars，大小写不敏感），空则用接口配置；非法值报错 */
    private String resolveEngine(String engineOverride) {
        if (StringUtils.hasText(engineOverride)) {
            String engine = engineOverride.trim().toLowerCase();
            if (!ENGINE_WHISPERX.equals(engine) && !ENGINE_STARS.equals(engine)) {
                throw new BizException("对齐引擎只能是 whisperx 或 stars");
            }
            return engine;
        }
        return defaultEngine();
    }

    /** 引擎值归一：stars → stars，其余（含空/非法配置值）→ whisperx（兼容历史配置） */
    private static String normalizeEngine(String engine) {
        String value = engine == null ? "" : engine.trim().toLowerCase();
        return ENGINE_STARS.equals(value) ? ENGINE_STARS : ENGINE_WHISPERX;
    }

    /** 后端写对齐音频的共享目录（去空格）：与 remoteMusicDir 须经 STARS 容器挂载一一对应（宿主 <子目录> ↔ 容器 <同名子目录>） */
    private String musicDir() {
        return starsProperties.getMusicDir() == null ? "" : starsProperties.getMusicDir().trim();
    }

    /** STARS 容器内可见的音频目录（去尾部斜杠）：wav_fn 传该目录下的文件名 */
    private String remoteMusicDir() {
        String dir = starsProperties.getRemoteMusicDir() == null ? "" : starsProperties.getRemoteMusicDir().trim();
        while (dir.endsWith("/")) {
            dir = dir.substring(0, dir.length() - 1);
        }
        return dir;
    }

    /** 音频扩展名：跟随记录音频格式（mp3/wav），异常值回退 wav */
    private static String audioExtension(String audioFormat) {
        String format = audioFormat == null ? "" : audioFormat.trim().toLowerCase();
        return ("mp3".equals(format) || "wav".equals(format)) ? format : "wav";
    }

    /** 音频写入 STARS 共享目录（目录不存在自动创建；STARS 容器经 bind-mount 读取，见 docker-compose crawler-ai-service volumes） */
    private Path writeStarsAudio(byte[] audio, String fileName) {
        String dir = musicDir();
        if (!StringUtils.hasText(dir)) {
            throw new BizException("STARS 音频共享目录未配置，请在「音乐生成 → 接口配置」填写");
        }
        try {
            Path musicDir = Paths.get(dir);
            Files.createDirectories(musicDir);
            Path file = musicDir.resolve(fileName);
            Files.write(file, audio);
            log.info("对齐音频已写入 STARS 共享目录: {} ({} bytes)", file, audio.length);
            return file;
        } catch (Exception e) {
            throw new BizException("写入 STARS 共享音频目录失败（" + dir + "）：" + e.getMessage()
                    + "；请确认该目录与 STARS 容器共享挂载且进程可写");
        }
    }

    /** 对齐结束后删除共享目录中的临时音频（尽力删除，失败仅记日志） */
    private void deleteStarsAudioQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (Exception e) {
            log.warn("删除 STARS 共享目录临时音频失败: {}, 原因: {}", file, e.getMessage());
        }
    }

    /** 提交 STARS 对齐（POST /infer，官方 metadata 口径 items[{item_name, wav_fn, word, ph, ph2words}]）：返回响应 JSON */
    private JsonNode requestStarsInfer(String itemName, String audioFileName, LyricsPhonemizer.Metadata metadata) {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", starsProperties.getModel() == null ? "chinese" : starsProperties.getModel().trim());
        ObjectNode item = body.putArray("items").addObject();
        item.put("item_name", itemName);
        item.put("wav_fn", remoteMusicDir() + "/" + audioFileName);
        ArrayNode wordNode = item.putArray("word");
        for (String word : metadata.words()) {
            wordNode.add(word);
        }
        ArrayNode phNode = item.putArray("ph");
        for (String phone : metadata.ph()) {
            phNode.add(phone);
        }
        ArrayNode ph2wordsNode = item.putArray("ph2words");
        for (Integer index : metadata.ph2words()) {
            ph2wordsNode.add(index);
        }
        String requestBody;
        try {
            requestBody = objectMapper.writeValueAsString(body);
        } catch (Exception e) {
            throw new BizException("STARS 对齐请求序列化失败: " + e.getMessage());
        }
        HttpRequest request = HttpRequest.newBuilder(starsUri("infer"))
                .timeout(Duration.ofSeconds(starsProperties.getTimeoutSeconds()))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response;
        try {
            response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException("STARS 对齐请求被中断");
        } catch (Exception e) {
            throw new BizException("STARS 对齐请求失败: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
        String responseBody = response.body() == null ? "" : response.body();
        if (response.statusCode() != 200) {
            String message = describeStarsError(response.statusCode(), responseBody);
            // wav_fn not found 有两类常见原因：①「STARS 容器音频目录」误填宿主路径；②两个音频目录子目录不一一对应
            // （音频写入「STARS 音频共享目录」对应子目录，wav_fn 却指向「STARS 容器音频目录」下另一子目录）：
            // 附两目录当前值便于直接核对，避免把子目录不一致误判为路径视角问题
            if (responseBody.contains("wav_fn not found")) {
                message += "；wav_fn 须为 STARS 容器内挂载视角的路径（如 /data/music-prod/…）："
                        + "请核对「STARS 音频共享目录」（当前 " + musicDir() + "）与「STARS 容器音频目录」（当前 " + remoteMusicDir()
                        + "）是否一一对应（宿主 /mnt/local/docker/stars/<子目录> ↔ 容器 /data/<子目录>），"
                        + "误填宿主路径或两者子目录不一致均会报 not found";
            }
            throw new BizException(message);
        }
        try {
            return objectMapper.readTree(responseBody);
        } catch (Exception e) {
            throw new BizException("STARS 响应不是有效 JSON: " + truncate(responseBody, 200));
        }
    }

    /**
     * 从 /infer 响应 files 中定位 TextGrid 对齐结果：优先 textgrid/ 目录下，其次任意 .TextGrid；
     * 找不到时附服务日志尾部（log_tail）给出明确错误（对齐脚本失败/检查点未就绪等）。
     */
    private JsonNode findTextGridFile(JsonNode files, String logTail) {
        JsonNode fallback = null;
        if (files.isArray()) {
            for (JsonNode file : files) {
                String name = file.path("name").asText("");
                if (!name.toLowerCase().endsWith(".textgrid")) {
                    continue;
                }
                if (name.startsWith("textgrid/")) {
                    return file;
                }
                if (fallback == null) {
                    fallback = file;
                }
            }
        }
        if (fallback != null) {
            return fallback;
        }
        String tail = truncate(logTail, MAX_ERROR_LOG_CHARS);
        throw new BizException("STARS 未返回对齐结果文件（TextGrid），可能对齐失败"
                + (StringUtils.hasText(tail) ? "；服务日志尾部：…" + tail : ""));
    }

    /** 下载 STARS 输出文件（GET /outputs/{job}/{path}，url 来自 /infer 响应 files[].url） */
    private byte[] downloadStarsOutput(String url, String job) {
        if (!StringUtils.hasText(url)) {
            throw new BizException("STARS 输出文件地址缺失（job=" + job + "）");
        }
        HttpRequest request = HttpRequest.newBuilder(starsUri(url))
                .timeout(Duration.ofSeconds(starsProperties.getTimeoutSeconds()))
                .GET()
                .build();
        try {
            HttpResponse<byte[]> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() != 200) {
                throw new BizException("STARS 对齐结果下载失败（HTTP " + response.statusCode() + "，job=" + job + "）");
            }
            byte[] bytes = response.body();
            if (bytes == null || bytes.length == 0) {
                throw new BizException("STARS 对齐结果为空（job=" + job + "）");
            }
            return bytes;
        } catch (BizException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException("STARS 对齐结果下载被中断");
        } catch (Exception e) {
            throw new BizException("STARS 对齐结果下载失败: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    /** 拼接 STARS 服务地址与端点路径：基础地址去掉尾部斜杠后拼接（url 形如 /outputs/... 时兼容前导斜杠） */
    private URI starsUri(String path) {
        String base = starsProperties.getBaseUrl().trim();
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String normalized = path.startsWith("/") ? path.substring(1) : path;
        return URI.create(base + "/" + normalized);
    }

    /**
     * 描述 STARS 失败：参数校验失败 detail 为字符串；推理失败 detail 为 {returncode, log, log_file}，
     * 附日志尾部便于定位检查点未下载、显存不足、wav 路径不可读等环境问题。
     */
    private String describeStarsError(int statusCode, String body) {
        String detail = "";
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode detailNode = root.path("detail");
            if (detailNode.isTextual()) {
                detail = detailNode.asText("").trim();
            } else {
                String log = detailNode.path("log").asText("").trim();
                if (StringUtils.hasText(log)) {
                    String logTail = log.length() > MAX_ERROR_LOG_CHARS
                            ? log.substring(log.length() - MAX_ERROR_LOG_CHARS) : log;
                    detail = "returncode=" + detailNode.path("returncode").asText("") + "；服务日志尾部：…" + logTail;
                } else {
                    detail = truncate(body, MAX_ERROR_LOG_CHARS);
                }
            }
        } catch (Exception e) {
            detail = truncate(body, MAX_ERROR_LOG_CHARS);
        }
        return "STARS 对齐失败（HTTP " + statusCode + "）"
                + (StringUtils.hasText(detail) ? "：" + detail : "（服务端无响应内容）");
    }

    /** 服务启动时重置残留的 ALIGNING 记录为 FAILED：在途对齐任务随进程退出被中断，不会自行完成 */
    @EventListener(ApplicationReadyEvent.class)
    public void resetStaleAligning() {
        try {
            int reset = generationMapper.update(null, new LambdaUpdateWrapper<AiMusicGeneration>()
                    .eq(AiMusicGeneration::getAlignStatus, ALIGN_STATUS_ALIGNING)
                    .set(AiMusicGeneration::getAlignStatus, ALIGN_STATUS_FAILED)
                    .set(AiMusicGeneration::getAlignError, "服务重启，对齐中断"));
            if (reset > 0) {
                log.warn("已重置 {} 条服务重启中断的歌词对齐记录为 FAILED", reset);
            }
        } catch (Exception e) {
            log.warn("清理残留歌词对齐记录失败: {}", e.getMessage());
        }
    }

    private AiMusicGeneration requireRecord(Long id) {
        AiMusicGeneration record = id == null ? null : generationMapper.selectById(id);
        if (record == null) {
            throw new BizException("生成记录不存在");
        }
        return record;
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
