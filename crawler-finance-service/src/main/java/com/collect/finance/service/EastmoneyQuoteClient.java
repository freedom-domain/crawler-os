package com.collect.finance.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.collect.finance.config.HistoryRequestLimiter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * 东方财富 push2 行情接口客户端：仅用于查询上市日期（字段 f26，yyyyMMdd），
 * 场内基金/股票的 secid 拼装规则与历史行情接口一致。
 */
@Slf4j
@Component
public class EastmoneyQuoteClient {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Shanghai");
    private static final LocalDate EARLIEST_LISTING_DATE = LocalDate.of(1990, 12, 19);

    private final HistoryRequestLimiter requestLimiter;

    @Value("${investment.eastmoney-quote-url:https://push2.eastmoney.com/api/qt/stock/get}")
    private String quoteUrl;

    public EastmoneyQuoteClient(HistoryRequestLimiter requestLimiter) {
        this.requestLimiter = requestLimiter;
    }

    /**
     * 查询证券上市日期；接口未返回、数据非法或日期不合理时返回 null。
     * 线程被中断（同步任务取消）时抛 {@link SyncTaskCancelledException}。
     */
    public LocalDate getListingDate(String code) {
        if (code == null || !code.matches("\\d{6}")) {
            return null;
        }
        boolean acquired = false;
        try {
            requestLimiter.acquire();
            acquired = true;
            int market = code.startsWith("6") || code.startsWith("5") ? 1 : 0;
            String params = "secid=" + market + "." + code + "&fields=f26,f57,f58";
            HttpRequest request = HttpRequest.newBuilder(URI.create(quoteUrl + "?" + params))
                    .timeout(Duration.ofSeconds(10))
                    .header("Referer", "https://quote.eastmoney.com/")
                    .header("User-Agent", "Mozilla/5.0")
                    .header("Accept", "application/json, text/plain, */*")
                    .GET()
                    .build();
            HttpResponse<String> response = sendWithRetry(request);
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("Eastmoney quote request failed for {}: HTTP {}", code, response.statusCode());
                return null;
            }
            JsonNode root = OBJECT_MAPPER.readTree(response.body());
            JsonNode value = root.path("data").path("f26");
            if (value.isMissingNode() || value.isNull()) {
                return null;
            }
            String text = value.asText();
            if (!text.matches("\\d{8}")) {
                return null;
            }
            LocalDate date = LocalDate.parse(text, DateTimeFormatter.BASIC_ISO_DATE);
            if (date.isBefore(EARLIEST_LISTING_DATE) || date.isAfter(LocalDate.now(MARKET_ZONE))) {
                return null;
            }
            return date;
        } catch (IOException e) {
            log.warn("Eastmoney quote request failed for {}: {}", code, e.getMessage());
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SyncTaskCancelledException("行情查询被中断");
        } catch (IllegalArgumentException | DateTimeParseException e) {
            log.warn("Invalid Eastmoney quote response for {}: {}", code, e.getMessage());
            return null;
        } finally {
            if (acquired) {
                requestLimiter.release();
            }
        }
    }

    /**
     * 连续请求可能被对端限流（HTTP 429/5xx），按指数退避自动重试；
     * 重试等待期间收到中断（同步任务取消）立即停止。
     */
    private HttpResponse<String> sendWithRetry(HttpRequest request) throws IOException, InterruptedException {
        for (int attempt = 0; ; attempt++) {
            HttpResponse<String> response = HTTP_CLIENT.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (HistoryHttpRetry.isTransient(response.statusCode()) && attempt < HistoryHttpRetry.MAX_RETRIES) {
                long waitMillis = HistoryHttpRetry.backoffMillis(attempt);
                log.warn("Eastmoney quote service throttled with HTTP {}, retrying {}/{} after {}ms",
                        response.statusCode(), attempt + 1, HistoryHttpRetry.MAX_RETRIES, waitMillis);
                Thread.sleep(waitMillis);
                continue;
            }
            return response;
        }
    }
}
