package com.collect.finance.dto;

import lombok.Data;

import java.time.LocalDate;

/**
 * 某个 code/frequency 维度下历史行情缓存的覆盖情况：
 * 数据点数、最早/最新交易日、相邻交易日间最大日历间隔（用于发现中间缺失段）。
 */
@Data
public class HistoryCacheCoverage {

    private String frequency;
    private Long pointCount;
    private LocalDate earliestDate;
    private LocalDate latestDate;
    private Integer maxGapDays;
}
