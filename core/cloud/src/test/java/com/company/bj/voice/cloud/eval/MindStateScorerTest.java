package com.company.bj.voice.cloud.eval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.company.bj.voice.cloud.memory.ScopeResolver;
import com.company.bj.voice.cloud.memory.intent.FallbackIntentReasoner;
import com.company.bj.voice.cloud.memory.mindstate.MindStateDimension;
import com.company.bj.voice.cloud.memory.mindstate.MindStateGuardTest;
import com.company.bj.voice.cloud.memory.mindstate.ScopedMindStateStore;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 心智状态打分器与消融守护：意图路径必须显著优于关闭意图的基线。 */
class MindStateScorerTest {

    private static final long NOW = 10_000L;

    private final ScopeResolver resolver = new ScopeResolver();
    private final ScopedMindStateStore store = new ScopedMindStateStore(
            new MindStateGuardTest.InMemoryMindStateStore(), resolver);
    private final MindStateScorer scorer = new MindStateScorer(
            store, new FallbackIntentReasoner(), resolver, () -> NOW);

    /** 三条样本覆盖情绪、信任、偏好三个维度，问句与原文不同表述。 */
    private EvalDataset dataset() {
        return new EvalDataset(List.of(
                EvalSample.withCorpus(EvalDimension.MIND_STATE,
                        "最近半夜总是醒来心里发慌", MindStateScorer.APPLIED, "近期失眠焦虑"),
                EvalSample.withCorpus(EvalDimension.MIND_STATE,
                        "掏心窝子跟你讲我最信你", MindStateScorer.APPLIED, "对助手逐渐建立信任"),
                EvalSample.withCorpus(EvalDimension.MIND_STATE,
                        "说话别啰嗦越短越好", MindStateScorer.APPLIED, "偏好简短直接的回答")));
    }

    @Test
    @DisplayName("同一评测集跑两次结果逐项相等")
    void scorerProducesReproducibleResult() {
        EvalDataset dataset = dataset();
        scorer.prepare(dataset);
        List<String> first = dataset.samples().stream().map(scorer::score).toList();
        scorer.prepare(dataset);
        List<String> second = dataset.samples().stream().map(scorer::score).toList();
        assertEquals(first, second);
    }

    @Test
    @DisplayName("评测前清空专用作用域，不残留上一轮状态")
    void scorerUsesDedicatedScopeAndClearsBeforeRun() {
        EvalDataset dataset = dataset();
        scorer.prepare(dataset);
        int first = resolver.withScopeResult(scorer.evalScope(),
                () -> store.byDimension(MindStateDimension.EMOTION.label()).size()
                        + store.byDimension(MindStateDimension.TRUST.label()).size()
                        + store.byDimension(MindStateDimension.PREFERENCE.label()).size());
        scorer.prepare(dataset);
        int second = resolver.withScopeResult(scorer.evalScope(),
                () -> store.byDimension(MindStateDimension.EMOTION.label()).size()
                        + store.byDimension(MindStateDimension.TRUST.label()).size()
                        + store.byDimension(MindStateDimension.PREFERENCE.label()).size());
        assertEquals(3, first);
        assertEquals(first, second, "每次评测前清空，写入条数应恒定");
    }

    @Test
    @DisplayName("消融：完整意图路径命中率高于关闭意图的基线")
    void ablationShowsIntentReasoningIsLoadBearing() {
        EvalDataset dataset = dataset();
        scorer.prepare(dataset);
        MindStateAblationScorer ablation = new MindStateAblationScorer(scorer, store);
        MindStateAblationScorer.AblationDelta delta = resolver.withScopeResult(
                scorer.evalScope(), () -> ablation.compare(dataset));
        assertTrue(delta.fullApplied() > delta.ablatedApplied(),
                "完整路径=" + delta.fullApplied() + " 消融=" + delta.ablatedApplied());
        assertTrue(delta.delta() > 0);
    }
}
