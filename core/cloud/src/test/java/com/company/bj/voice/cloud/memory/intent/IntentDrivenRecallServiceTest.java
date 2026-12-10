package com.company.bj.voice.cloud.memory.intent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.company.bj.voice.cloud.memory.MemoryRecord;
import com.company.bj.voice.cloud.memory.MemoryScope;
import com.company.bj.voice.cloud.memory.ScoredMemoryRecord;
import com.company.bj.voice.cloud.memory.ScopeResolver;
import com.company.bj.voice.cloud.memory.SessionOwnerRegistry;
import com.company.bj.voice.cloud.memory.companion.CompanionMemoryClassifier;
import com.company.bj.voice.cloud.memory.companion.FingerprintCalculator;
import com.company.bj.voice.cloud.memory.companion.MemoryUpdateService;
import com.company.bj.voice.cloud.memory.companion.RecallFusion;
import com.company.bj.voice.cloud.memory.companion.ScopedCompanionMemoryStore;
import com.company.bj.voice.cloud.memory.companion.SessionMemoryOrchestrator;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 意图驱动召回的行为守护。
 *
 * <p><b>它防的是什么缺陷</b>：
 * 「先想再搜」的价值全部来自<b>检索输入被换成了意图</b>。
 * 若实现时把意图算出来却仍按用户原话检索，
 * 那整套架构就是<b>纯开销</b> —— 而这个缺陷<b>不会报错</b>：
 * 召回照常有结果，只是永远不是「按关系想起」的那条。
 */
class IntentDrivenRecallServiceTest {

    /** 用户原话。 */
    private static final String USER_TEXT = "最近老是睡不着";

    /** 意图的检索关键词 —— 与用户原话<b>刻意不同</b>。 */
    private static final List<String> INTENT_KEYWORDS = List.of("失眠", "作息");

    @Test
    @DisplayName("召回使用意图关键词而不是用户原话")
    void recallUsesIntentKeywordsNotUserText() {
        RecordingOrchestrator orchestrator = new RecordingOrchestrator();
        IntentDrivenRecallService service = new IntentDrivenRecallService(
                (context, persona, states, now) -> Optional.of(
                        new ReasonedIntent("想起失眠相关的经历", INTENT_KEYWORDS,
                                List.of("state-1"), false)),
                orchestrator,
                new RecallFusion());

        service.recall("session-1", USER_TEXT, 5);

        assertFalse(orchestrator.queries.isEmpty(), "意图路径必须真的发起检索");
        for (String query : orchestrator.queries) {
            assertNotEquals(USER_TEXT, query,
                    "意图路径不得按用户原话检索 —— 否则「先想再搜」只是纯开销");
        }
        assertTrue(orchestrator.queries.contains("失眠"),
                "意图的检索关键词必须被用作查询串");
    }

    @Test
    @DisplayName("意图不可用时回退到用户原话且回退被计数")
    void fallbackIsRecordedWhenIntentUnavailable() {
        RecordingOrchestrator orchestrator = new RecordingOrchestrator();
        IntentDrivenRecallService service = new IntentDrivenRecallService(
                (context, persona, states, now) -> Optional.empty(),
                orchestrator,
                new RecallFusion());

        IntentDrivenRecallService.RecallOutcome outcome = service.recall("session-1", USER_TEXT, 5);

        assertTrue(outcome.fallbackToUserText(), "无意图时必须显式回退");
        assertEquals(1L, service.fallbackCount(),
                "回退必须被计数 —— 否则「有多少对话真的走了意图」无从统计");
        assertEquals(List.of(USER_TEXT), orchestrator.queries,
                "回退时按用户原话检索，且行为与既有路径一致");
    }

    @Test
    @DisplayName("意图降级时同样回退且记录")
    void degradedIntentAlsoFallsBackAndRecords() {
        RecordingOrchestrator orchestrator = new RecordingOrchestrator();
        IntentDrivenRecallService service = new IntentDrivenRecallService(
                (context, persona, states, now) -> Optional.of(
                        new ReasonedIntent("降级意图", INTENT_KEYWORDS, List.of("state-1"), true)),
                orchestrator,
                new RecallFusion());

        IntentDrivenRecallService.RecallOutcome outcome = service.recall("session-1", USER_TEXT, 5);

        assertTrue(outcome.fallbackToUserText(), "降级意图必须回退");
        assertEquals(1L, service.fallbackCount(), "降级回退也必须被计数");
    }

    @Test
    @DisplayName("召回结果中的每条候选都可回溯到意图")
    void candidatesCarryIntentAndStateBasis() {
        RecordingOrchestrator orchestrator = new RecordingOrchestrator();
        orchestrator.results = List.of(
                scored("memory-1", "用户上周也说过失眠", 0.9),
                scored("state-1", "用户处于焦虑状态", 0.8));
        IntentDrivenRecallService service = new IntentDrivenRecallService(
                (context, persona, states, now) -> Optional.of(
                        new ReasonedIntent("想起焦虑相关的经历", INTENT_KEYWORDS,
                                List.of("state-1"), false)),
                orchestrator,
                new RecallFusion());

        IntentDrivenRecallService.RecallOutcome outcome = service.recall("session-1", USER_TEXT, 5);

        assertFalse(outcome.memories().isEmpty());
        for (IntentAwareMemoryRecord entry : outcome.memories()) {
            assertEquals("想起焦虑相关的经历", entry.intentSummary(),
                    "每条候选都必须带上产出它的意图 —— 否则「凭什么被召回」无从回答");
        }
    }

    @Test
    @DisplayName("原始证据与心智状态条目可区分")
    void evidenceAndStateAreDistinguishable() {
        RecordingOrchestrator orchestrator = new RecordingOrchestrator();
        orchestrator.results = List.of(
                scored("memory-1", "用户上周也说过失眠", 0.9),
                scored("state-1", "用户处于焦虑状态", 0.8));
        IntentDrivenRecallService service = new IntentDrivenRecallService(
                (context, persona, states, now) -> Optional.of(
                        new ReasonedIntent("想起焦虑相关的经历", INTENT_KEYWORDS,
                                List.of("state-1"), false)),
                orchestrator,
                new RecallFusion());

        IntentDrivenRecallService.RecallOutcome outcome = service.recall("session-1", USER_TEXT, 5);

        long evidenceCount = outcome.memories().stream()
                .filter(IntentAwareMemoryRecord::evidenceEntry)
                .count();
        long stateCount = outcome.memories().stream()
                .filter(IntentAwareMemoryRecord::mindStateEntry)
                .count();
        assertEquals(1L, evidenceCount, "被检索命中的历史事实是原始证据");
        assertEquals(1L, stateCount, "命中意图依据的条目是心智状态 —— 两者必须可区分");
        assertEquals(List.of("memory-1"), outcome.evidenceCitations(),
                "引用来源只应包含原始证据 —— 心智状态是推断，不能当事实引用");
    }

    @Test
    @DisplayName("意图路径标记为 intentDriven，回退路径不是")
    void outcomeReportsWhetherIntentDriven() {
        RecordingOrchestrator orchestrator = new RecordingOrchestrator();
        IntentDrivenRecallService intentService = new IntentDrivenRecallService(
                (context, persona, states, now) -> Optional.of(
                        new ReasonedIntent("意图", INTENT_KEYWORDS, List.of("state-1"), false)),
                orchestrator,
                new RecallFusion());
        IntentDrivenRecallService fallbackService = new IntentDrivenRecallService(
                (context, persona, states, now) -> Optional.empty(),
                orchestrator,
                new RecallFusion());

        assertTrue(intentService.recall("session-1", USER_TEXT, 5).intentDriven());
        assertFalse(fallbackService.recall("session-1", USER_TEXT, 5).intentDriven());
    }

    /**
     * 构造一条带得分的记忆记录。
     *
     * @param id      记录标识
     * @param content 正文
     * @param score   得分
     * @return 带得分的记录
     */
    private static ScoredMemoryRecord scored(String id, String content, double score) {
        return new ScoredMemoryRecord(
                new MemoryRecord(id, content, 1.0, 1_000L,
                        new MemoryScope("tenant-1", "alice"), false),
                score);
    }

    /**
     * 记录查询串的假编排服务 —— 只观察召回路径，不做真实检索。
     */
    private static final class RecordingOrchestrator extends SessionMemoryOrchestrator {

        /** 收到的查询串。 */
        private final List<String> queries = new ArrayList<>();

        /** 返回的候选。 */
        private List<ScoredMemoryRecord> results = List.of();

        RecordingOrchestrator() {
            // 编排服务的构造器拒绝 null 依赖 ——
            // 这里传入真实但不被使用的实例，因为本假件只覆盖召回方法。
            super(
                    new ScopedCompanionMemoryStore(
                            new com.company.bj.voice.cloud.memory.LongTermStore() {
                                @Override
                                public MemoryRecord remember(String content) {
                                    throw new UnsupportedOperationException();
                                }

                                @Override
                                public MemoryRecord remember(String content, double weight) {
                                    throw new UnsupportedOperationException();
                                }

                                @Override
                                public List<MemoryRecord> search(String query, int topK) {
                                    return List.of();
                                }

                                @Override
                                public List<MemoryRecord> list(int topK) {
                                    return List.of();
                                }

                                @Override
                                public Optional<MemoryRecord> find(String id) {
                                    return Optional.empty();
                                }

                                @Override
                                public boolean forget(String id) {
                                    return false;
                                }

                                @Override
                                public List<MemoryRecord> archived(int topK) {
                                    return List.of();
                                }

                                @Override
                                public int clearCurrentScope() {
                                    return 0;
                                }

                                @Override
                                public Optional<MemoryRecord> consolidate(List<String> ids) {
                                    return Optional.empty();
                                }
                            },
                            new ScopeResolver()),
                    new ScopeResolver(),
                    new SessionOwnerRegistry("tenant-1"),
                    new CompanionMemoryClassifier(),
                    new MemoryUpdateService(
                            new com.company.bj.voice.cloud.memory.LongTermStore() {
                                @Override
                                public MemoryRecord remember(String content) {
                                    throw new UnsupportedOperationException();
                                }

                                @Override
                                public MemoryRecord remember(String content, double weight) {
                                    throw new UnsupportedOperationException();
                                }

                                @Override
                                public List<MemoryRecord> search(String query, int topK) {
                                    return List.of();
                                }

                                @Override
                                public List<MemoryRecord> list(int topK) {
                                    return List.of();
                                }

                                @Override
                                public Optional<MemoryRecord> find(String id) {
                                    return Optional.empty();
                                }

                                @Override
                                public boolean forget(String id) {
                                    return false;
                                }

                                @Override
                                public List<MemoryRecord> archived(int topK) {
                                    return List.of();
                                }

                                @Override
                                public int clearCurrentScope() {
                                    return 0;
                                }

                                @Override
                                public Optional<MemoryRecord> consolidate(List<String> ids) {
                                    return Optional.empty();
                                }
                            },
                            FingerprintCalculator.lexical()));
        }

        @Override
        public List<ScoredMemoryRecord> recallScored(
                String sessionId, String query, int limit) {
            queries.add(query);
            return results;
        }

        @Override
        public List<ScoredMemoryRecord> recallScoredByIntent(
                String sessionId, ReasonedIntent intent, int limit) {
            for (String keyword : intent.retrievalKeywords()) {
                queries.add(keyword);
            }
            return results;
        }
    }
}
