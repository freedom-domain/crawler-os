package com.collect.finance.service;

/**
 * 历史行情/净值接口的瞬时故障重试策略：连续请求被对端限流时常表现为
 * HTTP 429 或 5xx（如腾讯行情 501），按指数退避自动重试通常可恢复。
 */
final class HistoryHttpRetry {

    /** 首次请求之外的最大重试次数。 */
    static final int MAX_RETRIES = 2;
    /** 首次重试等待毫秒数，之后每次翻倍。 */
    static final long BASE_BACKOFF_MILLIS = 2000L;

    private HistoryHttpRetry() {
    }

    static boolean isTransient(int statusCode) {
        return statusCode == 429 || statusCode >= 500;
    }

    static long backoffMillis(int attempt) {
        return BASE_BACKOFF_MILLIS << attempt;
    }
}
