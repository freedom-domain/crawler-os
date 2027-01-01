package com.collect.ai.rag.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 歌词音素化（LyricsPhonemizer）单元测试：
 * 官方 demo 口径（晨雾飘渺）、y/w 拼写惯例、j/q/x+ü 系 v 表示、MFA 韵母归一（ui→uei/un→uen/iu→iou）、
 * 段落标记跳过、英文/数字跳过、无法转换字符跳过。
 */
class LyricsPhonemizerTest {

    @Test
    void matchesOfficialDemoMetadata() {
        // 官方 README demo 的前 4 字：晨雾飘渺 → ch,en,u,p,iao,m,iao（雾 wu→u 为拼写惯例）
        LyricsPhonemizer.Metadata metadata = LyricsPhonemizer.phonemize("晨雾飘渺");
        assertEquals(List.of("晨", "雾", "飘", "渺"), metadata.words());
        assertEquals(List.of("ch", "en", "u", "p", "iao", "m", "iao"), metadata.ph());
        assertEquals(List.of(0, 0, 1, 2, 2, 3, 3), metadata.ph2words());
        assertTrue(metadata.ph2words().size() == metadata.ph().size());
    }

    @Test
    void decomposesSyllablesByMfaRules() {
        // 声母+韵母拆分（MFA 口径，与官方 process_ch.py 的 pypinyin INITIALS/FINALS 一致）
        assertEquals(List.of("g", "uei"), LyricsPhonemizer.syllablePhonemes("gui"));
        assertEquals(List.of("d", "uen"), LyricsPhonemizer.syllablePhonemes("dun"));
        assertEquals(List.of("j", "iou"), LyricsPhonemizer.syllablePhonemes("jiu"));
        // y/w 拼写惯例（非音素）
        assertEquals(List.of("v"), LyricsPhonemizer.syllablePhonemes("yu"));
        assertEquals(List.of("ve"), LyricsPhonemizer.syllablePhonemes("yue"));
        assertEquals(List.of("vn"), LyricsPhonemizer.syllablePhonemes("yun"));
        assertEquals(List.of("u"), LyricsPhonemizer.syllablePhonemes("wu"));
        assertEquals(List.of("uei"), LyricsPhonemizer.syllablePhonemes("wei"));
        assertEquals(List.of("ueng"), LyricsPhonemizer.syllablePhonemes("weng"));
        // j/q/x 只拼 ü 系：u 系韵母实为 ü（MFA 以 v 表示）
        assertEquals(List.of("j", "v"), LyricsPhonemizer.syllablePhonemes("ju"));
        assertEquals(List.of("j", "ve"), LyricsPhonemizer.syllablePhonemes("jue"));
        assertEquals(List.of("j", "van"), LyricsPhonemizer.syllablePhonemes("juan"));
        assertEquals(List.of("j", "vn"), LyricsPhonemizer.syllablePhonemes("jun"));
        assertEquals(List.of("x", "ve"), LyricsPhonemizer.syllablePhonemes("xue"));
        // 零声母
        assertEquals(List.of("er"), LyricsPhonemizer.syllablePhonemes("er"));
        assertEquals(List.of("a"), LyricsPhonemizer.syllablePhonemes("a"));
        // zh/ch/sh 最长匹配优先（chen→ch+en 而非 c+hen）
        assertEquals(List.of("ch", "en"), LyricsPhonemizer.syllablePhonemes("chen"));
        assertEquals(List.of("sh", "i"), LyricsPhonemizer.syllablePhonemes("shi"));
        // 非法音节/无韵母/纯鼻音语气音节返回空
        assertEquals(List.of(), LyricsPhonemizer.syllablePhonemes("yo"));
        assertEquals(List.of(), LyricsPhonemizer.syllablePhonemes("ng"));
        assertEquals(List.of(), LyricsPhonemizer.syllablePhonemes("n"));
        assertEquals(List.of(), LyricsPhonemizer.syllablePhonemes("m"));
        assertEquals(List.of(), LyricsPhonemizer.syllablePhonemes(""));
    }

    @Test
    void phonemizesCharactersWithUmlautAndPolyphone() {
        // ü 系字符（pinyin4j WITH_V 输出 v）：女 nv→n+v、略 lve→l+ve
        assertEquals(List.of("n", "v"), LyricsPhonemizer.charPhonemes('女'));
        assertEquals(List.of("l", "ve"), LyricsPhonemizer.charPhonemes('略'));
        // 多音字取默认读音（最常用），保证非空即可
        assertTrue(LyricsPhonemizer.charPhonemes('行').size() >= 1);
        // 无拼音字符（如空白/符号）返回空
        assertEquals(List.of(), LyricsPhonemizer.charPhonemes(' '));
    }

    @Test
    void skipsSectionsEnglishAndPunctuation() {
        // 段落标记行不演唱、不进 metadata；英文/数字/标点跳过
        LyricsPhonemizer.Metadata metadata = LyricsPhonemizer.phonemize(
                "[主歌]\n晨雾 hello 2024，飘渺！\n[副歌]\n（鼓点渐起）\n听山泉");
        assertEquals(List.of("晨", "雾", "飘", "渺", "听", "山", "泉"), metadata.words());
        // 晨(ch,en) 雾(u) 飘(p,iao) 渺(m,iao) 听(t,ing) 山(sh,an) 泉(q,uan)
        assertEquals(13, metadata.ph().size());
    }

    @Test
    void emptyLyricsProducesEmptyMetadata() {
        assertTrue(LyricsPhonemizer.phonemize(null).isEmpty());
        assertTrue(LyricsPhonemizer.phonemize("   \n  ").isEmpty());
        // 纯英文歌词：无可对齐中文字符
        assertTrue(LyricsPhonemizer.phonemize("hello world").isEmpty());
        // 仅段落标记
        assertTrue(LyricsPhonemizer.phonemize("[主歌]\n[副歌]").isEmpty());
    }

    @Test
    void stripsLrcTimestampsAndTraditionalChars() {
        // LRC 时间戳剥离；繁体归一简体后音素化（晨 繁体「晨」同形，用「霧」验证繁→简）
        LyricsPhonemizer.Metadata metadata = LyricsPhonemizer.phonemize("[00:12.00]晨霧");
        assertEquals(List.of("晨", "雾"), metadata.words());
        assertEquals(List.of("ch", "en", "u"), metadata.ph());
    }
}