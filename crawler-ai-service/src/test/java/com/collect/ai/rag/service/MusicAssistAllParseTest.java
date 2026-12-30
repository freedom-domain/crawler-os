package com.collect.ai.rag.service;

import com.collect.ai.rag.dto.MusicAssistAllResponse;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 一键生成 JSON 解析健壮性单元测试（RagService.extractFirstJsonObject / extractAssistAllFieldsLeniently）：
 * 配平提取（尾部解释文字/多对象/字符串内括号/转义引号）与宽松字段提取（缺逗号/stray 字符/截断响应）。
 */
class MusicAssistAllParseTest {

    @Test
    void extractsBalancedObjectFromPureJson() {
        String json = "{\"name\":\"歌名\",\"duration\":180}";
        assertEquals(json, RagService.extractFirstJsonObject(json));
    }

    @Test
    void stripsTrailingExplanationText() {
        String text = "{\"name\":\"歌名\"} 希望这个结果对你有帮助，如需调整请告诉我。";
        assertEquals("{\"name\":\"歌名\"}", RagService.extractFirstJsonObject(text));
    }

    @Test
    void stopsAtBalancedCloseEvenIfTrailingTextHasBrace() {
        // 旧实现（首 { 至末 }）会把尾部含 '}' 的解释文字一并截取导致解析失败
        String text = "{\"name\":\"a\"} 说明 {注释} 完";
        assertEquals("{\"name\":\"a\"}", RagService.extractFirstJsonObject(text));
    }

    @Test
    void takesFirstObjectWhenModelOutputsMultiple() {
        String text = "{\"name\":\"a\"}\n{\"name\":\"b\"}";
        assertEquals("{\"name\":\"a\"}", RagService.extractFirstJsonObject(text));
    }

    @Test
    void ignoresBracesInsideStringValues() {
        String json = "{\"lyrics\":\"{主歌} [副歌] {尾奏}\",\"name\":\"y\"}";
        assertEquals(json, RagService.extractFirstJsonObject(json));
    }

    @Test
    void handlesEscapedQuotesInsideStrings() {
        String json = "{\"name\":\"他说\\\"你好\\\"\",\"lyrics\":\"x\"}";
        assertEquals(json, RagService.extractFirstJsonObject(json));
    }

    @Test
    void returnsTextAsIsWhenNoBrace() {
        assertEquals("Hello world", RagService.extractFirstJsonObject("Hello world"));
        assertEquals("", RagService.extractFirstJsonObject(null));
    }

    @Test
    void fallsBackToLastBraceWhenUnbalanced() {
        // 截断响应（无配平收尾）：退回起点截取，交由宽松提取挽救
        assertEquals("{\"name\":\"a", RagService.extractFirstJsonObject("{\"name\":\"a"));
    }

    @Test
    void lenientExtractsFromJsonWithMissingComma() {
        // 复现线上故障：值后缺逗号、混入以 H 开头的 stray 字符，Jackson 报「expecting comma」
        String broken = "{\"name\": \"测试歌曲\", \"description\": \"流行\" Here is the result}";
        MusicAssistAllResponse result = RagService.extractAssistAllFieldsLeniently(broken);
        assertNotNull(result);
        assertEquals("测试歌曲", result.getName());
        assertEquals("流行", result.getDescription());
    }

    @Test
    void lenientUnescapesStringValues() {
        String json = "{\"name\":\"x\",\"lyrics\":\"他说 \\\"你好\\\"\\n第二行\\u6b4c\"}";
        MusicAssistAllResponse result = RagService.extractAssistAllFieldsLeniently(json);
        assertNotNull(result);
        assertEquals("他说 \"你好\"\n第二行歌", result.getLyrics());
    }

    @Test
    void lenientExtractsDurationWithUnitTextAndFloors() {
        MusicAssistAllResponse result = RagService.extractAssistAllFieldsLeniently(
                "{\"name\":\"x\",\"duration\":\"180秒\"}");
        assertNotNull(result);
        assertEquals(180, result.getDurationSec());

        // 时长不设上限：大数值原样保留
        assertEquals(9999, RagService.extractAssistAllFieldsLeniently(
                "{\"name\":\"x\",\"duration\":9999}").getDurationSec());
        // 仅保证 1 秒下限
        assertEquals(1, RagService.extractAssistAllFieldsLeniently(
                "{\"name\":\"x\",\"duration\":0}").getDurationSec());
    }

    @Test
    void lenientRescuesTruncatedResponse() {
        // max_tokens 截断：歌词未闭合提不出，但已完整的名/描述可以挽救
        String truncated = "{\"name\":\"歌名\",\"description\":\"古风\",\"lyrics\":\"[主歌]\\n春风";
        MusicAssistAllResponse result = RagService.extractAssistAllFieldsLeniently(truncated);
        assertNotNull(result);
        assertEquals("歌名", result.getName());
        assertEquals("古风", result.getDescription());
        assertNull(result.getLyrics());
    }

    @Test
    void lenientReturnsNullWhenNoValidField() {
        assertNull(RagService.extractAssistAllFieldsLeniently("{\"foo\":1}"));
        assertNull(RagService.extractAssistAllFieldsLeniently("完全不是 JSON"));
        assertNull(RagService.extractAssistAllFieldsLeniently(null));
        assertNull(RagService.extractAssistAllFieldsLeniently(""));
    }

    @Test
    void extractDurationPrefersUnitQualifiedNumbers() {
        // 带单位数字优先：无关前置数字（歌词字数）不被误取
        assertEquals(280, RagService.extractDurationSeconds("歌词约560字，建议时长280秒"));
        assertEquals(270, RagService.extractDurationSeconds("大约4分30秒"));
        assertEquals(180, RagService.extractDurationSeconds("3分钟"));
        assertEquals(240, RagService.extractDurationSeconds("240秒"));
        // 无单位退回首个整数；无数字/空返回 null
        assertEquals(200, RagService.extractDurationSeconds("200"));
        assertNull(RagService.extractDurationSeconds("没有数字"));
        assertNull(RagService.extractDurationSeconds(null));
        assertNull(RagService.extractDurationSeconds(""));
    }
}
