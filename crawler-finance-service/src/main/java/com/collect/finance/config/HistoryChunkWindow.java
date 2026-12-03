package com.collect.finance.config;

import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * 历史行情单次拉取的时间跨度（天）。历史区间按该跨度切成若干段逐段请求，
 * 跨度越小单次请求返回的数据越少、被限流或失败时重做的代价越小，但请求总数越多。
 * 取值来自 history_sync_setting.chunk_days，服务启动时加载，保存后立即生效。
 */
@Component
public class HistoryChunkWindow {

    public static final int DEFAULT_CHUNK_DAYS = 365;
    /** 下限避免按周甚至按天切段导致请求数量爆炸。 */
    public static final int MIN_CHUNK_DAYS = 30;
    /** 上限约等于一年：腾讯行情接口单次最多返回 320 条，日线一年的数据点仍在该上限内。 */
    public static final int MAX_CHUNK_DAYS = 366;
    /**
     * 单个标的单次历史查询的分段上限。跨度设置得较小而区间又很长时（例如成立日期无法确定、
     * 起点回退到 1900 哨兵），请求数量会失控；此时按该上限自动放大实际跨度。
     */
    public static final int MAX_SEGMENTS = 250;

    private int chunkDays = DEFAULT_CHUNK_DAYS;

    public synchronized int getChunkDays() {
        return chunkDays;
    }

    public synchronized void updateChunkDays(int chunkDays) {
        this.chunkDays = chunkDays;
    }

    /**
     * 按固定跨度切分历史区间，返回本段结束日（含）；不超过整个区间的结束日。
     * 调用方应在一次同步开始时读取一次 chunkDays，避免配置被中途修改导致分段边界跳动。
     */
    public static LocalDate segmentEnd(LocalDate segmentStart, LocalDate rangeEnd, int chunkDays) {
        LocalDate segmentEnd = segmentStart.plusDays(chunkDays - 1L);
        return segmentEnd.isAfter(rangeEnd) ? rangeEnd : segmentEnd;
    }

    /**
     * 校正后的实际跨度（天）：区间长度除以配置跨度超过分段上限时，改用刚好满足上限的跨度。
     * 调用方在一次查询开始时计算一次，整段同步过程中保持不变。
     */
    public static int resolveChunkDays(LocalDate rangeStart, LocalDate rangeEnd, int chunkDays) {
        long totalDays = ChronoUnit.DAYS.between(rangeStart, rangeEnd) + 1;
        if (totalDays <= 0) {
            return chunkDays;
        }
        long requiredDays = (totalDays + MAX_SEGMENTS - 1) / MAX_SEGMENTS;
        return (int) Math.max(chunkDays, requiredDays);
    }
}
