package com.company.bj.voice.cloud.eval;

import com.company.bj.voice.cloud.memory.companion.SemanticFingerprint;
import com.company.bj.voice.cloud.memory.mindstate.MindStateDimension;
import com.company.bj.voice.cloud.memory.mindstate.MindStateEntry;
import com.company.bj.voice.cloud.memory.mindstate.MindStateStore;
import java.util.List;
import java.util.Set;

/**
 * 消融打分器 —— 同一评测集跑完整路径与关闭意图推理两遍并输出差值。
 *
 * <p>消融（ablation）是「先想再搜」是否承重的判据：去掉意图后直接拿用户原话
 * 与状态取值做等价匹配，问句与原文不同表述时必然大量落空。
 * 完整路径显著高于消融路径，才证明结构化意图的检索增量真实存在。
 */
public class MindStateAblationScorer implements EvalExecutor.Scorer {

    private final MindStateScorer full;
    private final MindStateStore store;

    /**
     * 构造消融打分器。
     *
     * @param full 完整路径打分器（须已 prepare）
     * @param store 评测作用域内的心智状态存储（须与 full 使用同一作用域解析语境）
     * @throws IllegalArgumentException 依赖为 null 时抛出
     */
    public MindStateAblationScorer(MindStateScorer full, MindStateStore store) {
        if (full == null || store == null) {
            throw new IllegalArgumentException("消融打分器依赖不能为空");
        }
        this.full = full;
        this.store = store;
    }

    @Override
    public String score(EvalSample sample) {
        return full.score(sample);
    }

    @Override
    public Set<String> vocabulary() {
        return full.vocabulary();
    }

    /**
     * 关闭意图推理的基线打分：用户原话与状态取值语义等价才算命中。
     *
     * @param sample 评测样本
     * @return {@code APPLIED} 或 {@code MISSED}
     */
    public String scoreWithoutIntent(EvalSample sample) {
        String expected = sample.expectedContentOrNull() != null
                ? sample.expectedContentOrNull() : sample.corpusOrInput();
        for (MindStateDimension dimension : MindStateDimension.values()) {
            for (MindStateEntry state : store.byDimension(dimension.label())) {
                if (SemanticFingerprint.equivalent(state.value(), expected)
                        && SemanticFingerprint.equivalent(sample.input(), state.value())) {
                    return MindStateScorer.APPLIED;
                }
            }
        }
        return MindStateScorer.MISSED;
    }

    /**
     * 计算消融差值：完整路径命中率减去关闭意图路径命中率。
     *
     * @param dataset 评测集（须已 prepare 到同一存储）
     * @return 差值记录
     */
    public AblationDelta compare(EvalDataset dataset) {
        List<EvalSample> samples = dataset.samplesOf(EvalDimension.MIND_STATE);
        if (samples.isEmpty()) {
            return new AblationDelta(0, 0, 0, 0.0);
        }
        int fullApplied = 0;
        int ablatedApplied = 0;
        for (EvalSample sample : samples) {
            if (MindStateScorer.APPLIED.equals(full.score(sample))) {
                fullApplied++;
            }
            if (MindStateScorer.APPLIED.equals(scoreWithoutIntent(sample))) {
                ablatedApplied++;
            }
        }
        double delta = (double) fullApplied / samples.size()
                - (double) ablatedApplied / samples.size();
        return new AblationDelta(fullApplied, ablatedApplied, samples.size(), delta);
    }

    /**
     * 消融结果。
     *
     * @param fullApplied 完整路径命中数
     * @param ablatedApplied 关闭意图命中数
     * @param total 样本数
     * @param delta 命中率差值
     */
    public record AblationDelta(int fullApplied, int ablatedApplied, int total,
            double delta) { }
}
