package com.collect.ai.rag.chunk;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IntelligentChunkerTest {

    // ------------------------------------------------------------------
    // toSegments：按空行切段，超长段落硬切
    // ------------------------------------------------------------------

    @Test
    void toSegments_shouldSplitOnBlankLinesAndTrim() {
        assertEquals(List.of("第一段", "第二段"),
                IntelligentChunker.toSegments("第一段\n\n\n  第二段  ", 100));
        assertTrue(IntelligentChunker.toSegments("", 100).isEmpty());
        assertTrue(IntelligentChunker.toSegments(null, 100).isEmpty());
    }

    @Test
    void toSegments_shouldHardSplitOversizedParagraph() {
        String longParagraph = "x".repeat(50);
        List<String> segments = IntelligentChunker.toSegments("短段\n\n" + longParagraph, 30);
        assertEquals(List.of("短段", "x".repeat(30), "x".repeat(20)), segments);
    }

    // ------------------------------------------------------------------
    // planBatches：按字符预算分批
    // ------------------------------------------------------------------

    @Test
    void planBatches_shouldOpenNewBatchWhenBudgetExceeded() {
        List<String> segments = List.of("a".repeat(100), "b".repeat(100), "c".repeat(100));
        assertEquals(List.of(0, 2), IntelligentChunker.planBatches(segments, 250));
        // 单段超预算也独占一批，不丢段落
        assertEquals(List.of(0), IntelligentChunker.planBatches(List.of("a".repeat(300)), 250));
    }

    // ------------------------------------------------------------------
    // parseBoundaries：模型输出解析
    // ------------------------------------------------------------------

    @Test
    void parseBoundaries_shouldParseCleanJson() {
        assertEquals(Set.of(3, 5), IntelligentChunker.parseBoundaries("{\"boundaries\": [3, 5]}", 8));
        assertTrue(IntelligentChunker.parseBoundaries("{\"boundaries\": []}", 8).isEmpty());
    }

    @Test
    void parseBoundaries_shouldTolerateCodeFenceAndExtraText() {
        assertEquals(Set.of(4),
                IntelligentChunker.parseBoundaries("```json\n{\"boundaries\": [4]}\n```", 10));
        assertEquals(Set.of(2),
                IntelligentChunker.parseBoundaries("我的判断如下：\n{\"boundaries\":[2]}\n以上。", 10));
    }

    @Test
    void parseBoundaries_shouldFilterOutOfRangeAndLeadingOne() {
        // 1（批首）、0、越界值与重复值全部丢弃
        Set<Integer> parsed = IntelligentChunker.parseBoundaries("{\"boundaries\": [1, 0, 4, 4, 9, 99]}", 6);
        assertEquals(Set.of(4), parsed);
    }

    @Test
    void parseBoundaries_shouldFallbackToNumbersWhenNoJson() {
        assertEquals(Set.of(3, 7),
                IntelligentChunker.parseBoundaries("建议在 3 和 7 处开始新分块", 10));
        assertTrue(IntelligentChunker.parseBoundaries(null, 10).isEmpty());
        assertTrue(IntelligentChunker.parseBoundaries("  ", 10).isEmpty());
    }

    // ------------------------------------------------------------------
    // assemble：边界组装 + 过小合并 + 超长兜底拆分
    // ------------------------------------------------------------------

    @Test
    void assemble_shouldRespectBoundariesWhenGroupsAreLargeEnough() {
        List<String> segments = List.of("A内容", "B内容", "C内容");
        List<String> chunks = IntelligentChunker.assemble(
                segments, new TreeSet<>(Set.of(1)), 100, 0);
        assertEquals(List.of("A内容", "B内容\n\nC内容"), chunks);
    }

    @Test
    void assemble_shouldIgnoreZeroAndOutOfRangeBoundaries() {
        List<String> segments = List.of("A", "B", "C");
        List<String> chunks = IntelligentChunker.assemble(
                segments, new TreeSet<>(Set.of(0, 9)), 100, 0);
        assertEquals(List.of("A\n\nB\n\nC"), chunks);
    }

    @Test
    void assemble_shouldMergeGroupsSmallerThanMinimum() {
        // 首组过小并入下一组；minChunkSize 覆盖长度兜底前的合并
        List<String> segments = List.of("A内容", "B内容", "C内容");
        List<String> chunks = IntelligentChunker.assemble(
                segments, new TreeSet<>(Set.of(1)), 100, 10);
        assertEquals(List.of("A内容\n\nB内容\n\nC内容"), chunks);
    }

    @Test
    void assemble_shouldMergeTrailingSmallGroupBackwards() {
        List<String> segments = List.of("A", "B", "C", "D");
        List<String> chunks = IntelligentChunker.assemble(
                segments, new TreeSet<>(Set.of(1, 2, 3)), 100, 10);
        assertEquals(List.of("A\n\nB\n\nC\n\nD"), chunks);
    }

    @Test
    void assemble_shouldPackOversizedGroupBySegments() {
        String s1 = "a".repeat(100);
        String s2 = "b".repeat(100);
        String s3 = "c".repeat(100);
        // 组总长 100+2+100+2+100=304 > 210：贪心打包为 [s1,s2] + [s3]
        List<String> chunks = IntelligentChunker.assemble(
                List.of(s1, s2, s3), Set.of(), 210, 0);
        assertEquals(List.of(s1 + "\n\n" + s2, s3), chunks);
        // 每个分块都不超过 chunkSize
        assertTrue(chunks.stream().allMatch(chunk -> chunk.length() <= 210));
    }

    @Test
    void assemble_shouldKeepEverySegmentInOrder() {
        List<String> segments = List.of("第一段内容", "第二段内容", "第三段内容", "第四段内容");
        List<String> chunks = IntelligentChunker.assemble(
                segments, new TreeSet<>(Set.of(2)), 40, 5);
        String rejoined = String.join("\n\n", chunks);
        for (String segment : segments) {
            assertTrue(rejoined.contains(segment), "缺少段落: " + segment);
        }
        // 顺序保持：各段首次出现的下标单调递增
        int previous = -1;
        for (String segment : segments) {
            int index = rejoined.indexOf(segment);
            assertTrue(index > previous);
            previous = index;
        }
    }
}
