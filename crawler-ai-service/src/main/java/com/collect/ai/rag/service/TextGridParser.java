package com.collect.ai.rag.service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Praat TextGrid 解析（STARS 歌声对齐输出）：提取 words 层的字级时间区间，
 * 供 {@link LyricsTimelineMatcher#buildFromAlignedWords} 构建歌词时间轴。
 *
 * <p>STARS 推理经 Python textgrid 库（TextGrid-1.6.1）写出，为 Praat 长格式（long form）：
 * 区间标记字段为 {@code text = "…"}（本解析器同时兼容标准 Praat 的 {@code mark = "…"}）；
 * 库会为无区间的空隙补空标记区间（null mark），解析时跳过。只解析长格式（写出方只产生长格式）。</p>
 *
 * <p>纯函数式逻辑，不依赖 Spring/HTTP，便于单元测试。</p>
 */
final class TextGridParser {

    /** 解析结果：TextGrid 总时长（xmax，秒）+ words 层字级时间区间（按时间序） */
    record ParsedTextGrid(double xmax, List<LyricsTimelineMatcher.Word> words) {
    }

    private static final Pattern NAME_RE = Pattern.compile("^name\\s*=\\s*\"(.*)\"\\s*$");
    private static final Pattern CLASS_RE = Pattern.compile("^class\\s*=\\s*\"(.*)\"\\s*$");
    private static final Pattern X_VALUE_RE = Pattern.compile("^(xmin|xmax)\\s*=\\s*(.+?)\\s*$");
    private static final Pattern MARK_RE = Pattern.compile("^(?:text|mark)\\s*=\\s*\"(.*)\"\\s*$");
    private static final Pattern ITEM_RE = Pattern.compile("^item\\s*\\[\\d+\\]:");
    /** 区间条目起始（intervals [j]:）：区分层字段与区间字段；「intervals: size = N」不匹配、被忽略 */
    private static final Pattern INTERVAL_ITEM_RE = Pattern.compile("^intervals\\s*\\[\\d+\\]:");

    private TextGridParser() {
    }

    /**
     * 解析 TextGrid 文本：返回总时长与 words 层（IntervalTier 且 name="words"）的字级区间。
     * 无 words 层或层内无有效区间时 words 为空（由调用方判断并对用户给出明确错误）。
     */
    static ParsedTextGrid parse(String content) {
        double xmax = 0;
        List<LyricsTimelineMatcher.Word> words = new ArrayList<>();
        boolean seenItem = false;
        boolean inInterval = false;
        String tierClass = "";
        String tierName = "";
        Double pendingXmin = null;
        Double pendingXmax = null;
        for (String rawLine : content.split("\\R")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (ITEM_RE.matcher(line).find()) {
                seenItem = true;
                continue;
            }
            if (INTERVAL_ITEM_RE.matcher(line).find()) {
                inInterval = true;
                pendingXmin = null;
                pendingXmax = null;
                continue;
            }
            Matcher classMatcher = CLASS_RE.matcher(line);
            if (classMatcher.matches()) {
                tierClass = classMatcher.group(1);
                continue;
            }
            Matcher nameMatcher = NAME_RE.matcher(line);
            if (nameMatcher.matches()) {
                tierName = nameMatcher.group(1);
                continue;
            }
            boolean inWordsTier = "IntervalTier".equals(tierClass) && "words".equals(tierName);
            Matcher markMatcher = MARK_RE.matcher(line);
            if (markMatcher.matches()) {
                String mark = markMatcher.group(1).trim();
                if (inWordsTier && inInterval && pendingXmin != null && pendingXmax != null
                        && !mark.isEmpty() && pendingXmax > pendingXmin) {
                    words.add(new LyricsTimelineMatcher.Word(mark, pendingXmin, pendingXmax));
                }
                pendingXmin = null;
                pendingXmax = null;
                inInterval = false;
                continue;
            }
            Matcher xMatcher = X_VALUE_RE.matcher(line);
            if (xMatcher.matches()) {
                double value;
                try {
                    value = Double.parseDouble(xMatcher.group(2));
                } catch (NumberFormatException e) {
                    continue;
                }
                if ("xmax".equals(xMatcher.group(1))) {
                    // 顶层 xmax 在首个 item 之前出现；层内/区间内 xmax 不覆盖全局值
                    if (!seenItem && xmax == 0) {
                        xmax = value;
                    } else if (inInterval && inWordsTier && pendingXmax == null) {
                        pendingXmax = value;
                    }
                } else if (inInterval && inWordsTier && pendingXmin == null) {
                    pendingXmin = value;
                }
            }
        }
        return new ParsedTextGrid(xmax, List.copyOf(words));
    }
}