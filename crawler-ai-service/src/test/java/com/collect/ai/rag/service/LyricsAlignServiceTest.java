package com.collect.ai.rag.service;

import com.collect.common.exception.BizException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** whisperX 转写响应解析测试：基于服务端实测的同步内联结果格式。 */
class LyricsAlignServiceTest {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    @Test
    void parsesInlineResultSegments() {
        // 实测格式：segments/language 嵌套在 result 内，附 job_id 与 files（平台不需要 files）
        String body = """
                {"status":"ok","job_id":"a1eb0cec86b7","model":"small","output_format":"json","elapsed_seconds":14.28,
                 "result":{"segments":[
                   {"text":"也無風雨也無晴","start":38.59,"end":48.665,"avg_logprob":-0.57},
                   {"text":"闪透邂逅却相依","start":76.475,"end":93.299,
                    "words":[{"word":"闪","start":76.475,"end":77.0},{"word":"透","start":77.0,"end":77.5}]}],
                  "language":"zh"},
                 "files":[{"name":"test-track.json","size":311,"url":"/outputs/a1eb0cec86b7/test-track.json"}]}
                """;
        LyricsTimelineMatcher.Transcript transcript = LyricsAlignService.parseTranscript(body, MAPPER);
        assertEquals("zh", transcript.language());
        assertNull(transcript.duration());
        assertEquals(2, transcript.segments().size());
        assertEquals(38.59, transcript.segments().get(0).start(), 0.001);
        assertEquals(48.665, transcript.segments().get(0).end(), 0.001);
        assertEquals("也無風雨也無晴", transcript.segments().get(0).text());
        assertTrue(transcript.segments().get(0).words().isEmpty());
        assertEquals(2, transcript.segments().get(1).words().size());
        assertEquals("闪", transcript.segments().get(1).words().get(0).text());
        assertEquals(77.5, transcript.segments().get(1).words().get(1).end(), 0.001);
    }

    @Test
    void parsesTopLevelSegmentsAndDuration() {
        // 兼容形态：segments/language/duration 直接在顶层
        String body = """
                {"language":"en","duration":183.4,
                 "segments":[{"text":"hello world","start":1.0,"end":2.5,"words":[{"text":"hello","start":1.0,"end":1.6}]}]}
                """;
        LyricsTimelineMatcher.Transcript transcript = LyricsAlignService.parseTranscript(body, MAPPER);
        assertEquals("en", transcript.language());
        assertEquals(183.4, transcript.duration(), 0.001);
        assertEquals(1, transcript.segments().size());
        // words 的 text 键兼容 word/text 两种
        assertEquals("hello", transcript.segments().get(0).words().get(0).text());
    }

    @Test
    void asyncJobWithoutInlineResultHasClearError() {
        BizException e = assertThrows(BizException.class,
                () -> LyricsAlignService.parseTranscript("{\"status\":\"ok\",\"job_id\":\"abc123\"}", MAPPER));
        assertTrue(e.getMessage().contains("异步任务"), e.getMessage());
        assertTrue(e.getMessage().contains("abc123"), e.getMessage());
    }

    @Test
    void emptySegmentsRejected() {
        BizException e = assertThrows(BizException.class,
                () -> LyricsAlignService.parseTranscript("{\"status\":\"ok\",\"result\":{\"segments\":[]}}", MAPPER));
        assertTrue(e.getMessage().contains("没有转写结果"), e.getMessage());
    }
}