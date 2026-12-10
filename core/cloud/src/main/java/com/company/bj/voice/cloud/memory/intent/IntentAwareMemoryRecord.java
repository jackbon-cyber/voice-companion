package com.company.bj.voice.cloud.memory.intent;

import com.company.bj.voice.cloud.memory.ScoredMemoryRecord;
import java.util.List;
import java.util.Optional;

/**
 * 意图感知的记忆条目 —— 在带得分的记忆记录上，附加「它凭什么被召回」。
 *
 * <p><b>为什么要新增包装类型而不改 {@link ScoredMemoryRecord}</b>：
 * {@code ScoredMemoryRecord} 是既有契约，被
 * {@code MemoryGroundedReplyService} 与评测打分器共同使用 ——
 * 改它的签名会让所有既有调用方一起改。
 * 而「意图标识与依据状态标识」是<b>意图驱动召回这条新路径</b>
 * 才有的信息，挂在既有类型上会让那条路径之外的人也要面对它。
 *
 * <p><b>它解决的是什么问题</b>：
 * 召回结果里的每一条都必须能回答「为什么被召回」。
 * 答案有两种形态 ——
 * <b>原始证据</b>（被检索命中）与<b>心智状态</b>（作为意图依据被提权）。
 * 这两者必须<b>可区分</b>：把它们混为一谈，
 * 上层就无法区分「这是用户说过的事实」与「这是系统对用户的推断」——
 * 而后者的置信度只有 0.8，它不该被当成事实陈述。
 *
 * @param record            带得分的记忆记录
 * @param intentSummary     产出该次召回的意图概述
 * @param basisStateIds     该条目对应的依据状态标识；原始证据为空
 * @param promotedByIntent  是否因命中意图依据而被提权
 */
public record IntentAwareMemoryRecord(
        ScoredMemoryRecord record,
        String intentSummary,
        List<String> basisStateIds,
        boolean promotedByIntent) {

    /**
     * 规范化构造 —— 依据标识去空白保序。
     *
     * @param record            带得分的记忆记录
     * @param intentSummary     产出该次召回的意图概述
     * @param basisStateIds     该条目对应的依据状态标识
     * @param promotedByIntent  是否因命中意图依据而被提权
     */
    public IntentAwareMemoryRecord {
        basisStateIds = basisStateIds == null ? List.of() : List.copyOf(basisStateIds);
    }

    /**
     * 判断该条目是否为<b>原始证据</b>。
     *
     * <p><b>原始证据</b>：被检索直接命中的历史交互事实 ——
     * 它是用户<b>确实说过</b>的内容，可以当事实陈述。
     *
     * @return 是原始证据返回 {@code true}
     */
    public boolean evidenceEntry() {
        return basisStateIds.isEmpty();
    }

    /**
     * 判断该条目是否为<b>心智状态</b>条目。
     *
     * @return 是心智状态条目返回 {@code true}
     */
    public boolean mindStateEntry() {
        return !basisStateIds.isEmpty();
    }

    /**
     * 返回条目标识。
     *
     * @return 条目标识
     */
    public String id() {
        return record.id();
    }

    /**
     * 返回条目正文。
     *
     * @return 正文
     */
    public String content() {
        return record.content();
    }

    /**
     * 返回检索得分。
     *
     * @return 得分
     */
    public double score() {
        return record.score();
    }

    /**
     * 提取正文列表。
     *
     * @param entries 意图感知条目列表
     * @return 正文列表
     */
    public static List<String> contentsOf(List<IntentAwareMemoryRecord> entries) {
        return entries == null
                ? List.of()
                : entries.stream().map(IntentAwareMemoryRecord::content).toList();
    }

    /**
     * 提取原始证据条目的正文列表。
     *
     * @param entries 意图感知条目列表
     * @return 原始证据正文列表
     */
    public static List<String> evidenceContentsOf(List<IntentAwareMemoryRecord> entries) {
        if (entries == null) {
            return List.of();
        }
        return entries.stream()
                .filter(IntentAwareMemoryRecord::evidenceEntry)
                .map(IntentAwareMemoryRecord::content)
                .toList();
    }

    /**
     * 找出得分最高的一条。
     *
     * @param entries 意图感知条目列表
     * @return 得分最高的一条；没有时为空
     */
    public static Optional<IntentAwareMemoryRecord> best(List<IntentAwareMemoryRecord> entries) {
        if (entries == null || entries.isEmpty()) {
            return Optional.empty();
        }
        return entries.stream()
                .max((left, right) -> Double.compare(left.score(), right.score()));
    }
}
