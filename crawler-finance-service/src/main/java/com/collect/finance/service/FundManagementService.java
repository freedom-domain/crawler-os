package com.collect.finance.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.collect.common.exception.BizException;
import com.collect.finance.config.HistoryChunkWindow;
import com.collect.finance.dto.FundManagementItem;
import com.collect.finance.dto.HistoryCacheCoverage;
import com.collect.finance.dto.FundWatchlistRequest;
import com.collect.finance.dto.FullHistorySyncResult;
import com.collect.finance.mapper.FundCatalogMapper;
import com.collect.finance.entity.FundHistoryCacheKey;
import com.collect.finance.entity.FundHistoryCacheRecord;
import com.collect.finance.entity.FundWatchlist;
import com.collect.finance.mapper.FundHistoryCacheMapper;
import com.collect.finance.mapper.FundWatchlistMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
public class FundManagementService {

    private static final String ONSHORE = "ONSHORE";
    private static final String OFFSHORE = "OFFSHORE";
    private static final int OFFSHORE_LOOKBACK_DAYS = 30;
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Shanghai");
    /** 档案日期兼容两种抓取格式：2012-05-04 与 2012年05月04日。 */
    private static final Pattern DATE_IN_TEXT = Pattern.compile("(\\d{4})[年-](\\d{1,2})[月-](\\d{1,2})");
    /** 入场时间无法确定时使用的历史起点哨兵值。 */
    private static final LocalDate FALLBACK_START_DATE = LocalDate.of(1900, 1, 1);
    /** 最新缓存日期距今天不超过该天数才视为已覆盖（兼容净值发布延迟）。 */
    private static final int CACHE_FRESHNESS_TOLERANCE_DAYS = 4;
    /** 相邻缓存交易日的日历间隔超过该天数视为中间缺失（A 股最长休市约 11 天）。 */
    private static final int CACHE_GAP_TOLERANCE_DAYS = 60;
    /** 场内基金成立到上市存在空窗，起点检查容忍该天数。 */
    private static final int ONSHORE_HEAD_TOLERANCE_DAYS = 365;
    /** 场外基金成立后才开始公布净值，起点检查容忍该天数。 */
    private static final int OFFSHORE_HEAD_TOLERANCE_DAYS = 30;

    private final FundWatchlistMapper watchlistMapper;
    private final FundHistoryCacheMapper cacheMapper;
    private final FundHistoryCacheService cacheService;
    private final FundCatalogMapper catalogMapper;
    private final TencentFundHistoryClient onshoreClient;
    private final EastmoneyOffExchangeFundClient offshoreClient;
    private final HistoryChunkWindow chunkWindow;

    public FundManagementService(FundWatchlistMapper watchlistMapper, FundHistoryCacheMapper cacheMapper,
                                FundHistoryCacheService cacheService, FundCatalogMapper catalogMapper,
                                TencentFundHistoryClient onshoreClient,
                                EastmoneyOffExchangeFundClient offshoreClient,
                                HistoryChunkWindow chunkWindow) {
        this.watchlistMapper = watchlistMapper;
        this.cacheMapper = cacheMapper;
        this.cacheService = cacheService;
        this.catalogMapper = catalogMapper;
        this.onshoreClient = onshoreClient;
        this.offshoreClient = offshoreClient;
        this.chunkWindow = chunkWindow;
    }

    public List<FundManagementItem> list() {
        return cacheMapper.selectManagementItems();
    }

    public void addToWatchlist(FundWatchlistRequest request) {
        FundHistoryCacheKey key = validateKey(request.getFundType(), request.getCode(), request.getFrequency());
        long existing = watchlistMapper.selectCount(new LambdaQueryWrapper<FundWatchlist>()
                .eq(FundWatchlist::getFundType, key.getFundType())
                .eq(FundWatchlist::getCode, key.getCode())
                .eq(FundWatchlist::getFrequency, key.getFrequency()));
        if (existing > 0) {
            throw new BizException("该基金已在关注清单中");
        }
        FundWatchlist watchlist = new FundWatchlist();
        watchlist.setFundType(key.getFundType());
        watchlist.setCode(key.getCode());
        watchlist.setFrequency(key.getFrequency());
        watchlistMapper.insert(watchlist);
    }

    @Transactional
    public void removeFromWatchlist(String fundType, String code, String frequency) {
        FundHistoryCacheKey key = validateKey(fundType, code, frequency);
        watchlistMapper.delete(new LambdaQueryWrapper<FundWatchlist>()
                .eq(FundWatchlist::getFundType, key.getFundType())
                .eq(FundWatchlist::getCode, key.getCode())
                .eq(FundWatchlist::getFrequency, key.getFrequency()));
    }

    @Transactional
    public void removeAllFromWatchlist(String fundType, String code) {
        FundHistoryCacheKey key = validateKey(fundType, code, "day");
        watchlistMapper.delete(new LambdaQueryWrapper<FundWatchlist>()
                .eq(FundWatchlist::getFundType, key.getFundType())
                .eq(FundWatchlist::getCode, key.getCode()));
    }

    public void refresh(String fundType, String code, String frequency) {
        FundHistoryCacheKey key = validateKey(fundType, code, frequency);
        LocalDate endDate = LocalDate.now(MARKET_ZONE);
        if (ONSHORE.equals(key.getFundType())) {
            onshoreClient.getHistory(key.getCode(),
                    endDate.minusDays(onshoreLookbackDays(key.getFrequency())), endDate, key.getFrequency());
        } else {
            offshoreClient.getHistory(key.getCode(), endDate.minusDays(OFFSHORE_LOOKBACK_DAYS), endDate);
        }
    }

    public FullHistorySyncResult syncAllHistory(String fundType, String code) {
        LocalDate endDate = LocalDate.now(MARKET_ZONE);
        InceptionInfo inception = resolveInceptionInfo(fundType, code);
        LocalDate startDate = inception.startDate();
        // 单次拉取的时间跨度可配置（history_sync_setting.chunk_days），场内客户端内也按该跨度分段请求
        int chunkDays = HistoryChunkWindow.resolveChunkDays(startDate, endDate, chunkWindow.getChunkDays());
        List<HistoryCacheCoverage> coverage = cacheMapper.selectCoverage(fundType, code);
        if (cacheCoversHistory(fundType, inception, endDate, coverage)) {
            int cachedPoints = coverage.stream()
                    .mapToInt(item -> item.getPointCount() == null ? 0 : item.getPointCount().intValue())
                    .sum();
            return new FullHistorySyncResult(cachedPoints,
                    cacheCoverageMessage(inception, cachedPoints), true);
        }
        if (ONSHORE.equals(fundType)) {
            int totalPoints = 0;
            List<String> failures = new ArrayList<>();
            for (String frequency : List.of("day", "week", "month")) {
                try {
                    totalPoints += onshoreClient.getHistory(code, startDate, endDate, frequency).getPoints().size();
                } catch (SyncTaskCancelledException exception) {
                    throw exception;
                } catch (RuntimeException exception) {
                    failures.add(frequency + "线：" + errorMessage(exception));
                }
            }
            if (!failures.isEmpty()) {
                return new FullHistorySyncResult(totalPoints,
                        "部分周期同步失败；" + totalPoints + " 个数据点已缓存。" + joinFailures(failures),
                        false);
            }
            return new FullHistorySyncResult(totalPoints,
                    inceptionPrefix(inception) + "按 " + chunkDays + " 天分段同步日/周/月线完成", true);
        }
        int totalPoints = 0;
        List<String> failures = new ArrayList<>();
        // 场外净值同样从成立（入场）时间开始，按配置的时间跨度分段同步
        for (LocalDate segmentStart = startDate; !segmentStart.isAfter(endDate);
             segmentStart = segmentStart.plusDays(chunkDays)) {
            LocalDate segmentEnd = HistoryChunkWindow.segmentEnd(segmentStart, endDate, chunkDays);
            try {
                totalPoints += offshoreClient.getHistory(code, segmentStart, segmentEnd).getPoints().size();
            } catch (SyncTaskCancelledException exception) {
                throw exception;
            } catch (RuntimeException exception) {
                failures.add(segmentStart + " 起：" + errorMessage(exception));
            }
        }
        if (totalPoints == 0) {
            return new FullHistorySyncResult(0, "该基金没有可用的历史净值"
                    + (failures.isEmpty() ? "" : "。" + joinFailures(failures)), false);
        }
        if (!failures.isEmpty()) {
            return new FullHistorySyncResult(totalPoints,
                    "部分时间段同步失败；" + totalPoints + " 个数据点已缓存。" + joinFailures(failures), false);
        }
        return new FullHistorySyncResult(totalPoints,
                inceptionPrefix(inception) + "按 " + chunkDays + " 天分段同步历史净值完成", true);
    }

    /**
     * 判定数据库缓存是否已覆盖查询时间范围的交易日：所需周期都有数据、
     * 起点贴近成立（入场）时间、最新数据足够新、且不存在超容忍度的日历缺口。
     * 入场时间取不到（哨兵起点）时不做起点判定，只依据缺口与新鲜度。
     */
    private boolean cacheCoversHistory(String fundType, InceptionInfo inception, LocalDate endDate,
                                       List<HistoryCacheCoverage> coverage) {
        if (coverage.isEmpty()) {
            return false;
        }
        Map<String, HistoryCacheCoverage> byFrequency = new HashMap<>();
        coverage.forEach(item -> byFrequency.put(item.getFrequency(), item));
        List<String> requiredFrequencies = ONSHORE.equals(fundType)
                ? List.of("day", "week", "month") : List.of("day");
        LocalDate freshAfter = endDate.minusDays(CACHE_FRESHNESS_TOLERANCE_DAYS);
        LocalDate startDate = inception.startDate();
        int headTolerance = inception.headToleranceDays();
        for (String frequency : requiredFrequencies) {
            HistoryCacheCoverage item = byFrequency.get(frequency);
            if (item == null || item.getPointCount() == null || item.getPointCount() == 0) {
                return false;
            }
            if (item.getLatestDate() == null || item.getLatestDate().isBefore(freshAfter)) {
                return false;
            }
            if (headTolerance > 0 && (item.getEarliestDate() == null
                    || item.getEarliestDate().isAfter(startDate.plusDays(headTolerance)))) {
                return false;
            }
            if (item.getMaxGapDays() != null && item.getMaxGapDays() > CACHE_GAP_TOLERANCE_DAYS) {
                return false;
            }
        }
        return true;
    }

    /**
     * 历史行情“查询全部”的起点：与全量同步一致的成立日期解析
     * （档案 established_date → 场外基金 pingzhongdata 成立时间 → 1900-01-01 哨兵）。
     */
    public LocalDate resolveInceptionStartDate(String fundType, String code) {
        return resolveInceptionInfo(fundType, code).startDate();
    }

    /**
     * 历史行情起点：成立日期（优先档案 established_date，其次 pingzhongdata 的
     * Data_setupTime）；都取不到时回退到 1900-01-01 哨兵（不做起点判定）。
     */
    private InceptionInfo resolveInceptionInfo(String fundType, String code) {
        int headTolerance = ONSHORE.equals(fundType)
                ? ONSHORE_HEAD_TOLERANCE_DAYS : OFFSHORE_HEAD_TOLERANCE_DAYS;
        LocalDate fromProfile = parseDateInText(catalogMapper.selectEstablishedDate(fundType, code));
        if (fromProfile != null) {
            return new InceptionInfo(fromProfile, headTolerance);
        }
        try {
            LocalDate fromRemote = offshoreClient.getSetupInfo(code).setupDate();
            if (fromRemote != null) {
                return new InceptionInfo(fromRemote, headTolerance);
            }
        } catch (SyncTaskCancelledException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            log.warn("Failed to resolve setup date for {} {}: {}", fundType, code, exception.getMessage());
        }
        return new InceptionInfo(FALLBACK_START_DATE, 0);
    }

    private LocalDate parseDateInText(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        Matcher matcher = DATE_IN_TEXT.matcher(raw);
        if (!matcher.find()) {
            return null;
        }
        try {
            LocalDate date = LocalDate.of(Integer.parseInt(matcher.group(1)),
                    Integer.parseInt(matcher.group(2)), Integer.parseInt(matcher.group(3)));
            return date.isAfter(LocalDate.now(MARKET_ZONE)) ? null : date;
        } catch (RuntimeException exception) {
            return null;
        }
    }

    /**
     * 历史起点及其缓存覆盖判定的起点容忍天数；容忍天数为 0 表示不做起点判定。
     */
    private record InceptionInfo(LocalDate startDate, int headToleranceDays) {
    }

    /**
     * 跳过同步的提示语；无法确定成立（入场）日期时不展示 1900 哨兵起点。
     */
    private String cacheCoverageMessage(InceptionInfo inception, int cachedPoints) {
        return inceptionPrefix(inception) + "缓存已覆盖全部交易日，跳过同步（" + cachedPoints + " 个数据点）";
    }

    /** 起点描述前缀；无法确定成立（入场）日期时不展示 1900 哨兵起点。 */
    private String inceptionPrefix(InceptionInfo inception) {
        return FALLBACK_START_DATE.equals(inception.startDate())
                ? "未能确定成立日期；" : "自 " + inception.startDate() + " 起";
    }

    private String joinFailures(List<String> failures) {
        List<String> limited = failures.size() > 5 ? failures.subList(0, 5) : failures;
        String suffix = failures.size() > limited.size() ? "；等 " + failures.size() + " 个错误" : "";
        return String.join("；", limited) + suffix;
    }

    public void clearCache(String fundType, String code, String frequency) {
        FundHistoryCacheKey key = validateKey(fundType, code, frequency);
        cacheMapper.delete(new QueryWrapper<FundHistoryCacheRecord>()
                .eq("fund_type", key.getFundType())
                .eq("code", key.getCode())
                .eq("frequency", key.getFrequency()));
    }

    public List<FundHistoryCacheKey> getRefreshKeys() {
        Map<String, FundHistoryCacheKey> keys = new TreeMap<>();
        cacheService.getCachedKeys().forEach(key -> keys.put(keyId(key), key));
        watchlistMapper.selectList(new QueryWrapper<FundWatchlist>()
                        .select("fund_type", "code", "frequency"))
                .forEach(item -> {
                    FundHistoryCacheKey key = new FundHistoryCacheKey();
                    key.setFundType(item.getFundType());
                    key.setCode(item.getCode());
                    key.setFrequency(item.getFrequency());
                    keys.put(keyId(key), key);
                });
        return List.copyOf(keys.values());
    }

    private FundHistoryCacheKey validateKey(String rawFundType, String rawCode, String rawFrequency) {
        String fundType = rawFundType == null ? "" : rawFundType.trim().toUpperCase(Locale.ROOT);
        String code = rawCode == null ? "" : rawCode.trim();
        String frequency = rawFrequency == null ? "" : rawFrequency.trim().toLowerCase(Locale.ROOT);
        if (!code.matches("\\d{6}")) {
            throw new BizException("基金代码必须为 6 位数字");
        }
        if (ONSHORE.equals(fundType)) {
            if (!code.matches("(5\\d{5}|15\\d{4}|16\\d{4}|18\\d{4})")) {
                throw new BizException("场内基金代码应为 5、15、16 或 18 开头的 6 位数字");
            }
            if (!List.of("day", "week", "month").contains(frequency)) {
                throw new BizException("场内基金周期仅支持 day、week 或 month");
            }
        } else if (OFFSHORE.equals(fundType)) {
            if (!"day".equals(frequency)) {
                throw new BizException("场外基金仅支持 day 周期");
            }
        } else {
            throw new BizException("基金类型仅支持 ONSHORE 或 OFFSHORE");
        }
        FundHistoryCacheKey key = new FundHistoryCacheKey();
        key.setFundType(fundType);
        key.setCode(code);
        key.setFrequency(frequency);
        return key;
    }

    private int onshoreLookbackDays(String frequency) {
        return switch (frequency) {
            case "day" -> 14;
            case "week" -> 70;
            case "month" -> 400;
            default -> throw new BizException("场内基金周期无效");
        };
    }

    private String keyId(FundHistoryCacheKey key) {
        return key.getFundType() + ':' + key.getCode() + ':' + key.getFrequency();
    }

    private String errorMessage(RuntimeException exception) {
        return exception.getMessage() == null ? "未知错误" : exception.getMessage();
    }
}
