package com.company.bj.voice.cloud.memory.intent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.company.bj.voice.cloud.memory.mindstate.MindStateEntry;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 意图推理器的行为守护。
 *
 * <p><b>它防的是什么缺陷</b>：
 * 意图推理有三处容易「看起来能跑、实际有害」的地方：
 * <ol>
 *   <li><b>时间截断被跳过</b> —— 未来的状态被当成依据，
 *       而意图已经在驱动检索，错的东西已经生效；</li>
 *   <li><b>模型输出被直接透传</b> —— 散文当成了意图概述，
 *       下游拿到一条看似正常、实则未经结构化的意图；</li>
 *   <li><b>冷启动时编一条无依据的意图</b> —— 而无依据的意图
 *       在契约层本应<b>不可表示</b>。</li>
 * </ol>
 */
class IntentReasonerTest {

    /** 当前时刻（epoch 毫秒）。 */
    private static final long NOW = 1_700_000_000_000L;

    /** 兜底推理器。 */
    private final FallbackIntentReasoner fallback = new FallbackIntentReasoner();

    @Test
    @DisplayName("兜底推理产出结构完整的意图并标记为降级")
    void fallbackProducesStructuredIntent() {
        Optional<ReasonedIntent> produced = fallback.reason(
                "用户说最近总是睡不好，工作压力很大",
                "温柔的陪伴者",
                List.of(state("state-1", "emotion", "焦虑", 0.8, NOW - 1000L)),
                NOW);

        assertTrue(produced.isPresent(), "有可用状态时必须产出意图");
        ReasonedIntent intent = produced.get();
        assertFalse(intent.intentSummary().isBlank(), "意图概述不得为空");
        assertFalse(intent.retrievalKeywords().isEmpty(), "检索关键词不得为空");
        assertFalse(intent.basisStateIds().isEmpty(), "依据状态标识不得为空");
        assertTrue(intent.degraded(), "兜底路径必须标记为降级 —— 否则下游无法区分");
    }

    @Test
    @DisplayName("晚于当前时刻的状态不作为依据")
    void basisStateIdsExcludeFutureStates() {
        Optional<ReasonedIntent> produced = fallback.reason(
                "用户问起上周的项目",
                null,
                List.of(
                        state("state-past", "emotion", "焦虑", 0.8, NOW - 1000L),
                        state("state-future", "emotion", "平静", 0.9, NOW + 60_000L)),
                NOW);

        assertTrue(produced.isPresent());
        assertTrue(produced.get().basisStateIds().contains("state-past"),
                "过去的状态必须作为依据");
        assertFalse(produced.get().basisStateIds().contains("state-future"),
                "未来的状态不得作为依据 —— 未来的判断会污染按时间排序的推理");
    }

    @Test
    @DisplayName("无可用状态时返回空意图而不是无依据的意图")
    void noStatesMeansNoIntent() {
        Optional<ReasonedIntent> produced = fallback.reason(
                "用户问起上周的项目", null, List.of(), NOW);

        assertTrue(produced.isEmpty(),
                "冷启动时宁可无意图，也不要编一条无依据的意图");
    }

    @Test
    @DisplayName("全部状态都在未来时同样返回空意图")
    void onlyFutureStatesMeansNoIntent() {
        Optional<ReasonedIntent> produced = fallback.reason(
                "用户问起上周的项目",
                null,
                List.of(state("state-future", "emotion", "平静", 0.9, NOW + 60_000L)),
                NOW);

        assertTrue(produced.isEmpty(), "时间截断后无可用依据时必须返回空");
    }

    @Test
    @DisplayName("模型调用失败时降级而不抛异常")
    void llmReasonerFallsBackWhenModelFails() {
        LlmIntentReasoner reasoner = new LlmIntentReasoner(
                prompt -> {
                    throw new IllegalStateException("模型服务不可用");
                },
                "test-model");

        Optional<ReasonedIntent> produced = reasoner.reason(
                "用户说最近总是睡不好",
                null,
                List.of(state("state-1", "emotion", "焦虑", 0.8, NOW - 1000L)),
                NOW);

        assertTrue(produced.isPresent(),
                "模型抖动时整条链路仍应能继续 —— 意图推理只是检索前的加成");
        assertTrue(produced.get().degraded(), "降级事实必须标记在意图上");
        assertFalse(produced.get().intentSummary().isBlank(), "降级意图的概述不得为空");
    }

    @Test
    @DisplayName("模型输出合法 JSON 时解析出结构化意图")
    void llmReasonerParsesStructuredOutput() {
        LlmIntentReasoner reasoner = new LlmIntentReasoner(
                prompt -> "{\"intentSummary\":\"想起用户的失眠经历\","
                        + "\"retrievalKeywords\":[\"失眠\",\"压力\"],"
                        + "\"basisStateIds\":[\"state-1\"]}",
                "test-model");

        Optional<ReasonedIntent> produced = reasoner.reason(
                "用户说最近总是睡不好",
                null,
                List.of(state("state-1", "emotion", "焦虑", 0.8, NOW - 1000L)),
                NOW);

        assertTrue(produced.isPresent());
        ReasonedIntent intent = produced.get();
        assertEquals("想起用户的失眠经历", intent.intentSummary());
        assertEquals(List.of("失眠", "压力"), intent.retrievalKeywords());
        assertEquals(List.of("state-1"), intent.basisStateIds());
        assertFalse(intent.degraded(), "正常路径不得标记为降级");
    }

    @Test
    @DisplayName("模型输出散文时不直接透传而是降级")
    void llmReasonerRejectsNonStructuredOutput() {
        LlmIntentReasoner reasoner = new LlmIntentReasoner(
                prompt -> "我觉得此刻应该关心一下用户的睡眠情况。",
                "test-model");

        Optional<ReasonedIntent> produced = reasoner.reason(
                "用户说最近总是睡不好",
                null,
                List.of(state("state-1", "emotion", "焦虑", 0.8, NOW - 1000L)),
                NOW);

        assertTrue(produced.isPresent());
        ReasonedIntent intent = produced.get();
        assertTrue(intent.degraded(), "散文输出必须走降级路径");
        assertFalse(intent.retrievalKeywords().isEmpty(),
                "降级意图的检索关键词仍须非空 —— 下游要靠它检索");
        assertFalse(intent.basisStateIds().isEmpty(), "降级意图的依据仍须非空");
    }

    @Test
    @DisplayName("模型输出缺少依据时降级")
    void llmReasonerRejectsIntentWithoutBasis() {
        LlmIntentReasoner reasoner = new LlmIntentReasoner(
                prompt -> "{\"intentSummary\":\"想起睡眠\","
                        + "\"retrievalKeywords\":[\"失眠\"],"
                        + "\"basisStateIds\":[]}",
                "test-model");

        Optional<ReasonedIntent> produced = reasoner.reason(
                "用户说最近总是睡不好",
                null,
                List.of(state("state-1", "emotion", "焦虑", 0.8, NOW - 1000L)),
                NOW);

        assertTrue(produced.isPresent());
        assertTrue(produced.get().degraded(), "缺少依据的模型输出必须降级");
    }

    @Test
    @DisplayName("意图拒绝空依据")
    void reasonedIntentRejectsEmptyBasis() {
        assertThrows(IllegalArgumentException.class,
                () -> new ReasonedIntent("意图", List.of("关键词"), List.of(), false),
                "无依据的意图在契约层不可表示");
    }

    @Test
    @DisplayName("意图拒绝空关键词与空白概述")
    void reasonedIntentRejectsInvalidFields() {
        assertThrows(IllegalArgumentException.class,
                () -> new ReasonedIntent("  ", List.of("关键词"), List.of("state-1"), false),
                "意图概述为空白时必须拒绝");
        assertThrows(IllegalArgumentException.class,
                () -> new ReasonedIntent("意图", List.of(), List.of("state-1"), false),
                "检索关键词为空时必须拒绝");
    }

    @Test
    @DisplayName("模型推理器在无可用依据时不调用模型")
    void llmReasonerSkipsModelWhenNoBasis() {
        AtomicInteger invocations = new AtomicInteger();
        LlmIntentReasoner reasoner = new LlmIntentReasoner(
                prompt -> {
                    invocations.incrementAndGet();
                    return "{\"intentSummary\":\"x\",\"retrievalKeywords\":[\"k\"],"
                            + "\"basisStateIds\":[\"state-1\"]}";
                },
                "test-model");

        Optional<ReasonedIntent> produced = reasoner.reason(
                "用户问起上周的项目", null, List.of(), NOW);

        assertTrue(produced.isEmpty());
        assertEquals(0, invocations.get(),
                "无可用依据时不得调用模型 —— 调了也只会让模型编一个无依据的意图");
    }

    /**
     * 构造一条心智状态记录。
     *
     * @param id         状态标识
     * @param dimension  维度标签
     * @param value      取值
     * @param confidence 置信度
     * @param createdAt  创建时间戳
     * @return 记录
     */
    private static MindStateEntry state(
            String id, String dimension, String value, double confidence, long createdAt) {
        return new MindStateEntry(
                id, "tenant-1", "alice", dimension, value, confidence, createdAt, false);
    }
}
