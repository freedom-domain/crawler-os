package com.collect.ai.rag.service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 歌词时长区间估算：估算完整演唱歌词所需的时长下限与自然时长上限，
 * 用于生成时的时长校验与 AI 推荐时长的区间钳制。
 *
 * 为什么需要上下限两个方向：
 * - 时长短于歌词所需 → 歌词被压缩/截断，歌曲不完整（下限保证完整性）；
 * - 时长长于歌词所需 → 模型用重复段落/循环填充多余时间，歌曲内容重复（上限抑制填充）。
 *
 * 估算口径（保守）：
 * - 剥离段落标记（[前奏]、[副歌] 等方括号标记）与空白后按字符计数；
 * - 下限（完整演唱）：每秒 2.0 字 + 每个段落标记 8 秒编曲开销；
 * - 自然时长（常规整曲口径）：每秒 1.0 字 + 每个段落标记 6 秒编曲开销；
 * - 上限均不超过生成表单时长上限 600 秒。
 */
final class MusicDurationEstimator {

    /** 完整性下限的每秒字符数（保守取值：常规抒情歌曲实测约 1 字/秒，2.0 字/秒为不压缩歌词的下限口径） */
    private static final double FLOOR_CHARS_PER_SEC = 2.0;
    /** 完整性下限的每段落标记编曲开销秒数 */
    private static final int FLOOR_SECTION_OVERHEAD_SEC = 8;
    /** 自然时长的每秒字符数（常规整曲实测口径约 1 字/秒） */
    private static final double NATURAL_CHARS_PER_SEC = 1.0;
    /** 自然时长的每段落标记编曲开销秒数 */
    private static final int NATURAL_SECTION_OVERHEAD_SEC = 6;
    /** 时长上限（秒），与 MusicGenerationService.MAX_DURATION_SEC 保持一致 */
    private static final int MAX_DURATION_SEC = 600;

    private static final Pattern SECTION_MARKER = Pattern.compile("\\[[^\\]]*\\]");
    private static final Pattern WHITESPACE = Pattern.compile("\\s");

    private MusicDurationEstimator() {
    }

    /** 歌词解析结果：字符数（不含标记与空白）与段落标记数 */
    private record LyricsStats(int chars, int sections) {
    }

    private static LyricsStats parse(String lyrics) {
        if (lyrics == null || lyrics.isBlank()) return new LyricsStats(0, 0);
        int sections = 0;
        StringBuilder text = new StringBuilder(lyrics.length());
        Matcher marker = SECTION_MARKER.matcher(lyrics);
        int last = 0;
        while (marker.find()) {
            sections++;
            text.append(lyrics, last, marker.start());
            last = marker.end();
        }
        text.append(lyrics, last, lyrics.length());
        String cleaned = WHITESPACE.matcher(text).replaceAll("");
        return new LyricsStats(cleaned.codePointCount(0, cleaned.length()), sections);
    }

    /**
     * 估算完整生成歌词所需的最小时长（秒）；纯音乐（无歌词文本）无完整性约束，
     * 仅按段落标记计入少量编曲开销（无标记时为 0）。
     */
    static int estimateMinSec(String lyrics) {
        LyricsStats stats = parse(lyrics);
        if (stats.chars() == 0) {
            return Math.min(stats.sections() * FLOOR_SECTION_OVERHEAD_SEC, MAX_DURATION_SEC);
        }
        int estimated = (int) Math.ceil(stats.chars() / FLOOR_CHARS_PER_SEC)
                + stats.sections() * FLOOR_SECTION_OVERHEAD_SEC;
        return Math.min(estimated, MAX_DURATION_SEC);
    }

    /**
     * 估算与歌词匹配的自然时长（秒，常规整曲口径）：推荐时长不应明显超过该值，
     * 否则模型会用重复/循环填充多余时间。纯音乐且无标记时返回 0。
     */
    static int estimateNaturalSec(String lyrics) {
        LyricsStats stats = parse(lyrics);
        if (stats.chars() == 0) {
            return Math.min(stats.sections() * NATURAL_SECTION_OVERHEAD_SEC, MAX_DURATION_SEC);
        }
        int estimated = (int) Math.ceil(stats.chars() / NATURAL_CHARS_PER_SEC)
                + stats.sections() * NATURAL_SECTION_OVERHEAD_SEC;
        return Math.min(estimated, MAX_DURATION_SEC);
    }

    /**
     * 推荐时长区间钳制：不低于歌词完整性下限（防截断），不高于歌词自然时长上限（防重复填充），
     * 上限不低于下限；钳制到 [1, 600]。纯音乐（无歌词且无标记）无区间约束，仅钳制到时长范围。
     * 输入为 null 时原样返回 null。
     */
    static Integer clampToLyricsRange(Integer seconds, String lyrics) {
        if (seconds == null) return null;
        LyricsStats stats = parse(lyrics);
        if (stats.chars() == 0 && stats.sections() == 0) {
            return Math.min(Math.max(seconds, 1), MAX_DURATION_SEC);
        }
        int floor = Math.max(estimateMinSec(lyrics), 1);
        int upper = Math.max(Math.max(estimateNaturalSec(lyrics), floor), 1);
        return Math.min(Math.max(seconds, floor), upper);
    }
}