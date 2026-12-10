package com.company.bj.voice.cloud.eval;

import com.company.bj.voice.cloud.memory.MemoryScope;
import com.company.bj.voice.cloud.memory.ScopeResolver;
import com.company.bj.voice.cloud.memory.companion.SemanticFingerprint;
import com.company.bj.voice.cloud.memory.intent.IntentReasoner;
import com.company.bj.voice.cloud.memory.intent.ReasonedIntent;
import com.company.bj.voice.cloud.memory.mindstate.MindStateDimension;
import com.company.bj.voice.cloud.memory.mindstate.MindStateEntry;
import com.company.bj.voice.cloud.memory.mindstate.MindStateStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * 心智状态情境化运用打分器 —— 度量「先想再搜」是否想起了正确状态。
 *
 * <p>两阶段形态与 {@link MemoryRecallScorer} 一致：先把样本写入评测专用作用域
 * 并清空上一轮残留，再逐条用问句经意图推理取依据状态，依据中含期望内容即
 * {@code APPLIED}。问句与记忆原文刻意不同表述，否则测的是字符串相等。
 */
public class MindStateScorer implements EvalExecutor.Scorer {

    /** 命中标记。 */
    public static final String APPLIED = "APPLIED";

    /** 未命中标记。 */
    public static final String MISSED = "MISSED";

    /** 评测专用作用域租户。 */
    public static final String EVAL_TENANT_ID = "evaluation";

    /** 评测专用作用域主体。 */
    public static final String EVAL_OWNER_KEY = "evaluation";

    private final MindStateStore store;
    private final IntentReasoner reasoner;
    private final ScopeResolver resolver;
    private final LongSupplier nowSupplier;
    private final MemoryScope evalScope;

    /**
     * 构造打分器。
     *
     * @param store 心智状态存储
     * @param reasoner 意图推理器
     * @param resolver 作用域解析器
     * @param nowSupplier 当前时刻来源
     * @throws IllegalArgumentException 依赖为 null 时抛出
     */
    public MindStateScorer(MindStateStore store, IntentReasoner reasoner,
            ScopeResolver resolver, LongSupplier nowSupplier) {
        if (store == null || reasoner == null || resolver == null || nowSupplier == null) {
            throw new IllegalArgumentException("心智状态打分器依赖不能为空");
        }
        this.store = store;
        this.reasoner = reasoner;
        this.resolver = resolver;
        this.nowSupplier = nowSupplier;
        this.evalScope = MemoryScope.of(EVAL_TENANT_ID, EVAL_OWNER_KEY);
    }

    /** 返回评测专用作用域。 */
    public MemoryScope evalScope() {
        return evalScope;
    }

    /**
     * 写入全部样本的心智状态并清空上一轮残留。
     *
     * @param dataset 评测集
     * @return 写入条数
     */
    public int prepare(EvalDataset dataset) {
        List<EvalSample> samples = dataset.samplesOf(EvalDimension.MIND_STATE);
        return resolver.withScopeResult(evalScope, () -> {
            store.deleteAll();
            int written = 0;
            int index = 0;
            for (EvalSample sample : samples) {
                String dimension = sample.metadata() == null ? null
                        : sample.metadata().get("dimension");
                if (dimension == null || dimension.isBlank()) {
                    dimension = MindStateDimension.EMOTION.label();
                }
                store.upsert(new MindStateEntry("eval-state-" + index++,
                        evalScope.tenantId(), evalScope.ownerKey(), dimension,
                        sample.corpusOrInput(), 0.9, nowSupplier.getAsLong(), false));
                written++;
            }
            return written;
        });
    }

    @Override
    public String score(EvalSample sample) {
        return resolver.withScopeResult(evalScope, () -> scoreInScope(sample));
    }

    /** 在评测作用域内打分。 */
    private String scoreInScope(EvalSample sample) {
        String expected = sample.expectedContentOrNull() != null
                ? sample.expectedContentOrNull() : sample.corpusOrInput();
        List<MindStateEntry> states = allStates();
        Optional<ReasonedIntent> intent = reasoner.reason(sample.input(), null, states,
                nowSupplier.getAsLong());
        if (intent.isEmpty()) {
            return MISSED;
        }
        for (MindStateEntry state : states) {
            if (intent.get().basisStateIds().contains(state.id())
                    && SemanticFingerprint.equivalent(state.value(), expected)) {
                return APPLIED;
            }
        }
        return MISSED;
    }

    /** 汇总当前作用域全部维度的活跃状态。 */
    private List<MindStateEntry> allStates() {
        List<MindStateEntry> all = new ArrayList<>();
        for (MindStateDimension dimension : MindStateDimension.values()) {
            all.addAll(store.byDimension(dimension.label()));
        }
        return all;
    }

    @Override
    public Set<String> vocabulary() {
        return Set.of(APPLIED, MISSED, EvalExecutor.NON_APPLICABLE);
    }
}
