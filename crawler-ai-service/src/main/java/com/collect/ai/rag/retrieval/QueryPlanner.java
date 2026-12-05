package com.collect.ai.rag.retrieval;

import com.collect.ai.rag.config.RetrievalStrategyProperties;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 检索决策层：Query 意图识别 → 召回策略选择（是否混合检索、是否语义改写、是否精确召回）
 * → 动态 TopK（召回池放大系数）→ 加权 RRF 权重与单文档 chunk 下限。
 *
 * <p>全部基于确定性词面信号，不额外调用大模型，因此不增加首字等待时间且可单测；
 * 语义改写本身仍由聊天模型完成，此处只决定是否启用该路。</p>
 */
public final class QueryPlanner {

    private static final int MAX_PHRASES = 8;
    private static final int MAX_IDENTIFIERS = 8;

    private static final Pattern QUOTED_PHRASE = Pattern.compile(
            "“([^”\n]{2,60})”|\"([^\"]{2,60})\"|「([^」\n]{2,60})」|『([^』\n]{2,60})』|`([^`\n]{2,60})`");
    private static final Pattern URL = Pattern.compile(
            "(?i)https?://[^\\s，。；、,!?！？\"'（）()【】「」《>]+");
    private static final Pattern FILE_TOKEN = Pattern.compile(
            "(?i)\\b[a-z0-9_./-]+\\.(?:java|py|js|jsx|ts|tsx|vue|sql|ya?ml|json|xml|md|txt|sh|html|go|rs)\\b");
    private static final Pattern CODE_TOKEN = Pattern.compile(
            "[A-Za-z][A-Za-z0-9$]*(?:[._-][A-Za-z0-9$]+){1,}");
    private static final Pattern CODE_LIKE_QUERY = Pattern.compile(
            "```|\\b(?:select\\s+\\S+\\s+from|insert\\s+into|update\\s+\\S+\\s+set|delete\\s+from"
                    + "|class\\s+\\w+|interface\\s+\\w+|def\\s+\\w+|func\\s+\\w+|curl\\s+\\S+)\\b");

    private static final List<String> ENUMERATION_CUES = List.of(
            "哪些", "列举", "列出", "都有什么", "有哪些", "所有", "全部", "分别", "对比", "区别",
            "优缺点", "排名", "汇总", "统计", "几种", "几个", "清单", "枚举", "各有什么");
    private static final List<String> DEFINITION_CUES = List.of(
            "是什么", "什么是", "定义", "含义", "意思是", "怎么理解", "介绍", "概述", "原理",
            "为什么", "原因", "作用", "怎么用", "如何理解", "区别是什么");
    private static final List<String> ANAPHORA_CUES = List.of(
            "它", "他们", "这个", "那个", "这些", "那些", "上面", "刚才", "刚刚", "前面说的",
            "继续", "还有呢", "然后呢", "再说说", "别的呢", "其他呢");

    // 英文线索词用词边界正则匹配，避免子串误命中（playlist 含 list、compare 含 pare 等）
    private static final Pattern ENUMERATION_CUES_EN = Pattern.compile(
            "(?i)\\b(?:list|enumerate|all of|what are the|which of the|difference between|differences between"
                    + "|compare|comparison|summarize|summary of|ranking|overview of)\\b");
    private static final Pattern DEFINITION_CUES_EN = Pattern.compile(
            "(?i)\\b(?:what is|what are|meaning of|definition of|how does|how do|why is|why do"
                    + "|explain|describe|introduction to|principle of)\\b");

    /** 整体匹配才算寒暄/元问题，避免“你好，请问 xxx”这类带真实问题的句子被跳过检索 */
    private static final Pattern CHITCHAT = Pattern.compile(
            "(?i)^(?:你好|您好|哈喽|嗨|hi|hello|hey|hello?\\?|早上好|上午好|下午好|晚上好|在吗|在么"
                    + "|谢谢|多谢|感谢|thanks?|thank you|辛苦了|再见|拜拜|你是谁|你是什么|你叫什么(?:名字)?"
                    + "|你能(?:做|干)什么|你会(?:做|干)?什么|你能帮我做什么|自我介绍|help)$");

    private static final int CHITCHAT_MAX_CHARS = 24;

    private QueryPlanner() {
    }

    /** 提取词面信号（引号短语、编号/URL/标识符、列举与释义线索、寒暄与指代） */
    public static QuerySignals analyze(String question) {
        String text = question == null ? "" : question.trim();
        List<String> phrases = distinct(extract(text, QUOTED_PHRASE), MAX_PHRASES);
        List<String> identifiers = distinct(extractIdentifiers(text), MAX_IDENTIFIERS);
        String normalized = text.toLowerCase(Locale.ROOT);
        boolean codeLike = CODE_LIKE_QUERY.matcher(text).find();
        boolean chitchat = text.length() <= CHITCHAT_MAX_CHARS
                && CHITCHAT.matcher(normalizeForMatch(text)).matches();
        boolean enumeration = containsAny(normalized, ENUMERATION_CUES)
                || ENUMERATION_CUES_EN.matcher(text).find();
        boolean definition = containsAny(normalized, DEFINITION_CUES)
                || DEFINITION_CUES_EN.matcher(text).find();
        return new QuerySignals(
                text.length(),
                phrases,
                identifiers,
                codeLike,
                enumeration,
                definition,
                chitchat,
                containsAny(normalized, ANAPHORA_CUES));
    }

    /** 意图 + 策略决策。{@link RetrievalStrategyProperties#isEnabled()} 为 false 时退化为固定混合策略。 */
    public static RetrievalPlan plan(String question, RetrievalStrategyProperties properties) {
        return plan(question, properties, properties.isEnabled());
    }

    /**
     * 意图 + 策略决策。
     *
     * @param adaptive 是否启用决策层（调用方按「请求显式指定优先于服务端配置」计算）。
     *                 false 时退回固定混合策略：仍走向量 + 关键词（+ 语义改写/精确匹配）混合召回，
     *                 不做意图判定、不放大召回池、不抬升单文档 chunk 上限、不跳过寒暄检索
     */
    public static RetrievalPlan plan(String question, RetrievalStrategyProperties properties, boolean adaptive) {
        return plan(question, properties, adaptive, null);
    }

    /**
     * 意图 + 策略决策，支持请求手动指定意图（聊天窗齿轮“召回意图”）。
     *
     * @param forcedIntent 非空时跳过词面意图判定，直接按该意图选通道、定权重与召回池，
     *                     并视为本次启用决策层（即使服务端 {@code enabled=false} 或本次选了固定混合）；
     *                     指定为 CHITCHAT 时即使服务端未开启“寒暄跳过检索”也跳过检索
     */
    public static RetrievalPlan plan(String question, RetrievalStrategyProperties properties, boolean adaptive,
            QueryIntent forcedIntent) {
        QuerySignals signals = analyze(question);
        if (!adaptive && forcedIntent == null) {
            EnumSet<RecallRoute> routes = EnumSet.of(RecallRoute.VECTOR, RecallRoute.KEYWORD);
            if (properties.isSemanticRewrite()) routes.add(RecallRoute.SEMANTIC);
            if (properties.isStructuredRecall() && signals.hasExactSignals()) {
                routes.add(RecallRoute.STRUCTURED);
            }
            Map<RecallRoute, Double> weights = new LinkedHashMap<>();
            routes.forEach(route -> weights.put(route, 1.0));
            return new RetrievalPlan(QueryIntent.GENERAL, false, routes, weights, 100, 0,
                    signals.quotedPhrases(), signals.identifiers(),
                    properties.isEnabled()
                            ? "本次请求关闭检索决策层，沿用固定混合召回"
                            : "服务端检索决策层开关关闭，沿用固定混合召回");
        }

        QueryIntent intent = forcedIntent != null ? forcedIntent : intentOf(signals);
        EnumSet<RecallRoute> routes = EnumSet.of(RecallRoute.VECTOR);
        if (properties.isKeywordRecall()) routes.add(RecallRoute.KEYWORD);
        boolean semanticRewrite = properties.isSemanticRewrite() && intent != QueryIntent.EXACT_LOOKUP;
        if (semanticRewrite) routes.add(RecallRoute.SEMANTIC);
        boolean structured = properties.isStructuredRecall() && signals.hasExactSignals();
        if (structured) routes.add(RecallRoute.STRUCTURED);

        Map<RecallRoute, Double> weights = weightsFor(intent);
        if (structured) {
            // 引号短语/编号/URL 属于高精信号：无论主意图是什么都抬升精确与关键词路权重
            weights.merge(RecallRoute.STRUCTURED, 1.8, Math::max);
            weights.merge(RecallRoute.KEYWORD, 1.2, Math::max);
        }

        boolean skipRetrieval = intent == QueryIntent.CHITCHAT
                && (properties.isChitchatSkipRetrieval() || forcedIntent == QueryIntent.CHITCHAT);
        if (skipRetrieval) routes.clear();

        int poolPercent = switch (intent) {
            case CHITCHAT -> 100;
            case EXACT_LOOKUP -> 120;
            case AGGREGATE -> 200;
            case CONCEPT -> 150;
            case GENERAL -> 150;
        };
        int chunkFloor = intent == QueryIntent.AGGREGATE
                ? Math.max(0, properties.getAggregateChunksPerDocument()) : 0;
        if (forcedIntent != null) {
            return new RetrievalPlan(intent, skipRetrieval, routes, weights, poolPercent, chunkFloor,
                    signals.quotedPhrases(), signals.identifiers(),
                    "按请求指定意图 " + intent.getLabel() + "："
                            + signalSummary(signals, routes));
        }
        return new RetrievalPlan(intent, skipRetrieval, routes, weights, poolPercent, chunkFloor,
                signals.quotedPhrases(), signals.identifiers(), reason(intent, signals, routes));
    }

    private static QueryIntent intentOf(QuerySignals signals) {
        if (signals.chitchatCue()) return QueryIntent.CHITCHAT;
        if (signals.enumerationCue()) return QueryIntent.AGGREGATE;
        if (signals.hasExactSignals() || signals.codeLike()) return QueryIntent.EXACT_LOOKUP;
        if (signals.definitionCue()) return QueryIntent.CONCEPT;
        return QueryIntent.GENERAL;
    }

    private static Map<RecallRoute, Double> weightsFor(QueryIntent intent) {
        Map<RecallRoute, Double> weights = new LinkedHashMap<>();
        switch (intent) {
            case EXACT_LOOKUP -> {
                weights.put(RecallRoute.VECTOR, 1.0);
                weights.put(RecallRoute.SEMANTIC, 0.8);
                weights.put(RecallRoute.KEYWORD, 1.4);
                weights.put(RecallRoute.STRUCTURED, 2.0);
            }
            case AGGREGATE -> {
                weights.put(RecallRoute.VECTOR, 1.15);
                weights.put(RecallRoute.SEMANTIC, 1.0);
                weights.put(RecallRoute.KEYWORD, 1.15);
                weights.put(RecallRoute.STRUCTURED, 0.9);
            }
            case CONCEPT -> {
                weights.put(RecallRoute.VECTOR, 1.25);
                weights.put(RecallRoute.SEMANTIC, 1.1);
                weights.put(RecallRoute.KEYWORD, 0.85);
                weights.put(RecallRoute.STRUCTURED, 0.7);
            }
            default -> {
                weights.put(RecallRoute.VECTOR, 1.1);
                weights.put(RecallRoute.SEMANTIC, 1.0);
                weights.put(RecallRoute.KEYWORD, 1.0);
                weights.put(RecallRoute.STRUCTURED, 1.3);
            }
        }
        return weights;
    }

    private static String reason(QueryIntent intent, QuerySignals signals, EnumSet<RecallRoute> routes) {
        return intent.getLabel() + "：" + signalSummary(signals, routes);
    }

    private static String signalSummary(QuerySignals signals, EnumSet<RecallRoute> routes) {
        List<String> parts = new ArrayList<>();
        if (signals.chitchatCue()) parts.add("命中寒暄/元问题");
        if (signals.enumerationCue()) parts.add("命中列举/汇总线索");
        if (signals.hasExactSignals()) {
            parts.add("含精确信号 " + (signals.quotedPhrases().isEmpty() ? "" : "短语" + signals.quotedPhrases())
                    + (signals.identifiers().isEmpty() ? "" : " 标识" + signals.identifiers()));
        }
        if (signals.definitionCue()) parts.add("命中释义/原因线索");
        if (signals.anaphoraCue()) parts.add("含指代词需结合对话改写");
        parts.add("召回通道 " + routes.stream().map(RecallRoute::getCode).toList());
        return String.join("；", parts);
    }

    private static List<String> extract(String text, Pattern pattern) {
        List<String> values = new ArrayList<>();
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            for (int group = 1; group <= matcher.groupCount(); group++) {
                String value = matcher.group(group);
                if (value != null && !value.isBlank()) {
                    values.add(value.trim());
                    break;
                }
            }
        }
        return values;
    }

    /** 编号/URL/文件名/代码标识符：先取 URL 与文件名，再补齐其它标识符，落在 URL 区间内的不重复计入 */
    private static List<String> extractIdentifiers(String text) {
        List<String> values = new ArrayList<>();
        List<int[]> spans = new ArrayList<>();
        for (Pattern pattern : List.of(URL, FILE_TOKEN, CODE_TOKEN)) {
            Matcher matcher = pattern.matcher(text);
            while (matcher.find()) {
                String value = matcher.group().trim();
                if (value.isBlank()) continue;
                if (spans.stream().anyMatch(span -> matcher.start() >= span[0] && matcher.end() <= span[1])) {
                    continue;
                }
                spans.add(new int[]{matcher.start(), matcher.end()});
                values.add(value);
            }
        }
        return values;
    }

    private static List<String> distinct(List<String> values, int limit) {
        List<String> result = new ArrayList<>();
        for (String value : values) {
            if (result.contains(value)) continue;
            result.add(value);
            if (result.size() == limit) break;
        }
        return result;
    }

    private static boolean containsAny(String text, List<String> cues) {
        return cues.stream().anyMatch(text::contains);
    }

    /** 去掉标点与空白后再匹配寒暄整句，兼容“你好呀！”“Hello?”等写法 */
    private static String normalizeForMatch(String text) {
        StringBuilder builder = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            if (Character.isLetterOrDigit(c)) builder.append(Character.toLowerCase(c));
        }
        return builder.toString();
    }
}
