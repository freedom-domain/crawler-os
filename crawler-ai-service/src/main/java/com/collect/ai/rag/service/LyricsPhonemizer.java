package com.collect.ai.rag.service;

import net.sourceforge.pinyin4j.PinyinHelper;
import net.sourceforge.pinyin4j.format.HanyuPinyinOutputFormat;
import net.sourceforge.pinyin4j.format.HanyuPinyinToneType;
import net.sourceforge.pinyin4j.format.HanyuPinyinVCharType;
import net.sourceforge.pinyin4j.format.exception.BadHanyuPinyinOutputFormatCombination;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 歌词音素化：把已知歌词转成 STARS 强制对齐 metadata（word/ph/ph2words，官方 metadata.json 口径），
 * 供 STARS 歌声对齐服务（/infer）使用：
 * <ul>
 *   <li>分词复用 {@link LyricsTimelineMatcher#parseLyricLines}/{@link LyricsTimelineMatcher#tokenize}
 *       （与时间轴同口径：CJK 逐字成词、繁体归一简体；段落标记/舞台提示行不演唱，不进 metadata）；</li>
 *   <li>中文字符经 pinyin4j 取拼音（无声调、ü 输出 v），按官方 process_ch.py 同口径拆成 MFA 声母+韵母：
 *       y/w 为拼写惯例非音素（yi→i、wu→u、yue→ve…），j/q/x 只能拼 ü 系（u 系韵母实为 ü，MFA 以 v 表示），
 *       其余按 MFA 韵母归一（ui→uei、un→uen、iu→iou）；</li>
 *   <li>多音字取默认读音（pinyin4j 首选项，最常用），不做上下文消歧（产品口径）；</li>
 *   <li>英文/数字/标点跳过：双语句模型的英文音素化需 MFA 英文词典（official mixedtext2phoneme.py 口径），暂不支持；
 *       整首歌词无可对齐中文字符时由调用方给出明确错误。</li>
 * </ul>
 * 纯函数式逻辑，不依赖 Spring/HTTP，便于单元测试。
 */
final class LyricsPhonemizer {

    /** 音素集（STARS chinese_phone_set.json，中文模型训练口径）：y/w 不是音素（拼写惯例），ü 以 v 系表示 */
    private static final Set<String> PHONE_SET = Set.of(
            "a", "ai", "an", "ang", "ao",
            "b", "c", "ch", "d", "e", "ei", "en", "eng", "er",
            "f", "g", "h", "i", "ia", "ian", "iang", "iao", "ie", "in", "ing", "iong", "iou",
            "j", "k", "l", "m", "n", "o", "ong", "ou",
            "p", "q", "r", "s", "sh", "t",
            "u", "ua", "uai", "uan", "uang", "uei", "uen", "ueng", "uo",
            "v", "van", "ve", "vn", "x", "z", "zh");

    /** MFA 声母（zh/ch/sh 在前保证最长匹配优先：chen→ch+en 而非 c+hen） */
    private static final List<String> INITIALS = List.of(
            "zh", "ch", "sh",
            "b", "p", "m", "f", "d", "t", "n", "l",
            "g", "k", "h", "j", "q", "x", "r", "z", "c", "s");

    /** j/q/x 声母（只能拼 ü 系：韵母 u 系实为 ü，MFA 以 v 表示） */
    private static final Set<String> JQX_INITIALS = Set.of("j", "q", "x");

    /** 纯鼻音语气音节（嗯/唔等）：拆成声母+韵母会产生 n+g 之类无意义音素，整字跳过不参与对齐 */
    private static final Set<String> EXCLUDED_SYLLABLES = Set.of("n", "ng", "m", "hm", "hng");

    /** y 开头音节（y 为拼写惯例）：音节 → 韵母（声母为空）；不在表内的 y 音节（如 yo）跳过该字 */
    private static final Map<String, String> Y_FINALS = Map.ofEntries(
            Map.entry("yi", "i"), Map.entry("ya", "ia"), Map.entry("ye", "ie"),
            Map.entry("yao", "iao"), Map.entry("yan", "ian"), Map.entry("yang", "iang"),
            Map.entry("yong", "iong"), Map.entry("you", "iou"), Map.entry("yin", "in"),
            Map.entry("ying", "ing"), Map.entry("yuan", "van"), Map.entry("yue", "ve"),
            Map.entry("yun", "vn"), Map.entry("yu", "v"));

    /** w 开头音节（w 为拼写惯例）：音节 → 韵母（声母为空） */
    private static final Map<String, String> W_FINALS = Map.ofEntries(
            Map.entry("wu", "u"), Map.entry("wa", "ua"), Map.entry("wo", "uo"),
            Map.entry("wei", "uei"), Map.entry("wan", "uan"), Map.entry("wen", "uen"),
            Map.entry("wang", "uang"), Map.entry("weng", "ueng"));

    /** 拼音输出格式：无声调（对齐 metadata 不带声调，与官方 demo 口径一致）、ü 输出 v */
    private static final HanyuPinyinOutputFormat PINYIN_FORMAT;

    static {
        HanyuPinyinOutputFormat format = new HanyuPinyinOutputFormat();
        format.setToneType(HanyuPinyinToneType.WITHOUT_TONE);
        format.setVCharType(HanyuPinyinVCharType.WITH_V);
        PINYIN_FORMAT = format;
    }

    /** STARS metadata：word（词序列，逐字一词）/ ph（音素序列）/ ph2words（音素下标→词下标，与 ph 等长） */
    record Metadata(List<String> words, List<String> ph, List<Integer> ph2words) {
        boolean isEmpty() {
            return words.isEmpty();
        }
    }

    private LyricsPhonemizer() {
    }

    /**
     * 歌词音素化：逐行解析歌词（跳过段落标记行），每个中文字符转「声母+韵母」音素（无法转换的字符跳过），
     * 产出与歌词顺序一致的 word/ph/ph2words；整首无可对齐字符时 words 为空（调用方提示不支持）。
     */
    static Metadata phonemize(String lyrics) {
        List<String> words = new ArrayList<>();
        List<String> ph = new ArrayList<>();
        List<Integer> ph2words = new ArrayList<>();
        for (LyricsTimelineMatcher.LyricLine line : LyricsTimelineMatcher.parseLyricLines(lyrics)) {
            if (line.section()) {
                continue;
            }
            for (String token : line.tokens()) {
                // 仅单字 CJK token 可音素化（拉丁字母/数字词跳过：英文音素化暂不支持）
                if (token.length() != 1 || !LyricsTimelineMatcher.isCjk(token.charAt(0))) {
                    continue;
                }
                List<String> phones = charPhonemes(token.charAt(0));
                if (phones.isEmpty()) {
                    continue;
                }
                int wordIndex = words.size();
                words.add(token);
                for (String phone : phones) {
                    ph.add(phone);
                    ph2words.add(wordIndex);
                }
            }
        }
        return new Metadata(List.copyOf(words), List.copyOf(ph), List.copyOf(ph2words));
    }

    /** 单字音素：pinyin4j 取拼音（多音字取默认最常用读音），拆 MFA 声母+韵母；无法转换返回空列表 */
    static List<String> charPhonemes(char c) {
        String[] readings;
        try {
            readings = PinyinHelper.toHanyuPinyinStringArray(c, PINYIN_FORMAT);
        } catch (BadHanyuPinyinOutputFormatCombination e) {
            return List.of();
        }
        if (readings == null || readings.length == 0) {
            return List.of();
        }
        return syllablePhonemes(readings[0]);
    }

    /** 拼音音节 → MFA 音素序列（声母可空）：y/w 拼写惯例、j/q/x+ü 系 v 表示、ui/un/iu 韵母归一；非法音节返回空列表 */
    static List<String> syllablePhonemes(String syllable) {
        String s = syllable == null ? "" : syllable.trim().toLowerCase();
        if (s.isEmpty() || EXCLUDED_SYLLABLES.contains(s)) {
            return List.of();
        }
        String initial;
        String finalPart;
        if (s.charAt(0) == 'y') {
            initial = "";
            finalPart = Y_FINALS.get(s);
            if (finalPart == null) {
                return List.of();
            }
        } else if (s.charAt(0) == 'w') {
            initial = "";
            finalPart = W_FINALS.get(s);
            if (finalPart == null) {
                return List.of();
            }
        } else {
            initial = matchInitial(s);
            finalPart = s.substring(initial.length());
            if (finalPart.isEmpty()) {
                return List.of();
            }
            if (JQX_INITIALS.contains(initial) && finalPart.charAt(0) == 'u') {
                // j/q/x 只拼 ü 系：ju→j+v、jue→j+ve、juan→j+van、jun→j+vn（qu/xu/yu 同理）
                finalPart = "v" + finalPart.substring(1);
            } else {
                finalPart = normalizeFinal(finalPart);
            }
        }
        List<String> phones = new ArrayList<>(2);
        if (!initial.isEmpty()) {
            if (!PHONE_SET.contains(initial)) {
                return List.of();
            }
            phones.add(initial);
        }
        if (!PHONE_SET.contains(finalPart)) {
            return List.of();
        }
        phones.add(finalPart);
        return phones;
    }

    /** 声母最长匹配（zh/ch/sh 优先于单字母声母）；无匹配返回空串（零声母） */
    private static String matchInitial(String syllable) {
        for (String initial : INITIALS) {
            if (syllable.startsWith(initial)) {
                return initial;
            }
        }
        return "";
    }

    /** MFA 韵母归一：ui→uei、un→uen、iu→iou（其余保持；ü 系 v 韵母无需归一） */
    private static String normalizeFinal(String finalPart) {
        return switch (finalPart) {
            case "ui" -> "uei";
            case "un" -> "uen";
            case "iu" -> "iou";
            default -> finalPart;
        };
    }
}
