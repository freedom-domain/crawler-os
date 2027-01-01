package com.collect.ai.rag.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Praat TextGrid 解析（TextGridParser）单元测试：
 * 长格式 words 层提取（STARS textgrid 库写出口径，text = "…" 标记）、空标记区间跳过、
 * 标准 Praat mark = "…" 兼容、其他层（phones）忽略、顶层 xmax 提取。
 */
class TextGridParserTest {

    /** STARS textgrid 库（TextGrid-1.6.1）写出的长格式样例：words + phones 两层，含空标记补位区间 */
    private static final String SAMPLE = """
            File type = "ooTextFile"
            Object class = "TextGrid"

            xmin = 0
            xmax = 3.5
            tiers? <exists>
            size = 2
            item []:
            	item [1]:
            		class = "IntervalTier"
            		name = "words"
            		xmin = 0
            		xmax = 3.5
            		intervals: size = 3
            			intervals [1]:
            				xmin = 0
            				xmax = 1
            				text = "晨"
            			intervals [2]:
            				xmin = 1
            				xmax = 1
            				text = ""
            			intervals [3]:
            				xmin = 1
            				xmax = 2.5
            				text = "雾"
            	item [2]:
            		class = "IntervalTier"
            		name = "phones"
            		xmin = 0
            		xmax = 3.5
            		intervals: size = 2
            			intervals [1]:
            				xmin = 0
            				xmax = 1
            				text = "ch"
            			intervals [2]:
            				xmin = 1
            				xmax = 2.5
            				text = "en"
            """;

    @Test
    void parsesWordsTierOfLongForm() {
        TextGridParser.ParsedTextGrid parsed = TextGridParser.parse(SAMPLE);
        assertEquals(3.5, parsed.xmax());
        assertEquals(List.of(
                new LyricsTimelineMatcher.Word("晨", 0, 1),
                new LyricsTimelineMatcher.Word("雾", 1, 2.5)), parsed.words());
    }

    @Test
    void acceptsStandardPraatMarkField() {
        // 标准 Praat 长格式用 mark = "…"（本解析器与 text = 兼容）
        String standard = SAMPLE.replace("text = ", "mark = ");
        TextGridParser.ParsedTextGrid parsed = TextGridParser.parse(standard);
        assertEquals(2, parsed.words().size());
        assertEquals("晨", parsed.words().get(0).text());
    }

    @Test
    void emptyOrMalformedContentYieldsNoWords() {
        assertTrue(TextGridParser.parse("").words().isEmpty());
        assertTrue(TextGridParser.parse("File type = \"ooTextFile\"").words().isEmpty());
        // 无 words 层
        String noWords = """
                File type = "ooTextFile"
                Object class = "TextGrid"
                xmin = 0
                xmax = 1
                tiers? <exists>
                size = 1
                item []:
                	item [1]:
                		class = "IntervalTier"
                		name = "phones"
                		xmin = 0
                		xmax = 1
                		intervals: size = 1
                			intervals [1]:
                				xmin = 0
                				xmax = 1
                				text = "ch"
                """;
        TextGridParser.ParsedTextGrid parsed = TextGridParser.parse(noWords);
        assertTrue(parsed.words().isEmpty());
        assertEquals(1, parsed.xmax());
    }
}