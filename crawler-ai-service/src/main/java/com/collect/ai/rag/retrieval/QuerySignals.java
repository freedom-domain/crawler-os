package com.collect.ai.rag.retrieval;

import java.util.List;

/**
 * Query 词面信号（意图识别的输入）。全部为确定性正则/词表判定，不依赖模型。
 *
 * @param charCount       去掉首尾空白后的字符数
 * @param quotedPhrases   引号（“” “ ” 「」 『』）内的短语，按原文保留，最多 8 条
 * @param identifiers     编号、版本号、URL、文件名、snake_case/kebab-case 标识符等高精 token，最多 8 条
 * @param codeLike        是否包含代码片段/SQL 等代码化表述
 * @param enumerationCue  是否命中列举/对比/汇总类线索词
 * @param definitionCue   是否命中释义/原理/原因类线索词
 * @param chitchatCue     是否为寒暄或能力询问类短问题
 * @param anaphoraCue     是否含指代词（它/这个/刚才…），说明需要结合对话历史改写
 */
public record QuerySignals(
        int charCount,
        List<String> quotedPhrases,
        List<String> identifiers,
        boolean codeLike,
        boolean enumerationCue,
        boolean definitionCue,
        boolean chitchatCue,
        boolean anaphoraCue) {

    /** 是否存在可供结构化/精确召回使用的高精信号 */
    public boolean hasExactSignals() {
        return !quotedPhrases.isEmpty() || !identifiers.isEmpty();
    }
}
