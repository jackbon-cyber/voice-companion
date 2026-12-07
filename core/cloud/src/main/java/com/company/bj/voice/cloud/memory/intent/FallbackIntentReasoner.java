package com.company.bj.voice.cloud.memory.intent;

import com.company.bj.voice.cloud.memory.mindstate.MindStateEntry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 规则兜底的意图推理器 —— 模型不可用时接管。
 *
 * <p><b>它的产出是「结构完整但依据简化」的意图</b>：
 * 关键词从当前上下文里切出来，意图概述用固定模板拼，
 * 依据取最近的几条心智状态。
 * 它比模型推理<b>弱</b>，但它<b>不是半成品</b> ——
 * 下游拿到的仍是字段齐全、依据合法的意图，
 * 且 {@code degraded} 为 {@code true}，降级事实会随意图一路走到下游。
 *
 * <p><b>为什么时间截断在这里也做一遍</b>：
 * 时间截断是<b>纪律</b>，不是某个实现的特性 ——
 * 降级路径若绕过它，就出现了「模型路径安全、兜底路径不安全」的口子。
 * 而且兜底路径是<b>最常走</b>的那条（模型抖动时），
 * 纪律在它上面失效等于纪律不存在。
 */
public class FallbackIntentReasoner implements IntentReasoner {

    /** 检索关键词数量上限。 */
    public static final int MAX_KEYWORDS = 8;

    /** 依据状态数量上限。 */
    public static final int MAX_BASIS_STATES = 3;

    /** 关键词最小长度 —— 短于此的片段多为虚词。 */
    private static final int MIN_KEYWORD_LENGTH = 2;

    /** 意图概述中上下文摘要的最大长度。 */
    private static final int MAX_SUMMARY_CONTEXT_LENGTH = 40;

    @Override
    public Optional<ReasonedIntent> reason(
            String currentContext,
            String persona,
            List<MindStateEntry> accessibleStates,
            long nowMillis) {
        if (currentContext == null) {
            throw new IllegalArgumentException("当前对话上下文不能为空");
        }
        if (accessibleStates == null) {
            throw new IllegalArgumentException("可访问的心智状态不能为空");
        }

        // 时间截断在构造意图之前 —— 不依赖模型自觉，也不依赖调用方自觉。
        List<MindStateEntry> usable = usableStates(accessibleStates, nowMillis);
        if (usable.isEmpty()) {
            // 没有合法依据 ⇒ 没有意图，而不是「无依据的意图」。
            return Optional.empty();
        }

        List<String> keywords = extractKeywords(currentContext);
        if (keywords.isEmpty()) {
            // 关键词为空 ⇒ 意图不可表示（构造器会拒绝空关键词）。
            // 这种情况意味着上下文里没有任何可检索的内容 ——
            // 与其编一个关键词，不如不产出意图。
            return Optional.empty();
        }

        List<String> basis = new ArrayList<>();
        for (int index = 0; index < Math.min(usable.size(), MAX_BASIS_STATES); index++) {
            basis.add(usable.get(index).id());
        }

        return Optional.of(new ReasonedIntent(
                buildSummary(currentContext),
                keywords,
                basis,
                true));
    }

    /**
     * 筛出发生时间不晚于「此刻」的状态。
     *
     * @param states     全部可访问状态
     * @param nowMillis  当前时刻
     * @return 发生时间不晚于 {@code nowMillis} 的状态；按发生时间倒序
     */
    private static List<MindStateEntry> usableStates(
            List<MindStateEntry> states, long nowMillis) {
        List<MindStateEntry> usable = new ArrayList<>();
        for (MindStateEntry state : states) {
            if (state != null && state.createdAt() <= nowMillis) {
                usable.add(state);
            }
        }
        usable.sort(Comparator.comparingLong(MindStateEntry::createdAt).reversed());
        return usable;
    }

    /**
     * 从当前上下文里切出检索关键词。
     *
     * <p><b>切分规则</b>：按空白与标点切开，取长度不小于 2 的片段。
     * 中文没有词边界，因此这里取的是<b>片段</b>而非<b>词</b> ——
     * 兜底路径的定位是「保证有东西可用」，不是「分词质量高」。
     *
     * @param currentContext 当前对话上下文
     * @return 关键词列表；最多 {@value #MAX_KEYWORDS} 个
     */
    private static List<String> extractKeywords(String currentContext) {
        Set<String> keywords = new LinkedHashSet<>();
        for (String fragment : currentContext.split("[\\s\\p{Punct}，。！？、；：\\s]+")) {
            String trimmed = fragment.trim();
            if (trimmed.length() >= MIN_KEYWORD_LENGTH) {
                keywords.add(trimmed);
            }
            if (keywords.size() >= MAX_KEYWORDS) {
                break;
            }
        }
        return List.copyOf(keywords);
    }

    /**
     * 构造意图概述 —— 固定模板加上下文摘要。
     *
     * @param currentContext 当前对话上下文
     * @return 意图概述
     */
    private static String buildSummary(String currentContext) {
        String snippet = currentContext.strip();
        if (snippet.length() > MAX_SUMMARY_CONTEXT_LENGTH) {
            snippet = snippet.substring(0, MAX_SUMMARY_CONTEXT_LENGTH) + "…";
        }
        return "围绕当前上下文回想起相关经历：" + snippet;
    }
}
