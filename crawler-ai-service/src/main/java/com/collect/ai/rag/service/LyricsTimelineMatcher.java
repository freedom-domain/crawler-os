package com.collect.ai.rag.service;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 歌词时间轴匹配：把已知歌词与音乐生成音频的转写结果（whisperX 时间戳）对齐，产出行级时间轴。
 * whisperX 服务只做转写（不支持传入歌词强制对齐），识别文本与歌词可能存在出入
 * （演唱咬字、背景音、漏识别、繁简混排等），匹配采用「转写段 → 连续歌词行组」的包含度贪心：
 * <ul>
 *   <li>分词：CJK 逐字成 token（繁体归一为简体），拉丁字母/数字连续串成词 token，其余忽略，统一小写；</li>
 *   <li>段→行组：一个转写段往往覆盖多行歌词（VAD 段远长于单行），从当前歌词指针起按
 *       「匹配 token 数（LCS）」择优取连续行 run，受最小匹配 token 数与段内包含度约束；两指针只前进；</li>
 *   <li>行时间：段时间区间按行字符权重分配到组内各行；段带词级信息时在词序列中按序定位 token
 *       精化行边界，并把命中词附到行上；</li>
 *   <li>未匹配行（含 [主歌] 标记、（舞台提示））：在相邻锚点行之间按字符权重插值，保证时间轴连续单调。</li>
 * </ul>
 * 本类为纯函数式逻辑，不依赖 Spring/HTTP，便于单元测试。
 */
final class LyricsTimelineMatcher {

    /** 单个转写段最多覆盖的连续歌词行数（run 上限） */
    private static final int MAX_RUN_LINES = 14;
    /** 尝试 run 起点的歌词行前瞻数：指针可能停在无人声的前奏/舞台提示行上 */
    private static final int RUN_START_LOOKAHEAD = 4;
    /** run token 数相对段 token 数的上限（漏识别收缩/乱码膨胀的容忍） */
    private static final double RUN_TOLERANCE = 1.6;
    /** 候选 run 的最小匹配 token 数（避免短行误配） */
    private static final int MIN_MATCHED_TOKENS = 6;
    /** 匹配 token 在 run 中的包含度（LCS/run 长度）下限：过低说明 run 中大量内容不在段内 */
    private static final double CONTAINMENT_GATE = 0.35;
    /** 段落标记/舞台提示行（[主歌]、[副歌 Chorus（升调）]、（战鼓渐起）等）：不参与匹配，按间隔插值 */
    private static final Pattern SECTION_RE = Pattern.compile("^\\[[^\\]]*\\]$|^[（(][^）)]*[）)]$");
    /** 行首 LRC 时间戳（与前端解析口径一致）：[mm:ss]、[mm:ss.xx]、[mm:ss:xx] */
    private static final Pattern LRC_TAG_RE = Pattern.compile("^\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]\\s*");
    /** 元数据标签（[ar:xxx] 等）：不作为歌词行 */
    private static final Pattern META_TAG_RE = Pattern.compile("^\\[(ar|ti|al|by|re|ve|offset|length):[^\\]]*\\]$", Pattern.CASE_INSENSITIVE);

    /** 繁→简字符映射（资源 whisperx-t2s.txt，opencc 数据生成）：whisper 中文转写常输出繁体，与简体歌词逐字比对会失配 */
    private static final Map<Character, Character> TRAD_TO_SIMP = loadTradToSimp();

    /** 转写词（含时间戳） */
    record Word(String text, double start, double end) {
    }

    /** 转写段：文本 + 词级时间戳（无词级信息时 words 为空，退化用段级时间） */
    record Segment(double start, double end, String text, List<Word> words) {
    }

    /** 归一化转写结果 */
    record Transcript(String language, Double duration, List<Segment> segments) {
    }

    /** 时间轴词 */
    record TimelineWord(String text, double start, double end) {
    }

    /**
     * 时间轴行：text/section/matched/start/end/words。
     * matched=true 表示该行时间来自匹配到的转写段（真实演唱时刻）；false 表示按字符权重插值。
     * words 为该行命中的词级时间戳（无词级信息时为空）。
     */
    record TimelineLine(String text, boolean section, boolean matched, double start, double end, List<TimelineWord> words) {
    }

    /** 对齐结果：语言、总时长（秒）、行级时间轴 */
    record Timeline(String language, double duration, List<TimelineLine> lines) {
    }

    private LyricsTimelineMatcher() {
    }

    /** 歌词行（解析后）：文本 + 是否段落标记 + 分词 */
    record LyricLine(String text, boolean section, List<String> tokens) {
    }

    /**
     * 把歌词与转写结果对齐为行级时间轴。
     *
     * @param lyrics      歌词原文（可含 LRC 时间戳/段落标记；空或空白返回空时间轴）
     * @param transcript  转写结果（段/词时间戳）
     * @param fallbackDuration 转写未给出时长时使用的兜底时长（记录时长，秒）
     */
    static Timeline match(String lyrics, Transcript transcript, double fallbackDuration) {
        List<LyricLine> lyricLines = parseLyricLines(lyrics);
        double duration = transcript.duration() != null && transcript.duration() > 0
                ? transcript.duration() : Math.max(fallbackDuration, 0);
        if (lyricLines.isEmpty()) {
            return new Timeline(transcript.language() == null ? "" : transcript.language(), duration, List.of());
        }
        List<Segment> segments = transcript.segments() == null ? List.of() : transcript.segments();
        int count = lyricLines.size();
        Double[] lineStart = new Double[count];
        Double[] lineEnd = new Double[count];
        List<List<TimelineWord>> lineWords = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            lineWords.add(List.of());
        }

        // 阶段一：段 → 歌词行组的包含度分配（一段可覆盖多行；两指针只前进）
        List<int[]> groups = new ArrayList<>();
        int lyricPointer = 0;
        for (int segIndex = 0; segIndex < segments.size() && lyricPointer < count; segIndex++) {
            List<String> segTokens = tokenize(segments.get(segIndex).text());
            if (segTokens.isEmpty()) {
                continue;
            }
            // 前瞻窗口内尝试 run 起点：指针可能停在无人声的前奏/舞台提示行上，最佳 run 可能从后几行开始
            int bestFirst = -1;
            int bestLast = -1;
            int bestLcs = 0;
            int startLimit = Math.min(lyricPointer + RUN_START_LOOKAHEAD, count - 1);
            for (int start = lyricPointer; start <= startLimit; start++) {
                int first = start;
                while (first <= startLimit
                        && (lyricLines.get(first).section() || lyricLines.get(first).tokens().isEmpty())) {
                    first++;
                }
                if (first > startLimit) {
                    break;
                }
                List<String> runTokens = new ArrayList<>();
                for (int j = first; j < count && j < first + MAX_RUN_LINES; j++) {
                    LyricLine line = lyricLines.get(j);
                    if (line.section() || line.tokens().isEmpty()) {
                        continue;
                    }
                    runTokens.addAll(line.tokens());
                    if (runTokens.size() > segTokens.size() * RUN_TOLERANCE) {
                        break;
                    }
                    int lcs = lcsLength(runTokens, segTokens);
                    if (lcs < MIN_MATCHED_TOKENS) {
                        continue;
                    }
                    if ((double) lcs / runTokens.size() < CONTAINMENT_GATE) {
                        continue;
                    }
                    if (lcs > bestLcs) {
                        bestLcs = lcs;
                        bestFirst = first;
                        bestLast = j;
                    }
                }
            }
            if (bestFirst >= 0) {
                groups.add(new int[]{segIndex, bestFirst, bestLast});
                lyricPointer = bestLast + 1;
            }
            // 段未匹配到任何 run：跳过该段（歌词指针不动，后续段仍可能匹配）
        }

        // 阶段二：组内行时间分配——段时间区间按字符权重分配；词级信息精化行边界并附命中词
        for (int[] group : groups) {
            Segment segment = segments.get(group[0]);
            double start = clamp(segment.start(), duration);
            double end = clamp(Math.max(segment.end(), start), duration);
            allocate(lyricLines, lineStart, lineEnd, group[1], group[2] + 1, start, end);
            refineGroupWords(lyricLines, lineStart, lineEnd, lineWords, segment, group[1], group[2], duration);
        }

        // 单调性保障：词级精化极端情况下可能倒置行序，确保 start 不降、end 不早于 start
        boolean hasPrev = false;
        double prevStart = 0;
        for (int i = 0; i < count; i++) {
            if (lineStart[i] == null) {
                continue;
            }
            if (hasPrev && lineStart[i] < prevStart) {
                lineStart[i] = prevStart;
            }
            if (lineEnd[i] != null && lineEnd[i] < lineStart[i]) {
                lineEnd[i] = lineStart[i];
            }
            prevStart = lineStart[i];
            hasPrev = true;
        }

        // 插值前捕获匹配标记（插值会给未分配行补 lineStart）
        boolean[] matchedFlags = new boolean[count];
        for (int i = 0; i < count; i++) {
            matchedFlags[i] = lineStart[i] != null;
        }

        // 阶段三：未分配行插值（首组之前/组之间/末组之后按字符权重）
        interpolate(lineStart, lineEnd, lyricLines, duration);

        List<TimelineLine> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            LyricLine line = lyricLines.get(i);
            double start = lineStart[i] == null ? 0 : lineStart[i];
            double end = lineEnd[i] == null ? start : lineEnd[i];
            result.add(new TimelineLine(line.text(), line.section(), matchedFlags[i],
                    round(start), round(Math.max(end, start)), lineWords.get(i)));
        }
        return new Timeline(transcript.language() == null ? "" : transcript.language(), round(duration), result);
    }

    /**
     * 由已知字级时间戳构建行级时间轴（STARS 强制对齐路径）：对齐词与歌词同源
     * （与 {@link LyricsPhonemizer} 同一分词口径：仅单字 CJK 参与对齐、按歌词顺序），
     * 逐行按可对齐字数直接消费对应时间戳，无需转写匹配；
     * 命中行取首/末字时间并附字级词，未命中行（段落标记/舞台提示/无中文字的行）按字符权重插值，
     * 保证时间轴连续单调。
     *
     * @param lyrics           歌词原文（可含 LRC 时间戳/段落标记；空或空白返回空时间轴）
     * @param alignedWords     字级对齐结果（按歌词顺序；可为空，全空时整段按权重分配）
     * @param fallbackDuration 总时长（秒；STARS 路径传 TextGrid 时长，无则传记录时长）
     */
    static Timeline buildFromAlignedWords(String lyrics, List<Word> alignedWords, double fallbackDuration) {
        List<LyricLine> lyricLines = parseLyricLines(lyrics);
        double duration = Math.max(fallbackDuration, 0);
        if (lyricLines.isEmpty()) {
            return new Timeline("zh", round(duration), List.of());
        }
        int count = lyricLines.size();
        Double[] lineStart = new Double[count];
        Double[] lineEnd = new Double[count];
        List<List<TimelineWord>> lineWords = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            lineWords.add(List.of());
        }
        List<Word> words = alignedWords == null ? List.of() : alignedWords;
        int wordPtr = 0;
        for (int i = 0; i < count; i++) {
            LyricLine line = lyricLines.get(i);
            if (line.section()) {
                continue;
            }
            Double first = null;
            double last = 0;
            List<TimelineWord> hit = new ArrayList<>();
            for (String token : line.tokens()) {
                // 仅单字 CJK token 参与对齐（与 LyricsPhonemizer 音素化口径一致；拉丁词无对齐时间）
                if (token.length() != 1 || !isCjk(token.charAt(0))) {
                    continue;
                }
                if (wordPtr >= words.size()) {
                    break;
                }
                Word word = words.get(wordPtr++);
                hit.add(new TimelineWord(word.text(), round(word.start()), round(word.end())));
                if (first == null) {
                    first = word.start();
                }
                last = word.end();
            }
            if (first != null) {
                lineStart[i] = clamp(first, duration);
                lineEnd[i] = clamp(Math.max(last, first), duration);
                lineWords.set(i, hit);
            }
        }

        // 单调性保障：start 不降、end 不早于 start（与 match 一致）
        boolean hasPrev = false;
        double prevStart = 0;
        for (int i = 0; i < count; i++) {
            if (lineStart[i] == null) {
                continue;
            }
            if (hasPrev && lineStart[i] < prevStart) {
                lineStart[i] = prevStart;
            }
            if (lineEnd[i] != null && lineEnd[i] < lineStart[i]) {
                lineEnd[i] = lineStart[i];
            }
            prevStart = lineStart[i];
            hasPrev = true;
        }

        // 插值前捕获匹配标记（插值会给未分配行补 lineStart）
        boolean[] matchedFlags = new boolean[count];
        for (int i = 0; i < count; i++) {
            matchedFlags[i] = lineStart[i] != null;
        }

        // 未分配行插值（与 match 一致）
        interpolate(lineStart, lineEnd, lyricLines, duration);

        List<TimelineLine> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            LyricLine line = lyricLines.get(i);
            double start = lineStart[i] == null ? 0 : lineStart[i];
            double end = lineEnd[i] == null ? start : lineEnd[i];
            result.add(new TimelineLine(line.text(), line.section(), matchedFlags[i],
                    round(start), round(Math.max(end, start)), lineWords.get(i)));
        }
        return new Timeline("zh", round(duration), result);
    }

    /** 解析歌词为行：去空行、剥离行首 LRC 时间戳、识别段落标记/舞台提示、跳过元数据标签；并分词 */
    static List<LyricLine> parseLyricLines(String lyrics) {
        List<LyricLine> lines = new ArrayList<>();
        if (lyrics == null || lyrics.isBlank()) {
            return lines;
        }
        for (String rawLine : lyrics.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            // 剥离行首连续 LRC 时间戳
            for (;;) {
                Matcher matcher = LRC_TAG_RE.matcher(line);
                if (!matcher.find()) {
                    break;
                }
                line = line.substring(matcher.end()).trim();
            }
            if (line.isEmpty() || META_TAG_RE.matcher(line).matches()) {
                continue;
            }
            boolean section = SECTION_RE.matcher(line).matches();
            lines.add(new LyricLine(line, section, section ? List.of() : tokenize(line)));
        }
        return lines;
    }

    /** 分词：CJK 逐字（繁体归一为简体）、拉丁字母/数字连续串为词、其余忽略；统一小写 */
    static List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        if (text == null) {
            return tokens;
        }
        StringBuilder latin = new StringBuilder();
        for (int i = 0; i < text.length(); ) {
            int codePoint = text.codePointAt(i);
            int charCount = Character.charCount(codePoint);
            if (isCjk(codePoint)) {
                flushLatin(tokens, latin);
                if (codePoint <= 0xFFFF) {
                    Character simplified = TRAD_TO_SIMP.get((char) codePoint);
                    tokens.add(simplified != null ? simplified.toString() : String.valueOf((char) codePoint));
                } else {
                    tokens.add(new String(Character.toChars(codePoint)));
                }
            } else if (Character.isLetterOrDigit(codePoint)) {
                // 注意 appendCodePoint：StringBuilder.append(int) 会追加码点数值而非字符
                latin.appendCodePoint(Character.toLowerCase(codePoint));
            } else {
                flushLatin(tokens, latin);
            }
            i += charCount;
        }
        flushLatin(tokens, latin);
        return tokens;
    }

    private static void flushLatin(List<String> tokens, StringBuilder latin) {
        if (latin.length() > 0) {
            tokens.add(latin.toString());
            latin.setLength(0);
        }
    }

    /** CJK 统一表意文字（基本区 + 扩展 A）：逐字成 token */
    static boolean isCjk(int codePoint) {
        return (codePoint >= 0x4E00 && codePoint <= 0x9FFF)
                || (codePoint >= 0x3400 && codePoint <= 0x4DBF);
    }

    /** 归一化 LCS 相似度：2*LCS/(|a|+|b|) */
    static double similarity(List<String> a, List<String> b) {
        if (a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        return 2.0 * lcsLength(a, b) / (a.size() + b.size());
    }

    /** 两个 token 序列的最长公共子序列长度 */
    static int lcsLength(List<String> a, List<String> b) {
        if (a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        int[] previous = new int[b.size() + 1];
        int[] current = new int[b.size() + 1];
        for (int i = 1; i <= a.size(); i++) {
            for (int j = 1; j <= b.size(); j++) {
                if (a.get(i - 1).equals(b.get(j - 1))) {
                    current[j] = previous[j - 1] + 1;
                } else {
                    current[j] = Math.max(previous[j], current[j - 1]);
                }
            }
            int[] swap = previous;
            previous = current;
            current = swap;
            java.util.Arrays.fill(current, 0);
        }
        return previous[b.size()];
    }

    /**
     * 词级精化：在段的词序列中按序定位各行 token（双指针）；
     * 命中的行用首/末命中词时间收窄 start/end，并把命中词附到行上；
     * 未命中任何 token 的乱码词跳过；无命中的行保持权重分配结果。
     */
    private static void refineGroupWords(List<LyricLine> lines, Double[] lineStart, Double[] lineEnd,
                                         List<List<TimelineWord>> lineWords, Segment segment,
                                         int fromLine, int toLine, double duration) {
        List<Word> words = segment.words();
        if (words == null || words.isEmpty()) {
            return;
        }
        int span = toLine - fromLine;
        Double[] firstHit = new Double[span + 1];
        Double[] lastHit = new Double[span + 1];
        List<List<Word>> hitWords = new ArrayList<>();
        for (int i = 0; i <= span; i++) {
            hitWords.add(new ArrayList<>());
        }
        int linePtr = fromLine;
        int tokenPtr = 0;
        for (Word word : words) {
            // 前进到还能接收 token 的行
            while (linePtr <= toLine
                    && (lines.get(linePtr).section() || tokenPtr >= lines.get(linePtr).tokens().size())) {
                linePtr++;
                tokenPtr = 0;
            }
            if (linePtr > toLine) {
                break;
            }
            for (String wordToken : tokenize(word.text())) {
                LyricLine line = lines.get(linePtr);
                if (tokenPtr < line.tokens().size() && wordToken.equals(line.tokens().get(tokenPtr))) {
                    int offset = linePtr - fromLine;
                    if (firstHit[offset] == null) {
                        firstHit[offset] = word.start();
                    }
                    lastHit[offset] = word.end();
                    hitWords.get(offset).add(word);
                    tokenPtr++;
                }
                // 未命中当前行下一 token 的词：跳过（转写乱码），不推进指针
            }
        }
        for (int i = 0; i <= span; i++) {
            if (firstHit[i] == null || lastHit[i] == null) {
                continue;
            }
            int lineIndex = fromLine + i;
            lineStart[lineIndex] = clamp(firstHit[i], duration);
            lineEnd[lineIndex] = clamp(Math.max(lastHit[i], firstHit[i]), duration);
            List<TimelineWord> converted = new ArrayList<>(hitWords.get(i).size());
            for (Word word : hitWords.get(i)) {
                converted.add(new TimelineWord(word.text(), round(word.start()), round(word.end())));
            }
            lineWords.set(lineIndex, converted);
        }
    }

    /**
     * 未分配行插值：
     * 相邻已分配行之间按行字符权重分配间隔（段落标记取较小固定权重，与前端估算口径一致）；
     * 首个分配行之前按 [0, 首分配 start] 分配，末个分配行之后按 [末分配 end, 总时长] 分配；
     * 全部未分配时整段按权重分配 [0, 总时长]。未分配行 end 取下一行 start，保证连续。
     */
    private static void interpolate(Double[] lineStart, Double[] lineEnd, List<LyricLine> lines, double duration) {
        int count = lines.size();
        // 先记录哪些行已分配：已分配行的 end 保留分配/精化得到的时间，不被插值收尾覆盖
        boolean[] matched = new boolean[count];
        for (int i = 0; i < count; i++) {
            matched[i] = lineStart[i] != null;
        }
        int firstMatched = -1;
        int lastMatched = -1;
        for (int i = 0; i < count; i++) {
            if (lineStart[i] != null) {
                if (firstMatched < 0) {
                    firstMatched = i;
                }
                lastMatched = i;
            }
        }
        if (firstMatched < 0) {
            // 全部未分配：按权重分配总时长（end 由下方统一收尾，避免零长度区间）
            allocate(lines, lineStart, lineEnd, 0, count, 0, duration);
        } else {
            // 首分配行之前：[0, 首分配 start]
            if (firstMatched > 0) {
                allocate(lines, lineStart, lineEnd, 0, firstMatched, 0, lineStart[firstMatched]);
            }
            // 相邻分配行之间：[前分配 end, 后分配 start]
            for (int i = firstMatched; i < lastMatched; i++) {
                int gapStart = i + 1;
                int gapEnd = i;
                while (gapEnd + 1 < count && lineStart[gapEnd + 1] == null) {
                    gapEnd++;
                }
                if (gapEnd >= gapStart) {
                    allocate(lines, lineStart, lineEnd, gapStart, gapEnd + 1, lineEnd[i], lineStart[gapEnd + 1]);
                }
                i = gapEnd;
            }
            // 末分配行之后：[末分配 end, 总时长]
            if (lastMatched < count - 1) {
                allocate(lines, lineStart, lineEnd, lastMatched + 1, count, lineEnd[lastMatched], duration);
            }
        }
        // 未分配行 end 取下一行 start 保证时间轴连续；已分配行保留自身 end（末行未分配时取总时长）
        for (int i = 0; i < count; i++) {
            if (matched[i]) {
                continue;
            }
            lineEnd[i] = i < count - 1 ? lineStart[i + 1] : duration;
        }
    }

    /** 把区间 [fromTime, toTime] 按行字符权重分配给 [fromIndex, toIndex) 的行；每行 end 取下一行 start（末行取 toTime） */
    private static void allocate(List<LyricLine> lines, Double[] lineStart, Double[] lineEnd,
                                 int fromIndex, int toIndex, double fromTime, double toTime) {
        int count = toIndex - fromIndex;
        if (count <= 0) {
            return;
        }
        double start = Math.max(Math.min(fromTime, toTime), 0);
        double end = Math.max(start, Math.min(toTime, Math.max(fromTime, toTime)));
        double totalWeight = 0;
        for (int i = fromIndex; i < toIndex; i++) {
            totalWeight += weight(lines.get(i));
        }
        double elapsed = start;
        for (int i = fromIndex; i < toIndex; i++) {
            lineStart[i] = elapsed;
            elapsed += totalWeight > 0 ? (weight(lines.get(i)) / totalWeight) * (end - start) : (end - start) / count;
        }
        for (int i = fromIndex; i < toIndex - 1; i++) {
            lineEnd[i] = lineStart[i + 1];
        }
        lineEnd[toIndex - 1] = end;
    }

    /** 行字符权重：段落标记取固定小权重，其余按 token 数（至少 1） */
    private static double weight(LyricLine line) {
        if (line.section()) {
            return 4;
        }
        return Math.max(line.tokens().size(), 1);
    }

    private static double clamp(double value, double duration) {
        return Math.max(0, Math.min(value, duration));
    }

    /** 时间戳保留两位小数（厘秒级精度，控制时间轴 JSON 体积） */
    private static double round(double value) {
        return Math.round(value * 100) / 100.0;
    }

    /** 加载繁→简映射资源（每行「繁=简」）；加载失败返回空 Map（不做繁简归一，匹配降级但不报错） */
    private static Map<Character, Character> loadTradToSimp() {
        Map<Character, Character> map = new HashMap<>();
        try (InputStream in = LyricsTimelineMatcher.class.getResourceAsStream("/whisperx-t2s.txt")) {
            if (in == null) {
                return map;
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    line = line.trim();
                    if (line.length() == 3 && line.charAt(1) == '=') {
                        map.put(line.charAt(0), line.charAt(2));
                    }
                }
            }
        } catch (Exception ignored) {
            // 加载异常忽略（主流程不受影响）
        }
        return map;
    }
}
