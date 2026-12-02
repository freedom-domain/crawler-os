package com.collect.ai.rag.chunk;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * INTELLIGENT（LLM 智能分块）策略的纯计算部分（无 I/O、无 Spring 依赖，便于单测）。
 *
 * <p>分块边界由聊天模型决定，本类只负责三件事：
 * <ol>
 *   <li>把文本按空行切成编号段落（超长段落硬切到 chunkSize 以内），供 LLM 逐段阅读；</li>
 *   <li>解析 LLM 返回的边界编号（JSON {@code {"boundaries":[...]}}，容忍代码围栏与杂散文字）；</li>
 *   <li>按边界组装分块：过小的组并入相邻组，超过 chunkSize 的组再按段落贪心拆分，
 *       保证模型给出的边界只是"建议"，长度硬约束始终由代码兜底。</li>
 * </ol>
 *
 * <p>段落编号在批次间是全局的：调用方按 {@link #planBatches} 分批送 LLM，
 * 每批返回的相对编号换算为全局索引后合并，交给 {@link #assemble} 一次性组装。
 */
public final class IntelligentChunker {

    private IntelligentChunker() {
    }

    /** 从模型输出中提取 JSON 对象（首个 { ... } 片段）。 */
    private static final Pattern JSON_OBJECT_PATTERN = Pattern.compile("\\{[^{}]*\\}", Pattern.DOTALL);
    /** 兜底：从 "boundaries" 附近提取数字列表（模型未输出合法 JSON 时）。 */
    private static final Pattern NUMBER_PATTERN = Pattern.compile("\\d+");

    /**
     * 按空行（两个及以上换行）切段；超长段落用 {@link SemanticChunker#hardSplit}
     * 硬切到 chunkSize 以内，保证每个段落可整体送入一个分块。
     */
    public static List<String> toSegments(String text, int chunkSize) {
        if (text == null || text.isBlank()) return List.of();
        List<String> segments = new ArrayList<>();
        for (String paragraph : text.split("\\R\\s*\\R")) {
            String value = paragraph.trim();
            if (value.isEmpty()) continue;
            if (value.length() > chunkSize) {
                segments.addAll(SemanticChunker.hardSplit(value, chunkSize, 0));
            } else {
                segments.add(value);
            }
        }
        return segments;
    }

    /** 段落字符预算（不含编号标记与提示词）；超过则开新批，返回每批在 segments 中的起始下标。 */
    public static List<Integer> planBatches(List<String> segments, int batchChars) {
        List<Integer> batchStarts = new ArrayList<>();
        int start = 0;
        int length = 0;
        for (int i = 0; i < segments.size(); i++) {
            int segmentLength = segments.get(i).length();
            if (i > start && length + segmentLength > batchChars) {
                batchStarts.add(start);
                start = i;
                length = 0;
            }
            length += segmentLength;
        }
        if (start < segments.size()) batchStarts.add(start);
        return batchStarts;
    }

    /**
     * 解析模型输出为边界编号集合（1 基、批次内相对编号）。
     * 主路径取 JSON 对象的 boundaries 数组；无合法 JSON 时在文本中扫描数字兜底。
     * 过滤规则：只保留 2..segmentCount（编号 1 是本批开头，边界由上一批决定；
     * 越界或重复一律丢弃）。无法解析时返回空集（该批不新增边界，长度兜底拆分会接管）。
     */
    public static Set<Integer> parseBoundaries(String output, int segmentCount) {
        Set<Integer> boundaries = new TreeSet<>();
        if (output == null || output.isBlank() || segmentCount < 2) return boundaries;
        Matcher json = JSON_OBJECT_PATTERN.matcher(output);
        List<String> candidates = new ArrayList<>();
        while (json.find()) candidates.add(json.group());
        // 没有 JSON 对象时，把整段输出当作候选数字列表
        if (candidates.isEmpty()) candidates.add(output);
        for (String candidate : candidates) {
            Matcher numbers = NUMBER_PATTERN.matcher(candidate);
            while (numbers.find()) {
                int value = Integer.parseInt(numbers.group());
                if (value >= 2 && value <= segmentCount) boundaries.add(value);
            }
        }
        return boundaries;
    }

    /**
     * 按全局边界索引组装分块。
     *
     * @param boundaryStarts 全局段落索引：该段落开始一个新分块（0 与越界索引被忽略）
     * @param minChunkSize   低于该长度的组并入相邻组，避免碎片化；长度兜底拆分保证不超过 chunkSize
     */
    public static List<String> assemble(
            List<String> segments, Set<Integer> boundaryStarts, int chunkSize, int minChunkSize) {
        List<List<String>> groups = new ArrayList<>();
        List<String> current = new ArrayList<>();
        int currentLength = 0;
        for (int i = 0; i < segments.size(); i++) {
            String segment = segments.get(i);
            if (!current.isEmpty() && boundaryStarts.contains(i)) {
                groups.add(current);
                current = new ArrayList<>();
                currentLength = 0;
            }
            currentLength += segment.length() + (current.isEmpty() ? 0 : 2);
            current.add(segment);
        }
        if (!current.isEmpty()) groups.add(current);

        // 过小的组向前合并（并入下一组），长度由下一步兜底拆分
        List<List<String>> merged = new ArrayList<>();
        for (List<String> group : groups) {
            if (merged.isEmpty()) {
                merged.add(group);
                continue;
            }
            List<String> previous = merged.get(merged.size() - 1);
            if (joinedLength(previous) < minChunkSize) {
                previous.addAll(group);
            } else {
                merged.add(group);
            }
        }
        // 最后一组仍过小则并入前一组（只有一组时保持原样）
        if (merged.size() > 1 && joinedLength(merged.get(merged.size() - 1)) < minChunkSize) {
            List<String> last = merged.remove(merged.size() - 1);
            merged.get(merged.size() - 1).addAll(last);
        }

        List<String> chunks = new ArrayList<>();
        for (List<String> group : merged) {
            packGroup(group, chunkSize, chunks);
        }
        return chunks;
    }

    /** 组内贪心打包：段落在分隔符连接后超过 chunkSize 时收块；单段超限走硬切。 */
    private static void packGroup(List<String> group, int chunkSize, List<String> chunks) {
        List<String> current = new ArrayList<>();
        int currentLength = 0;
        for (String segment : group) {
            if (segment.length() > chunkSize) {
                if (!current.isEmpty()) {
                    chunks.add(String.join("\n\n", current).trim());
                    current = new ArrayList<>();
                    currentLength = 0;
                }
                chunks.addAll(SemanticChunker.hardSplit(segment, chunkSize, 0));
                continue;
            }
            int addition = segment.length() + (current.isEmpty() ? 0 : 2);
            if (!current.isEmpty() && currentLength + addition > chunkSize) {
                chunks.add(String.join("\n\n", current).trim());
                current = new ArrayList<>();
                currentLength = 0;
                addition = segment.length();
            }
            current.add(segment);
            currentLength += addition;
        }
        if (!current.isEmpty()) chunks.add(String.join("\n\n", current).trim());
    }

    private static int joinedLength(List<String> group) {
        int length = 0;
        for (String segment : group) {
            length += segment.length() + (length == 0 ? 0 : 2);
        }
        return length;
    }
}
