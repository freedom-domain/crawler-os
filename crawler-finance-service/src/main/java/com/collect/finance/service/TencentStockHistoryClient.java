package com.collect.finance.service;

import com.collect.common.exception.BizException;
import com.collect.finance.config.HistoryChunkWindow;
import com.collect.finance.config.HistoryRequestLimiter;
import com.collect.finance.dto.StockHistoryPoint;
import com.collect.finance.dto.StockHistoryResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.TreeMap;

@Slf4j
@Component
public class TencentStockHistoryClient {

    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            // gtimg 对 HTTP/2 连接复用易返回 501，固定走 HTTP/1.1
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final StockHistoryCacheService historyCacheService;
    private final HistoryRequestLimiter requestLimiter;
    private final HistoryChunkWindow chunkWindow;

    @Value("${investment.tencent-history-url:https://web.ifzq.gtimg.cn/appstock/app/fqkline/get}")
    private String historyUrl;

    public TencentStockHistoryClient(StockHistoryCacheService historyCacheService,
                                     HistoryRequestLimiter requestLimiter,
                                     HistoryChunkWindow chunkWindow) {
        this.historyCacheService = historyCacheService;
        this.requestLimiter = requestLimiter;
        this.chunkWindow = chunkWindow;
    }

    public StockHistoryResponse getHistory(String code, LocalDate startDate, LocalDate endDate) {
        String dataKey = marketCode(code) + code;
        TreeMap<LocalDate, StockHistoryPoint> pointMap = new TreeMap<>();
        String name = code;
        // 全量历史按配置的跨度分段请求，避免单次请求超出接口返回上限；一次查询内跨度固定
        int chunkDays = HistoryChunkWindow.resolveChunkDays(startDate, endDate, chunkWindow.getChunkDays());
        for (LocalDate chunkStart = startDate; !chunkStart.isAfter(endDate); ) {
            if (Thread.currentThread().isInterrupted()) {
                throw new SyncTaskCancelledException("历史行情同步已取消");
            }
            LocalDate chunkEnd = HistoryChunkWindow.segmentEnd(chunkStart, endDate, chunkDays);
            JsonNode root = fetch(dataKey, chunkStart, chunkEnd);
            if (root.path("code").asInt(-1) != 0) {
                throw new BizException("历史行情服务返回错误：" + root.path("msg").asText("未知错误"));
            }
            JsonNode data = root.path("data").path(dataKey);
            if (data.isMissingNode() || data.isNull()) {
                throw new BizException("历史行情服务未找到股票代码 " + code + "，请确认代码正确且股票已上市");
            }
            JsonNode quote = data.path("qt").path(dataKey);
            if (quote.isArray() && quote.size() > 1 && !quote.get(1).asText().isBlank()) {
                name = quote.get(1).asText();
            }
            JsonNode rows = data.path("qfqday");
            if (rows.isArray()) {
                for (JsonNode row : rows) {
                    StockHistoryPoint point = parsePoint(row, code);
                    if (point != null) {
                        LocalDate date = LocalDate.parse(point.getDate());
                        if (!date.isBefore(startDate) && !date.isAfter(endDate)) {
                            pointMap.put(date, point);
                        }
                    }
                }
            } else {
                // 该时间段没有行情数据（如尚未完成上市），继续下一段
                log.debug("No day history rows for {} in {}-{}", code, chunkStart, chunkEnd);
            }
            chunkStart = chunkEnd.plusDays(1);
        }

        ArrayList<StockHistoryPoint> points = new ArrayList<>(pointMap.values());
        if (points.isEmpty()) {
            throw new BizException("历史行情服务在 " + startDate + " 至 " + endDate + " 没有返回可用的价格序列");
        }
        BigDecimal previousClose = null;
        for (StockHistoryPoint point : points) {
            BigDecimal changePercent = previousClose == null || previousClose.signum() == 0
                    ? BigDecimal.ZERO
                    : point.getClose().subtract(previousClose).multiply(BigDecimal.valueOf(100))
                            .divide(previousClose, 2, java.math.RoundingMode.HALF_UP);
            point.setChangePercent(changePercent);
            previousClose = point.getClose();
        }

        StockHistoryResponse response = new StockHistoryResponse();
        response.setCode(code);
        response.setName(name);
        response.setFrequency("day");
        response.setPoints(points);
        historyCacheService.save(code, name, points);
        return response;
    }

    private StockHistoryPoint parsePoint(JsonNode row, String code) {
        if (!row.isArray() || row.size() < 6) {
            return null;
        }
        try {
            StockHistoryPoint point = new StockHistoryPoint();
            point.setDate(row.get(0).asText());
            point.setOpen(new BigDecimal(row.get(1).asText()));
            point.setClose(new BigDecimal(row.get(2).asText()));
            point.setHigh(new BigDecimal(row.get(3).asText()));
            point.setLow(new BigDecimal(row.get(4).asText()));
            point.setVolume(new BigDecimal(row.get(5).asText()));
            LocalDate.parse(point.getDate());
            if (point.getClose().signum() <= 0) {
                log.warn("Skipping Tencent stock history row with a non-positive close for {}", code);
                return null;
            }
            return point;
        } catch (NumberFormatException | DateTimeParseException e) {
            log.warn("Skipping invalid Tencent stock history row for {}: {}", code, e.getMessage());
            return null;
        }
    }

    private JsonNode fetch(String dataKey, LocalDate startDate, LocalDate endDate) {
        boolean acquired = false;
        try {
            requestLimiter.acquire();
            acquired = true;
            String params = dataKey + ",day," + startDate + "," + endDate + ",320,qfq";
            String url = historyUrl + "?param=" + URLEncoder.encode(params, StandardCharsets.UTF_8);
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(15))
                    .header("Referer", "https://gu.qq.com/")
                    .header("User-Agent", "Mozilla/5.0")
                    .header("Accept", "application/json, text/plain, */*")
                    .GET()
                    .build();
            HttpResponse<String> response = sendWithRetry(request);
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new BizException("历史行情服务暂不可用，HTTP " + response.statusCode()
                        + "，已自动重试仍被限流，请稍后再试或调大请求间隔");
            }
            JsonNode root = OBJECT_MAPPER.readTree(response.body());
            if (root == null || !root.isObject()) {
                throw new BizException("历史行情服务返回了无效数据");
            }
            return root;
        } catch (IOException e) {
            log.warn("Tencent stock history request failed: {}", e.getMessage());
            throw new BizException("历史行情服务连接失败，请稍后重试");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SyncTaskCancelledException("历史行情查询被中断，请稍后重试");
        } catch (IllegalArgumentException e) {
            throw new BizException("历史行情服务地址或股票代码无效");
        } finally {
            if (acquired) {
                requestLimiter.release();
            }
        }
    }

    /**
     * 连续请求可能被对端限流（HTTP 429/5xx），按指数退避自动重试；
     * 重试等待期间收到中断（任务取消）立即停止。
     */
    private HttpResponse<String> sendWithRetry(HttpRequest request) throws IOException, InterruptedException {
        for (int attempt = 0; ; attempt++) {
            HttpResponse<String> response = HTTP_CLIENT.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (HistoryHttpRetry.isTransient(response.statusCode()) && attempt < HistoryHttpRetry.MAX_RETRIES) {
                long waitMillis = HistoryHttpRetry.backoffMillis(attempt);
                log.warn("Tencent stock history service throttled with HTTP {}, retrying {}/{} after {}ms",
                        response.statusCode(), attempt + 1, HistoryHttpRetry.MAX_RETRIES, waitMillis);
                Thread.sleep(waitMillis);
                continue;
            }
            return response;
        }
    }

    private String marketCode(String code) {
        if (code == null || !code.matches("\\d{6}")) {
            throw new BizException("股票代码必须为 6 位数字");
        }
        char first = code.charAt(0);
        if (first == '6') {
            return "sh";
        }
        if (first == '0' || first == '1' || first == '2' || first == '3') {
            return "sz";
        }
        if (first == '4' || first == '8' || first == '9') {
            return "bj";
        }
        throw new BizException("暂不支持该证券市场的代码");
    }
}
