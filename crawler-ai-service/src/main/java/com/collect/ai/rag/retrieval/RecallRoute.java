package com.collect.ai.rag.retrieval;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;

/** 召回通道。每路独立检索，结果统一进入加权 RRF 融合。 */
public enum RecallRoute {

    /** 向量召回：原问题 embedding 的 cosine 检索 */
    VECTOR("vector"),

    /** 语义改写召回：聊天模型改写后的语义变体向量检索 */
    SEMANTIC("semantic"),

    /** 关键词召回：IK 分词 BM25（heading^3 / title^2 / content） */
    KEYWORD("keyword"),

    /** 结构化/精确召回：引号短语、编号、URL 等信号做短语级精确匹配 + 范围过滤 */
    STRUCTURED("structured");

    private final String code;

    RecallRoute(String code) {
        this.code = code;
    }

    public String getCode() {
        return code;
    }

    /** 按通道编码解析，未知编码忽略 */
    public static RecallRoute fromCode(String value) {
        if (value == null) return null;
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        for (RecallRoute route : values()) {
            if (route.code.equals(normalized)) return route;
        }
        return null;
    }

    /**
     * 解析请求级通道覆盖。
     *
     * @return null 表示未指定（由决策层按意图选择通道）；非 null（含空集）表示只允许这些通道
     */
    public static EnumSet<RecallRoute> parseRoutes(List<String> values) {
        if (values == null) return null;
        EnumSet<RecallRoute> routes = EnumSet.noneOf(RecallRoute.class);
        for (String value : values) {
            RecallRoute route = fromCode(value);
            if (route != null) routes.add(route);
        }
        return routes;
    }
}
