package com.collect.ai.rag.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 字级时间戳构建行级时间轴（LyricsTimelineMatcher.buildFromAlignedWords，STARS 路径）单元测试：
 * 对齐行取首/末字时间并附字级词、段落标记与无对齐行插值、空对齐整段分配、空歌词空时间轴。
 */
class LyricsTimelineBuildTest {

    @Test
    void buildsTimelineFromAlignedWords() {
        String lyrics = "[主歌]\n晨雾飘渺\n听山泉";
        List<LyricsTimelineMatcher.Word> words = List.of(
                new LyricsTimelineMatcher.Word("晨", 0.5, 1.0),
                new LyricsTimelineMatcher.Word("雾", 1.0, 1.5),
                new LyricsTimelineMatcher.Word("飘", 1.5, 2.0),
                new LyricsTimelineMatcher.Word("渺", 2.0, 2.5),
                new LyricsTimelineMatcher.Word("听", 3.0, 3.5),
                new LyricsTimelineMatcher.Word("山", 3.5, 4.0),
                new LyricsTimelineMatcher.Word("泉", 4.0, 4.5));
        LyricsTimelineMatcher.Timeline timeline =
                LyricsTimelineMatcher.buildFromAlignedWords(lyrics, words, 5.0);
        assertEquals("zh", timeline.language());
        assertEquals(5.0, timeline.duration());
        assertEquals(3, timeline.lines().size());
        // 段落标记行：不参与对齐（插值），matched=false
        LyricsTimelineMatcher.TimelineLine section = timeline.lines().get(0);
        assertTrue(section.section());
        assertFalse(section.matched());
        // 演唱行：首/末字真实时间 + 字级词
        LyricsTimelineMatcher.TimelineLine line1 = timeline.lines().get(1);
        assertTrue(line1.matched());
        assertEquals(0.5, line1.start());
        assertEquals(2.5, line1.end());
        assertEquals(4, line1.words().size());
        assertEquals("晨", line1.words().get(0).text());
        LyricsTimelineMatcher.TimelineLine line2 = timeline.lines().get(2);
        assertTrue(line2.matched());
        assertEquals(3.0, line2.start());
        assertEquals(4.5, line2.end());
    }

    @Test
    void interpolatesUnmatchedLines() {
        // 第二行纯英文（无可对齐字符）：在相邻锚点行之间插值，matched=false
        String lyrics = "晨雾\nhello\n飘渺";
        List<LyricsTimelineMatcher.Word> words = List.of(
                new LyricsTimelineMatcher.Word("晨", 0, 1),
                new LyricsTimelineMatcher.Word("雾", 1, 2),
                new LyricsTimelineMatcher.Word("飘", 4, 5),
                new LyricsTimelineMatcher.Word("渺", 5, 6));
        LyricsTimelineMatcher.Timeline timeline =
                LyricsTimelineMatcher.buildFromAlignedWords(lyrics, words, 6.0);
        assertEquals(3, timeline.lines().size());
        assertTrue(timeline.lines().get(0).matched());
        LyricsTimelineMatcher.TimelineLine middle = timeline.lines().get(1);
        assertFalse(middle.matched());
        assertTrue(middle.start() >= 2.0);
        assertTrue(middle.end() <= 4.0);
        assertTrue(timeline.lines().get(2).matched());
        assertEquals(4.0, timeline.lines().get(2).start());
    }

    @Test
    void emptyWordsAllocatesWholeDuration() {
        LyricsTimelineMatcher.Timeline timeline =
                LyricsTimelineMatcher.buildFromAlignedWords("晨雾", List.of(), 10.0);
        assertEquals(1, timeline.lines().size());
        LyricsTimelineMatcher.TimelineLine line = timeline.lines().get(0);
        assertFalse(line.matched());
        assertEquals(0, line.start());
        assertEquals(10.0, line.end());
    }

    @Test
    void emptyLyricsReturnsEmptyTimeline() {
        assertTrue(LyricsTimelineMatcher.buildFromAlignedWords("", List.of(), 5.0).lines().isEmpty());
        assertTrue(LyricsTimelineMatcher.buildFromAlignedWords(null, List.of(), 5.0).lines().isEmpty());
    }
}