package com.collect.ai.rag.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 歌词时间轴匹配测试：分词/相似度/行匹配/插值/单调性。 */
class LyricsTimelineMatcherTest {

    @Test
    void tokenizeSplitsCjkPerCharAndGroupsLatinWords() {
        assertEquals(List.of("莫", "听", "穿", "林", "don", "t", "42"),
                LyricsTimelineMatcher.tokenize("莫听穿林 don't 42!"));
        // 统一小写、标点/空白忽略
        assertEquals(List.of("hello", "world"), LyricsTimelineMatcher.tokenize("  Hello, WORLD! "));
    }

    @Test
    void similarityIsNormalizedLcs() {
        List<String> a = LyricsTimelineMatcher.tokenize("莫听穿林打叶声");
        assertEquals(1.0, LyricsTimelineMatcher.similarity(a, a), 0.001);
        assertEquals(0.0, LyricsTimelineMatcher.similarity(a, LyricsTimelineMatcher.tokenize("完全不同的文本")), 0.001);
        double partial = LyricsTimelineMatcher.similarity(a, LyricsTimelineMatcher.tokenize("莫听穿林打叶"));
        assertTrue(partial > 0.7 && partial < 1.0, "部分匹配应介于阈值与 1 之间: " + partial);
    }

    @Test
    void matchesLyricLinesToTranscriptSegmentsAndInterpolatesUnmatched() {
        String lyrics = """
                [Verse]
                莫听穿林打叶声
                竹杖芒鞋轻胜马
                谁怕？一蓑烟雨任平生
                也无风雨也无晴
                """;
        // 转写只识别出第 1、4 行（词级时间戳），第 2、3 行未识别
        LyricsTimelineMatcher.Transcript transcript = new LyricsTimelineMatcher.Transcript(
                "zh", 30.0, List.of(
                new LyricsTimelineMatcher.Segment(2.0, 6.0, "莫听穿林打叶声", List.of(
                        new LyricsTimelineMatcher.Word("莫", 2.0, 2.5),
                        new LyricsTimelineMatcher.Word("听", 2.5, 3.0),
                        new LyricsTimelineMatcher.Word("穿林", 3.0, 4.0),
                        new LyricsTimelineMatcher.Word("打叶声", 4.5, 6.0))),
                new LyricsTimelineMatcher.Segment(20.0, 25.0, "也无风雨也无晴", List.of(
                        new LyricsTimelineMatcher.Word("也无", 20.0, 21.5),
                        new LyricsTimelineMatcher.Word("风雨", 21.5, 23.0),
                        new LyricsTimelineMatcher.Word("也无晴", 23.0, 25.0)))));

        LyricsTimelineMatcher.Timeline timeline = LyricsTimelineMatcher.match(lyrics, transcript, 0);
        assertEquals("zh", timeline.language());
        assertEquals(30.0, timeline.duration(), 0.001);
        assertEquals(5, timeline.lines().size());

        // 段落标记不参与匹配，插值在首匹配行之前
        LyricsTimelineMatcher.TimelineLine section = timeline.lines().get(0);
        assertTrue(section.section());
        assertFalse(section.matched(), "段落标记为插值行");
        assertTrue(section.start() >= 0 && section.end() <= 2.0, "段落标记应插值在 [0, 首匹配]: " + section);

        // 匹配行取词级时间
        LyricsTimelineMatcher.TimelineLine first = timeline.lines().get(1);
        assertEquals("莫听穿林打叶声", first.text());
        assertTrue(first.matched(), "匹配到转写段的行应标记 matched");
        assertEquals(2.0, first.start(), 0.001);
        assertEquals(6.0, first.end(), 0.001);
        LyricsTimelineMatcher.TimelineLine last = timeline.lines().get(4);
        assertTrue(last.matched(), "匹配到转写段的行应标记 matched");
        assertEquals(20.0, last.start(), 0.001);
        assertEquals(25.0, last.end(), 0.001);

        // 未匹配行插值在相邻匹配行之间，且时间轴单调
        LyricsTimelineMatcher.TimelineLine gap1 = timeline.lines().get(2);
        LyricsTimelineMatcher.TimelineLine gap2 = timeline.lines().get(3);
        assertFalse(gap1.matched(), "未匹配行为插值");
        assertFalse(gap2.matched(), "未匹配行为插值");
        assertTrue(gap1.start() >= 6.0 && gap1.end() <= 20.0, "未匹配行应插值在 [6, 20]: " + gap1);
        assertTrue(gap2.start() >= 6.0 && gap2.end() <= 20.0, "未匹配行应插值在 [6, 20]: " + gap2);
        for (int i = 0; i < timeline.lines().size() - 1; i++) {
            assertTrue(timeline.lines().get(i).start() <= timeline.lines().get(i + 1).start(),
                    "时间轴 start 应单调不减: 行 " + i);
            assertTrue(timeline.lines().get(i).end() >= timeline.lines().get(i).start(), "end 不应早于 start: 行 " + i);
        }
    }

    @Test
    void segmentsWithoutWordsFallBackToSegmentTimes() {
        String lyrics = "也无风雨也无晴";
        LyricsTimelineMatcher.Transcript transcript = new LyricsTimelineMatcher.Transcript(
                null, null, List.of(
                new LyricsTimelineMatcher.Segment(10.0, 14.0, "也无风雨也无晴", List.of())));
        LyricsTimelineMatcher.Timeline timeline = LyricsTimelineMatcher.match(lyrics, transcript, 99);
        assertEquals(1, timeline.lines().size());
        assertEquals(10.0, timeline.lines().get(0).start(), 0.001);
        assertEquals(14.0, timeline.lines().get(0).end(), 0.001);
        // 转写未给时长时用兜底时长
        assertEquals(99.0, timeline.duration(), 0.001);
    }

    @Test
    void allUnmatchedLyricsGetContinuousNonZeroIntervals() {
        // 转写与歌词完全对不上（如识别语言错误、转写失准）：整体按权重插值。
        // 回归：区间必须连续且非零长度（end 取下一行 start、末行取总时长），不得出现 start==end 的零长度行
        LyricsTimelineMatcher.Transcript transcript = new LyricsTimelineMatcher.Transcript(
                "en", 60.0, List.of(
                new LyricsTimelineMatcher.Segment(5.0, 10.0, "completely different english text", List.of())));
        LyricsTimelineMatcher.Timeline timeline =
                LyricsTimelineMatcher.match("第一行歌词\n第二行歌词\n第三行歌词", transcript, 0);
        assertEquals(3, timeline.lines().size());
        for (int i = 0; i < 3; i++) {
            LyricsTimelineMatcher.TimelineLine line = timeline.lines().get(i);
            assertFalse(line.matched(), "全部未匹配时每行 matched=false");
            assertTrue(line.end() > line.start(), "区间不应为零长度: " + line);
            if (i < 2) {
                assertEquals(timeline.lines().get(i + 1).start(), line.end(), 0.001, "相邻行区间应衔接");
            }
        }
        assertEquals(60.0, timeline.lines().get(2).end(), 0.001);
    }

    @Test
    void stripsLrcTimestampsAndHandlesEmptyLyrics() {
        LyricsTimelineMatcher.Transcript transcript = new LyricsTimelineMatcher.Transcript(
                "zh", 20.0, List.of(
                new LyricsTimelineMatcher.Segment(10.0, 14.0, "也无风雨也无晴", List.of())));
        LyricsTimelineMatcher.Timeline timeline = LyricsTimelineMatcher.match(
                "[00:10.00]也无风雨也无晴", transcript, 0);
        assertEquals(1, timeline.lines().size());
        assertEquals("也无风雨也无晴", timeline.lines().get(0).text());
        assertEquals(10.0, timeline.lines().get(0).start(), 0.001);

        // 空歌词 → 空时间轴（不报错）
        assertTrue(LyricsTimelineMatcher.match("", transcript, 20).lines().isEmpty());
        assertTrue(LyricsTimelineMatcher.match(null, transcript, 20).lines().isEmpty());
    }
}