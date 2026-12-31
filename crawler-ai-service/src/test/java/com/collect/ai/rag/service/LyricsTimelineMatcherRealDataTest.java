package com.collect.ai.rag.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 真实数据回归：曲目「饮酒江湖」(id 206) 的实际转写（whisper-small + no_align + language=zh，
 * 繁简混排、单段覆盖多行歌词、识别乱码）与完整歌词。验证段→行组匹配在乱码转写下仍能锚定
 * 大部分歌词行到真实演唱时间区间，且时间轴连续单调。
 */
class LyricsTimelineMatcherRealDataTest {

    private static final String LYRICS = """
            [前奏 Intro]
            （战鼓渐起，琵琶扫弦如刀出鞘）

            [主歌一 Verse 1]
            一壶酒 一把刀 一匹瘦马
            出剑关 风沙吹乱白发
            谁在城头 说这江湖可怕
            我笑着 饮尽杯中月光啊

            [导歌 Pre-Chorus]
            恩与仇 都不问
            错与对 且随意
            此身本是天地客
            何惧风雨 打湿衣襟

            [副歌 Chorus]
            饮酒江湖 快意恩仇
            一剑霜寒 十四州
            醉时歌 醒时走
            青山依旧 我亦未回头
            饮酒江湖 何求不朽
            且把功名 换酒友
            天为盖 地为舟
            此生已到 最肆意的时候

            [主歌二 Verse 2]
            曾见朱门 夜夜笙歌起
            曾见白骨 荒野无人收
            王侯将相 不过黄土一抔
            倒不如 醉卧长亭听风雨

            [导歌 Pre-Chorus]
            山外山 楼外楼
            江湖传说的 都是白了头
            真英雄 谁又在
            青史之外 独自游

            [副歌 Chorus]
            饮酒江湖 快意恩仇
            一剑霜寒 十四州
            醉时歌 醒时走
            青山依旧 我亦未回头
            饮酒江湖 何求不朽
            且把功名 换酒友
            天为盖 地为舟
            此生已到 最肆意的时候

            [桥段 Bridge]
            （鼓点骤停，箫声孤扬）
            若干年后 若有樵夫说
            深山曾见 一人一酒
            笑得像 这山河从未愁过——
            那便是我

            [副歌 Chorus（升调 Final Chorus）]
            饮酒江湖 恩仇两酬
            一剑霜寒 照九州
            生当歌 死当酒
            青山记得 我来过的理由
            饮酒江湖 不复何求
            醉里乾坤 大过王侯
            月为证 云为友
            此身此心 从此江湖去休

            [尾声 Outro]
            （笑声一声，鼓声渐远）
            酒尽……
            剑歌未歇……
            """;

    /** 转写段（实测，no_align 无词级时间）：人声区间 22.1-239.9s */
    private static final LyricsTimelineMatcher.Transcript TRANSCRIPT =
            new LyricsTimelineMatcher.Transcript("zh", null, List.of(
                    new LyricsTimelineMatcher.Segment(22.12, 49.508,
                            "酒里爬到一匹寿毛逐渐灌风沙垂乱白发谁在声头说这江湖可怕我笑着眼睛被忠越光荡人与仇都不安所欲对切随意此生本是天地可何惧风雨大势意击", List.of()),
                    new LyricsTimelineMatcher.Segment(52.208, 77.386,
                            "雲舊江湖快遇人仇未見說看是死就最適合心事走精神已久我已會回頭雲舊江湖可求不朽且把公民還舊有天未改地回舊此曾遇到最死意的時候曾見渡漫夜夜生多期", List.of()),
                    new LyricsTimelineMatcher.Segment(79.175, 88.27,
                            "百步荒野无人手往后争强不过荒涂一步", List.of()),
                    new LyricsTimelineMatcher.Segment(93.485, 121.548,
                            "山外山 樓外樓江湖傳說的都是白的頭陣營中誰又在情世之外都自由永久江湖快遺人舟一見說漢世似舟最是個心是走只傳依舊我已未回頭永久江湖何求不朽皆把共鳴還舊有天位待你回舊此生一道最失憶的事", List.of()),
                    new LyricsTimelineMatcher.Segment(144.008, 161.491,
                            "我看年後若有解副說深深曾經依然依舊笑得像這山河從未走過那邊是我", List.of()),
                    new LyricsTimelineMatcher.Segment(170.806, 184.829,
                            "死当久 倾场记得我来过的理由研究江湖不符合酒醉里将回答过往后约为遮云为友此生此行从此江湖去求", List.of()),
                    new LyricsTimelineMatcher.Segment(224.553, 239.943,
                            "已經堅固危險", List.of())));

    /** 人声时间区间（与 TRANSCRIPT 一致）：匹配行的时间必须落在其中 */
    private static final double[][] VOCAL_RANGES = {
            {22.12, 49.508}, {52.208, 77.386}, {79.175, 88.27}, {93.485, 121.548},
            {144.008, 161.491}, {170.806, 184.829}, {224.553, 239.943}};

    @Test
    void anchorsMostLyricLinesToVocalRegionsDespiteGarbledTranscript() {
        LyricsTimelineMatcher.Timeline timeline = LyricsTimelineMatcher.match(LYRICS, TRANSCRIPT, 240);

        long matched = timeline.lines().stream().filter(LyricsTimelineMatcher.TimelineLine::matched).count();
        System.out.println("matched: " + matched + "/" + timeline.lines().size());
        for (LyricsTimelineMatcher.TimelineLine line : timeline.lines()) {
            System.out.printf("[%6.1f-%6.1f]%s %s%n",
                    line.start(), line.end(), line.matched() ? "√" : "×", line.text());
        }

        // 乱码转写下仍应锚定大部分歌词行（7 个真实人声区间、歌词 40+ 行）
        assertTrue(matched >= 20, "应至少锚定 20 行，实际: " + matched);
        for (LyricsTimelineMatcher.TimelineLine line : timeline.lines()) {
            if (!line.matched()) {
                continue;
            }
            // 匹配行必须落在某个人声区间内（不得出现在无人声的前奏区 0-22s）
            boolean withinVocal = false;
            for (double[] range : VOCAL_RANGES) {
                if (line.start() >= range[0] - 0.5 && line.end() <= range[1] + 0.5) {
                    withinVocal = true;
                    break;
                }
            }
            assertTrue(withinVocal, "匹配行时间应落在人声区间内: " + line);
        }
        // 时间轴连续单调
        for (int i = 0; i < timeline.lines().size() - 1; i++) {
            assertTrue(timeline.lines().get(i).start() <= timeline.lines().get(i + 1).start(),
                    "start 应单调不减，行 " + i);
            assertTrue(timeline.lines().get(i).end() >= timeline.lines().get(i).start(), "行 " + i);
        }
    }
}