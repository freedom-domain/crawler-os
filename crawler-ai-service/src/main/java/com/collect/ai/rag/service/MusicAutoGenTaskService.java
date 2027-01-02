package com.collect.ai.rag.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.collect.ai.entity.AiMusicAutoGenTask;
import com.collect.ai.entity.AiMusicAutoGenTaskRun;
import com.collect.ai.mapper.AiMusicAutoGenTaskMapper;
import com.collect.ai.mapper.AiMusicAutoGenTaskRunMapper;
import com.collect.ai.rag.config.MusicCreativeOptions;
import com.collect.ai.rag.config.MusicProperties;
import com.collect.ai.rag.dto.MusicAssistAllResponse;
import com.collect.ai.rag.dto.MusicAutoGenTaskRequest;
import com.collect.ai.rag.dto.MusicAutoGenTaskResponse;
import com.collect.ai.rag.dto.MusicAutoGenTaskRunResponse;
import com.collect.ai.rag.dto.MusicGenerationResponse;
import com.collect.ai.rag.dto.MusicGenerateRequest;
import com.collect.ai.rag.dto.MusicProtocolResponse;
import com.collect.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 音乐自动生成任务管理（定时版 AI 一键生成）：任务的增删改查与启停，以及供定时任务调用的「到期触发」。
 *
 * <p>触发时先调用 {@link RagService#generateMusicAssistAll} 由 AI 据任务的选择参数
 * （主题/情绪/风格/乐器/描述）创作歌曲名称/风格描述/推荐时长，再传给 {@link MusicGenerationService#generate}
 * 生成音乐；预置歌词的处理有两种模式（lyricsMode，仅填写了预置歌词时生效）：
 * ARRANGE=文字保持不变、AI 仅改编排（走 {@link RagService#generateMusicAssistText} 歌词编排逻辑）；
 * REWRITE=文字作参考、AI 生成新内容并编排；留空才由 AI 自由创作歌词；
 * 生成记录归属任务创建者（user_id），每次触发使用随机种子保证结果多样。
 * 单个任务触发失败只记录日志、不影响其它任务。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MusicAutoGenTaskService {

    /** 与 MusicGenerationService 的校验上限保持一致 */
    private static final int MAX_PROMPT_LENGTH = 2000;
    private static final int MAX_NAME_LENGTH = 128;
    /** 生成间隔范围：1 分钟 ~ 1 周（分钟） */
    private static final int MIN_INTERVAL_MIN = 1;
    private static final int MAX_INTERVAL_MIN = 60 * 24 * 7;
    private static final int DEFAULT_INTERVAL_MIN = 60;
    /** 运行记录触发方式 */
    private static final String TRIGGER_SCHEDULED = "SCHEDULED";
    private static final String TRIGGER_MANUAL = "MANUAL";
    /** 运行记录结果 */
    private static final String RUN_SUCCESS = "SUCCESS";
    private static final String RUN_FAILED = "FAILED";
    /** 歌词模式：文字保持不变、AI 仅改编排（预置歌词时，默认） */
    private static final String LYRICS_MODE_ARRANGE = "ARRANGE";
    /** 歌词模式：文字作参考、AI 生成新内容并编排（预置歌词时） */
    private static final String LYRICS_MODE_REWRITE = "REWRITE";

    private final AiMusicAutoGenTaskMapper taskMapper;
    private final AiMusicAutoGenTaskRunMapper runMapper;
    private final MusicGenerationService musicGenerationService;
    private final RagService ragService;
    /** 协议档案服务：任务接口协议「随机」选项从全部协议池随机挑选（与前端任务选项同池） */
    private final MusicProtocolService musicProtocolService;
    private final MusicProperties musicProperties;

    /** 防止上一轮扫描尚未结束时下一轮重复触发 */
    private final AtomicBoolean running = new AtomicBoolean(false);

    /**
     * 任务运行后台执行器：单线程串行执行（AI 创作耗时较长），守护线程（与音乐生成执行器同策略）。
     * 定时触发与「立即运行」都只提交任务并立即返回，不再阻塞调度/请求线程；运行结果写入运行记录。
     */
    private final ExecutorService runExecutor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "music-auto-gen-run");
        thread.setDaemon(true);
        return thread;
    });

    /** 已提交但尚未运行完成的次数（含执行器排队中）：用于最大排队数节流，避免异步提交绕过上限 */
    private final AtomicInteger pendingRuns = new AtomicInteger(0);

    /** 列出当前用户的自动生成任务（按创建时间倒序） */
    public List<MusicAutoGenTaskResponse> list(Long userId) {
        return taskMapper.selectList(new LambdaQueryWrapper<AiMusicAutoGenTask>()
                        .eq(AiMusicAutoGenTask::getUserId, userId)
                        .orderByDesc(AiMusicAutoGenTask::getId))
                .stream().map(this::toResponse).toList();
    }

    @Transactional
    public MusicAutoGenTaskResponse create(Long userId, MusicAutoGenTaskRequest request) {
        validate(request);
        AiMusicAutoGenTask task = new AiMusicAutoGenTask();
        applyRequest(task, request);
        task.setUserId(userId);
        LocalDateTime now = LocalDateTime.now();
        task.setCreateTime(now);
        task.setUpdateTime(now);
        taskMapper.insert(task);
        return toResponse(task);
    }

    @Transactional
    public MusicAutoGenTaskResponse update(Long id, Long userId, MusicAutoGenTaskRequest request) {
        AiMusicAutoGenTask task = requireTask(id, userId);
        validate(request);
        applyRequest(task, request);
        task.setUpdateTime(LocalDateTime.now());
        taskMapper.updateById(task);
        return toResponse(task);
    }

    @Transactional
    public void delete(Long id, Long userId) {
        requireTask(id, userId);
        taskMapper.deleteById(id);
    }

    @Transactional
    public MusicAutoGenTaskResponse toggle(Long id, Long userId, boolean enabled) {
        AiMusicAutoGenTask task = requireTask(id, userId);
        task.setEnabled(enabled ? 1 : 0);
        task.setUpdateTime(LocalDateTime.now());
        taskMapper.updateById(task);
        return toResponse(task);
    }

    /**
     * 立即运行：手动触发一次并立即返回——AI 创作与音乐生成在后台异步执行，
     * 结果在运行记录与音乐列表查看；同时推进 lastRunTime。
     * 用户显式操作，不受最大排队数节流限制。
     */
    public MusicAutoGenTaskResponse runNow(Long id, Long userId) {
        AiMusicAutoGenTask task = requireTask(id, userId);
        submitRun(task, TRIGGER_MANUAL);
        LocalDateTime now = LocalDateTime.now();
        task.setLastRunTime(now);
        task.setUpdateTime(now);
        taskMapper.updateById(task);
        return toResponse(task);
    }

    /**
     * 提交一次任务运行到后台执行器：成功/失败均由此处记录日志（失败原因已写入运行记录），不向调用方抛异常。
     * pendingRuns 配合最大排队数节流：提交时 +1，运行结束（无论成败）后 -1。
     */
    private void submitRun(AiMusicAutoGenTask task, String triggerType) {
        pendingRuns.incrementAndGet();
        try {
            runExecutor.submit(() -> {
                try {
                    triggerGeneration(task, triggerType);
                    log.info("自动生成音乐已触发：任务 [{}] (id={})，用户={}", task.getName(), task.getId(), task.getUserId());
                } catch (RuntimeException e) {
                    // 单个任务失败（AI 创作/参数/协议/服务异常）不影响其它任务
                    log.warn("自动生成音乐触发失败：任务 [{}] (id={})：{}", task.getName(), task.getId(), e.getMessage());
                } finally {
                    pendingRuns.decrementAndGet();
                }
            });
        } catch (RejectedExecutionException e) {
            pendingRuns.decrementAndGet();
            log.warn("自动生成任务提交被拒绝（服务可能正在关闭）：任务 [{}] (id={})", task.getName(), task.getId());
        }
    }

    /** 分页列出某任务的运行记录（校验任务归属；按运行时间倒序） */
    public IPage<MusicAutoGenTaskRunResponse> pageRuns(Long taskId, Long userId, long page, long pageSize) {
        requireTask(taskId, userId);
        return runMapper.selectPage(
                        new Page<>(Math.max(1, page), Math.min(100, Math.max(1, pageSize))),
                        new LambdaQueryWrapper<AiMusicAutoGenTaskRun>()
                                .eq(AiMusicAutoGenTaskRun::getTaskId, taskId)
                                .orderByDesc(AiMusicAutoGenTaskRun::getId))
                .convert(this::toRunResponse);
    }

    /**
     * 定时扫描入口（默认 60 秒一次）：各任务自身的生成间隔（intervalMin）决定其触发频率。
     * 说明：因 scheduler 包目录权限所限，调度入口置于本服务（Spring 对任意 bean 的 @Scheduled 方法均会调度）。
     */
    @Scheduled(fixedDelayString = "${app.ai.music.auto-gen.scan-interval-ms:60000}")
    public void scanDueTasks() {
        if (!running.compareAndSet(false, true)) {
            log.info("音乐自动生成：上一轮扫描尚未结束，跳过本次触发");
            return;
        }
        try {
            triggerDueTasks();
        } catch (RuntimeException e) {
            log.warn("音乐自动生成扫描失败：{}", e.getMessage());
        } finally {
            running.set(false);
        }
    }

    /**
     * 扫描启用的任务，对到期者逐个触发（异步：提交后台执行器后立即返回，AI 创作与生成在后台进行）。
     * 到期判定：从未触发（lastRunTime 为空）或 距上次触发已达 intervalMin 分钟。
     * 提交后即推进 lastRunTime，避免配置有误的任务被高频重复触发。
     */
    public void triggerDueTasks() {
        List<AiMusicAutoGenTask> tasks = taskMapper.selectList(new LambdaQueryWrapper<AiMusicAutoGenTask>()
                .eq(AiMusicAutoGenTask::getEnabled, 1));
        if (tasks.isEmpty()) {
            return;
        }
        int maxQueue = musicProperties.getAutoGenMaxQueue();
        LocalDateTime now = LocalDateTime.now();
        for (AiMusicAutoGenTask task : tasks) {
            if (!isDue(task, now)) {
                continue;
            }
            // 最大排队数节流：「排队中/生成中」记录数加上在途任务运行数达到上限时，
            // 定时任务本轮等待、下次扫描再试（<=0 表示不限制）；在途运行计入 pendingRuns 避免异步提交绕过上限
            if (maxQueue > 0) {
                long pending = musicGenerationService.countPendingGenerations() + pendingRuns.get();
                if (pending >= maxQueue) {
                    log.info("自动生成等待：当前待处理 {} 已达最大排队数 {}，任务 [{}] (id={}) 留待下次扫描",
                            pending, maxQueue, task.getName(), task.getId());
                    break;
                }
            }
            submitRun(task, TRIGGER_SCHEDULED);
            task.setLastRunTime(now);
            task.setUpdateTime(now);
            taskMapper.updateById(task);
        }
    }

    private boolean isDue(AiMusicAutoGenTask task, LocalDateTime now) {
        if (task.getLastRunTime() == null) {
            return true;
        }
        int interval = task.getIntervalMin() == null ? DEFAULT_INTERVAL_MIN : task.getIntervalMin();
        return !now.isBefore(task.getLastRunTime().plusMinutes(interval));
    }

    /**
     * 触发单个任务并写入运行记录：先由 AI 据选择参数一键生成（创作名称/风格描述/歌词/推荐时长），
     * 再传给音乐生成。时长优先用任务配置值，否则用 AI 推荐；每次随机种子保证结果多样。
     * 无论成功与否都写入一条运行记录（快照本次全部参数与结果）；失败时重新抛出异常，
     * 由调用方（submitRun）记录日志——失败原因已写入运行记录，可在管理端查看。
     */
    private void triggerGeneration(AiMusicAutoGenTask task, String triggerType) {
        AiMusicAutoGenTaskRun run = new AiMusicAutoGenTaskRun();
        run.setTaskId(task.getId());
        run.setUserId(task.getUserId());
        run.setTriggerType(triggerType);
        run.setCreateTime(LocalDateTime.now());
        // 任务参数快照（不受任务后续编辑影响）
        run.setInstrument(task.getInstrument());
        run.setPrompt(task.getPrompt());
        run.setChatModelId(task.getChatModelId());
        run.setDurationSec(task.getDurationSec());
        run.setLanguage(task.getLanguage());
        try {
            // 「随机」/多选选项解析：__random__ 哨兵从选项池随机挑一个；多选（「、」连接）从所选选项随机挑一个
            String theme = MusicCreativeOptions.resolveOne(task.getTheme(), MusicCreativeOptions.THEMES);
            String mood = MusicCreativeOptions.resolveOne(task.getMood(), MusicCreativeOptions.MOODS);
            String style = MusicCreativeOptions.resolveOne(task.getStyle(), MusicCreativeOptions.STYLES);
            run.setTheme(theme);
            run.setMood(mood);
            run.setStyle(style);
            // 接口协议解析：__random__ 从全部协议随机挑一个（与前端任务选项同池）；多选（协议 ID「、」连接）
            // 从所选随机挑一个；单值即该值；空=默认协议（null）。运行记录快照解析后的确切协议 ID
            Long protocolId = resolveProtocol(task.getProtocolId());
            run.setProtocolId(protocolId);
            // 预置歌词处理模式（仅填写了预置歌词时生效）：ARRANGE=文字保持不变、AI 仅改编排；
            // REWRITE=文字作参考、AI 生成新内容；留空由 AI 自由创作
            boolean presetLyrics = StringUtils.hasText(task.getLyrics());
            boolean lyricsRewrite = presetLyrics && LYRICS_MODE_REWRITE.equals(task.getLyricsMode());
            // 歌曲信息（名称/风格描述/推荐时长/歌词）一次性由 AI 生成；AI 创作不以任务名称作歌曲名称参考
            // （任务名仅作列表标签，误传会把歌曲名称带偏）；预置歌词 REWRITE 模式作为歌词创作参考
            // （与生成表单「一键生成」同口径），ARRANGE 模式仅作名称/描述/时长参考（不输出歌词字段，
            // 歌词走下方单独的编排调用）
            MusicAssistAllResponse assist = ragService.generateMusicAssistAll(
                    null, theme, mood, task.getInstrument(),
                    style, task.getPrompt(), task.getLyrics(), task.getChatModelId(), !presetLyrics || lyricsRewrite);
            // 歌曲标题：任务填写了标题则以填写的为准（不再用 AI 创作名称）；留空才用 AI 创作名称
            String songName = StringUtils.hasText(task.getTitle()) ? task.getTitle() : assist.getName();
            // 歌词：预置歌词 + ARRANGE 模式 → 编排调用（文字不变，仅改编排，与生成表单「AI 生成歌词」
            // 严格模式同口径）；预置歌词 + REWRITE 模式 → assistAll 据参考创作的新内容；无歌词 → AI 自由创作
            String lyrics = (presetLyrics && !lyricsRewrite)
                    ? ragService.generateMusicAssistText("lyrics", songName, style,
                            StringUtils.hasText(assist.getDescription()) ? assist.getDescription() : task.getPrompt(),
                            task.getLyrics(), task.getChatModelId())
                    : assist.getLyrics();
            run.setAiName(assist.getName());
            run.setAiDescription(assist.getDescription());
            run.setAiLyrics(lyrics);
            run.setAiDurationSec(assist.getDurationSec());
            int seed = ThreadLocalRandom.current().nextInt(0, 2147483647);
            run.setSeed(seed);
            MusicGenerateRequest request = new MusicGenerateRequest();
            request.setName(songName);
            request.setStyle(style);
            // 主题/情绪/风格继承任务选择（「随机」/多选已解析为实际值），随生成记录保存
            request.setTheme(theme);
            request.setMood(mood);
            // 风格描述：优先用 AI 创作结果，AI 未返回时回退任务的补充描述
            request.setPrompt(StringUtils.hasText(assist.getDescription()) ? assist.getDescription() : task.getPrompt());
            request.setLyrics(lyrics);
            request.setDurationSec(task.getDurationSec() != null ? task.getDurationSec() : assist.getDurationSec());
            request.setLanguage(task.getLanguage());
            request.setProtocolId(protocolId);
            request.setSeed(seed);
            MusicGenerationResponse generation = musicGenerationService.generate(
                    task.getUserId(), request, MusicGenerationService.SOURCE_TASK);
            run.setGenerationId(generation == null ? null : generation.getId());
            run.setStatus(RUN_SUCCESS);
        } catch (RuntimeException e) {
            run.setStatus(RUN_FAILED);
            run.setErrorMessage(truncate(e.getMessage(), 1024));
            throw e;
        } finally {
            runMapper.insert(run);
        }
    }

    private void validate(MusicAutoGenTaskRequest request) {
        if (request == null) {
            throw new BizException("请提供自动生成任务参数");
        }
        // 与 AI 一键生成校验一致：主题/情绪/风格/乐器/风格描述至少其一
        if (!StringUtils.hasText(request.getTheme()) && !StringUtils.hasText(request.getMood())
                && !StringUtils.hasText(request.getStyle()) && !StringUtils.hasText(request.getInstrument())
                && !StringUtils.hasText(request.getPrompt())) {
            throw new BizException("请选择主题/情绪/乐器/风格或输入风格描述");
        }
        String prompt = request.getPrompt() == null ? "" : request.getPrompt().trim();
        if (prompt.codePointCount(0, prompt.length()) > MAX_PROMPT_LENGTH) {
            throw new BizException("音乐风格描述不能超过 " + MAX_PROMPT_LENGTH + " 个字符");
        }
        String name = request.getName() == null ? "" : request.getName().trim();
        if (name.length() > MAX_NAME_LENGTH) {
            throw new BizException("任务名称不能超过 " + MAX_NAME_LENGTH + " 个字符");
        }
        String lyricsMode = request.getLyricsMode() == null ? "" : request.getLyricsMode().trim();
        if (!lyricsMode.isEmpty() && !LYRICS_MODE_ARRANGE.equals(lyricsMode) && !LYRICS_MODE_REWRITE.equals(lyricsMode)) {
            throw new BizException("歌词模式不合法");
        }
        int interval = request.getIntervalMin() == null ? 0 : request.getIntervalMin();
        if (interval < MIN_INTERVAL_MIN || interval > MAX_INTERVAL_MIN) {
            throw new BizException("生成间隔必须在 " + MIN_INTERVAL_MIN + " 分钟到 " + MAX_INTERVAL_MIN + " 分钟（1 周）之间");
        }
    }

    private void applyRequest(AiMusicAutoGenTask task, MusicAutoGenTaskRequest request) {
        task.setName(request.getName() == null ? "" : request.getName().trim());
        task.setTitle(trimToNull(request.getTitle()));
        task.setChatModelId(request.getChatModelId());
        task.setTheme(trimToNull(request.getTheme()));
        task.setMood(trimToNull(request.getMood()));
        task.setStyle(request.getStyle() == null ? "" : request.getStyle().trim());
        task.setInstrument(trimToNull(request.getInstrument()));
        task.setPrompt(trimToNull(request.getPrompt()));
        task.setLyrics(trimToNull(request.getLyrics()));
        task.setLyricsMode(normalizeLyricsMode(request.getLyricsMode()));
        task.setDurationSec(request.getDurationSec());
        task.setLanguage(request.getLanguage());
        task.setProtocolId(request.getProtocolId());
        task.setEnabled(request.getEnabled() == null || request.getEnabled() ? 1 : 0);
        task.setIntervalMin(request.getIntervalMin() == null ? DEFAULT_INTERVAL_MIN : request.getIntervalMin());
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * 解析接口协议：__random__ 从全部协议档案随机挑一个（与前端任务选项同池）；
     * 多选值（协议 ID「、」连接）从所选随机挑一个（非数值 ID 跳过）；单值即该值；
     * 空返回 null（用默认协议）。
     */
    private Long resolveProtocol(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        List<Long> candidates;
        if (MusicCreativeOptions.RANDOM.equals(trimmed)) {
            candidates = musicProtocolService.listAll().stream().map(MusicProtocolResponse::getId).toList();
        } else {
            candidates = new ArrayList<>();
            for (String part : trimmed.split("、")) {
                String item = part.trim();
                if (item.isEmpty()) continue;
                try {
                    candidates.add(Long.parseLong(item));
                } catch (NumberFormatException ignored) {
                    // 非数值 ID 跳过（脏数据），不影响其余所选
                }
            }
        }
        if (candidates.isEmpty()) {
            return null;
        }
        return candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
    }

    /** 歌词模式归一化：空/未知值回退 ARRANGE（文字保持不变、AI 仅改编排） */
    private static String normalizeLyricsMode(String value) {
        String mode = value == null ? "" : value.trim().toUpperCase();
        return LYRICS_MODE_REWRITE.equals(mode) ? LYRICS_MODE_REWRITE : LYRICS_MODE_ARRANGE;
    }

    private AiMusicAutoGenTask requireTask(Long id, Long userId) {
        AiMusicAutoGenTask task = taskMapper.selectById(id);
        if (task == null) {
            throw new BizException("自动生成任务不存在：" + id);
        }
        if (!task.getUserId().equals(userId)) {
            throw new BizException("没有权限操作该自动生成任务");
        }
        return task;
    }

    private MusicAutoGenTaskResponse toResponse(AiMusicAutoGenTask task) {
        MusicAutoGenTaskResponse response = new MusicAutoGenTaskResponse();
        response.setId(task.getId());
        response.setName(task.getName());
        response.setTitle(task.getTitle());
        response.setChatModelId(task.getChatModelId());
        response.setTheme(task.getTheme());
        response.setMood(task.getMood());
        response.setStyle(task.getStyle());
        response.setInstrument(task.getInstrument());
        response.setPrompt(task.getPrompt());
        response.setLyrics(task.getLyrics());
        response.setLyricsMode(normalizeLyricsMode(task.getLyricsMode()));
        response.setDurationSec(task.getDurationSec());
        response.setLanguage(task.getLanguage());
        response.setProtocolId(task.getProtocolId());
        response.setEnabled(task.getEnabled() != null && task.getEnabled() == 1);
        response.setIntervalMin(task.getIntervalMin());
        response.setLastRunTime(task.getLastRunTime());
        int interval = task.getIntervalMin() == null ? DEFAULT_INTERVAL_MIN : task.getIntervalMin();
        response.setNextRunTime(task.getLastRunTime() == null ? null : task.getLastRunTime().plusMinutes(interval));
        response.setCreateTime(task.getCreateTime());
        response.setUpdateTime(task.getUpdateTime());
        return response;
    }

    private MusicAutoGenTaskRunResponse toRunResponse(AiMusicAutoGenTaskRun run) {
        MusicAutoGenTaskRunResponse response = new MusicAutoGenTaskRunResponse();
        response.setId(run.getId());
        response.setTaskId(run.getTaskId());
        response.setTriggerType(run.getTriggerType());
        response.setStatus(run.getStatus());
        response.setTheme(run.getTheme());
        response.setMood(run.getMood());
        response.setStyle(run.getStyle());
        response.setInstrument(run.getInstrument());
        response.setPrompt(run.getPrompt());
        response.setChatModelId(run.getChatModelId());
        response.setDurationSec(run.getDurationSec());
        response.setLanguage(run.getLanguage());
        response.setProtocolId(run.getProtocolId());
        response.setAiName(run.getAiName());
        response.setAiDescription(run.getAiDescription());
        response.setAiLyrics(run.getAiLyrics());
        response.setAiDurationSec(run.getAiDurationSec());
        response.setSeed(run.getSeed());
        response.setGenerationId(run.getGenerationId());
        response.setErrorMessage(run.getErrorMessage());
        response.setCreateTime(run.getCreateTime());
        return response;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
