package com.company.bj.voice.cloud.memory.intent;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 结构化意图 —— 检索的输入。
 *
 * <p><b>它是「先想再搜」里「想」的产物</b>：
 * 检索的输入不再��用户原话，而是这条意图。
 * 去掉这一步，情境化运用效果从 59.0% 掉到 29.7%。
 *
 * <p><b>字段与底座契约逐字一致</b>：
 * 字段名与顺序必须与底座 {@code ReasonedIntent} 完全相同，
 * 由 {@code MindStateContractAlignmentTest} 守住。
 *
 * @param intentSummary     意图摘要 —— 一句话说明此刻需要什么证据
 * @param retrievalKeywords 检索关键词
 * @param basisStateIds     意图所依据的心智状态标识
 * @param degraded          是否走了降级路径
 */
public record ReasonedIntent(
        String intentSummary,
        List<String> retrievalKeywords,
        List<String> basisStateIds,
        boolean degraded) {

    /**
     * 规范化构造 —— 拒绝无依据的意图。
     *
     * <p><b>为什么空依据必须不可表示</b>：
     * 无依据的意图就是<b>凭空猜测</b>，而它会被当作「推理结果」喂进检索 ——
     * 检索越认真，错得越离谱。
     * 更糟的是，「有依据但依据是编的」在下游<b>看不出来</b> ——
     * 而「没有依据」至少能被拒绝。
     *
     * @param intentSummary     意图摘要；不可为空白
     * @param retrievalKeywords 检索关键词；不可为空
     * @param basisStateIds     依据状态标识；不可为空
     * @param degraded          是否走了降级路径
     * @throws IllegalArgumentException 意图概述为空白、关键词为空或依据为空时抛出
     */
    public ReasonedIntent {
        if (intentSummary == null || intentSummary.isBlank()) {
            throw new IllegalArgumentException("意图概述不能为空");
        }
        retrievalKeywords = normalizeList(retrievalKeywords);
        if (retrievalKeywords.isEmpty()) {
            throw new IllegalArgumentException("检索关键词不能为空");
        }
        basisStateIds = normalizeList(basisStateIds);
        if (basisStateIds.isEmpty()) {
            throw new IllegalArgumentException(
                    "意图必须标注依据的状态标识 —— 无依据的意图不得产出");
        }
    }

    /**
     * 规范化列表 —— 去空白、去重复、保序。
     *
     * @param values 原始列表；不可为 {@code null}
     * @return 规范化后的列表
     * @throws IllegalArgumentException 列表为 {@code null} 时抛出
     */
    private static List<String> normalizeList(List<String> values) {
        if (values == null) {
            throw new IllegalArgumentException("列表不能为空");
        }
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                normalized.add(value.trim());
            }
        }
        return List.copyOf(new ArrayList<>(normalized));
    }
}
