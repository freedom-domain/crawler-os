package com.collect.ai.rag.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 歌词时长区间估算（MusicDurationEstimator）单元测试：
 * 完整性下限、自然时长上限、区间钳制（防截断 + 防重复填充）、纯音乐无约束。
 */
class MusicDurationEstimatorTest {

    @Test
    void pureMusicHasNoConstraint() {
        assertEquals(0, MusicDurationEstimator.estimateMinSec(null));
        assertEquals(0, MusicDurationEstimator.estimateMinSec(""));
        assertEquals(0, MusicDurationEstimator.estimateMinSec("   \n  "));
        assertEquals(0, MusicDurationEstimator.estimateNaturalSec(null));
        assertEquals(0, MusicDurationEstimator.estimateNaturalSec(""));
    }

    @Test
    void estimatesFloorByCharCountAndSections() {
        // 200 字无标记：ceil(200 / 2.0) = 100 秒
        assertEquals(100, MusicDurationEstimator.estimateMinSec("字".repeat(200)));
        // 200 字 + 5 个段落标记：100 + 5 * 8 = 140 秒
        String lyrics = "[前奏]\n" + "字".repeat(200) + "\n[主歌]\n[副歌]\n[Bridge]\n[尾奏]";
        assertEquals(140, MusicDurationEstimator.estimateMinSec(lyrics));
        // 空白与换行不计入字符数
        assertEquals(100, MusicDurationEstimator.estimateMinSec("字".repeat(100) + " " + "词".repeat(100)));
        // 仅有标记的器乐段落开销
        assertEquals(16, MusicDurationEstimator.estimateMinSec("[前奏]\n[尾奏]"));
        // 2000 字 → ceil(2000 / 2.0) = 1000 秒（时长不设上限，长歌词按实际篇幅估算）
        assertEquals(1000, MusicDurationEstimator.estimateMinSec("字".repeat(2000)));
    }

    @Test
    void estimatesNaturalDuration() {
        // 200 字无标记：200 / 1.0 = 200 秒
        assertEquals(200, MusicDurationEstimator.estimateNaturalSec("字".repeat(200)));
        // 200 字 + 5 个段落标记：200 + 5 * 6 = 230 秒
        assertEquals(230, MusicDurationEstimator.estimateNaturalSec(
                "[前奏]\n" + "字".repeat(200) + "\n[主歌]\n[副歌]\n[Bridge]\n[尾奏]"));
        // 仅有标记的器乐段落开销
        assertEquals(12, MusicDurationEstimator.estimateNaturalSec("[前奏]\n[尾奏]"));
        // 超长歌词不再截断：2000 字 → 2000 / 1.0 = 2000 秒
        assertEquals(2000, MusicDurationEstimator.estimateNaturalSec("字".repeat(2000)));
    }

    @Test
    void clampCapsDurationThatWouldCauseRepetition() {
        // 200 字 + 6 标记：下限 148、自然 236；AI 推荐 280 秒超出歌词所需 → 钳到 236（防重复填充）
        String lyrics = "[前奏]\n" + "字".repeat(200) + "\n[主歌]\n[副歌]\n[桥段]\n[副歌]\n[尾奏]";
        assertEquals(236, MusicDurationEstimator.clampToLyricsRange(280, lyrics));
    }

    @Test
    void clampKeepsDurationWithinLyricsRange() {
        // 400 字 + 8 标记：下限 264、自然 448；区间内的推荐值保持原样
        String lyrics = "[前奏]\n" + "字".repeat(400) + "\n[主歌]\n[副歌]\n[桥段]\n[间奏]\n[副歌]\n[副歌]\n[尾奏]";
        assertEquals(280, MusicDurationEstimator.clampToLyricsRange(280, lyrics));
        // 低于下限 → 提到下限（防截断）
        assertEquals(264, MusicDurationEstimator.clampToLyricsRange(100, lyrics));
        // 远超自然时长 → 钳到自然时长（上限不是 600）
        assertEquals(448, MusicDurationEstimator.clampToLyricsRange(999, lyrics));
    }

    @Test
    void clampPureMusicOnlyHasFloor() {
        // 纯音乐无歌词完整性/重复约束，仅保证 1 秒下限，不设上限
        assertEquals(50, MusicDurationEstimator.clampToLyricsRange(50, ""));
        assertEquals(1, MusicDurationEstimator.clampToLyricsRange(0, ""));
        assertEquals(9999, MusicDurationEstimator.clampToLyricsRange(9999, ""));
        assertEquals(300, MusicDurationEstimator.clampToLyricsRange(300, null));
    }

    @Test
    void clampPassesThroughNull() {
        assertNull(MusicDurationEstimator.clampToLyricsRange(null, "字".repeat(400)));
    }
}
