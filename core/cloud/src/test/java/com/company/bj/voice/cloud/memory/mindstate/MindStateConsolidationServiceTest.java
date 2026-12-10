package com.company.bj.voice.cloud.memory.mindstate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.company.bj.voice.cloud.memory.MemoryScope;
import com.company.bj.voice.cloud.memory.ScopeResolver;
import com.company.bj.voice.cloud.memory.intent.FallbackIntentReasoner;
import com.company.bj.voice.cloud.memory.intent.IntentReasoner;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 离线提炼固化行为守护 —— 落库、溯源、幂等与失败降级。
 *
 * <p>提炼经 {@link MindStateExtractor} 调用意图推理器：需要先有一条可用状态
 * 作为依据（冷启动无状态时推理返回空）。测试先种入一条状态再提炼。
 */
class MindStateConsolidationServiceTest {

    private static final long NOW = 10_000L;

    @Test
    @DisplayName("提炼后状态落库且溯源双向可查")
    void extractionWritesStatesAndLinksProvenance() {
        Fixture fixture = new Fixture(new FallbackIntentReasoner());
        fixture.seed();
        MindStateConsolidationService service = fixture.service();

        MindStateConsolidationService.ConsolidationOutcome outcome = fixture.inScope(() ->
                service.consolidate("用户最近总说睡不着，挺焦虑的", "evidence-1",
                        "tenant-1", "alice"));

        assertTrue(outcome.statesExtracted() > 0, "应至少提炼出一条状态");
        fixture.inScope(() -> {
            List<MindStateEntry> states = fixture.store.byDimension("emotion");
            assertFalse(states.isEmpty());
            for (MindStateEntry state : states) {
                if (!state.id().equals("seed-1")) {
                    assertTrue(fixture.provenance.evidenceIdsOf(state.id())
                            .contains("evidence-1"), "新状态应链回证据");
                }
            }
        });
    }

    @Test
    @DisplayName("同一证据重复提炼幂等，不产生重复状态")
    void extractionIsIdempotent() {
        Fixture fixture = new Fixture(new FallbackIntentReasoner());
        fixture.seed();
        MindStateConsolidationService service = fixture.service();

        fixture.inScope(() -> service.consolidate("用户最近总说睡不着，挺焦虑的",
                "evidence-1", "tenant-1", "alice"));
        int afterFirst = fixture.inScope(() -> fixture.store.byDimension("emotion").size());
        fixture.inScope(() -> service.consolidate("用户最近总说睡不着，挺焦虑的",
                "evidence-1", "tenant-1", "alice"));
        int afterSecond = fixture.inScope(() -> fixture.store.byDimension("emotion").size());

        assertEquals(afterFirst, afterSecond, "重复提炼不得新增状态");
    }

    @Test
    @DisplayName("推理器异常时返回降级结果而不抛出")
    void extractionFailureDoesNotThrow() {
        IntentReasoner broken = (context, persona, states, now) -> {
            throw new IllegalStateException("model unavailable");
        };
        Fixture fixture = new Fixture(broken);
        fixture.seed();

        MindStateConsolidationService.ConsolidationOutcome outcome = fixture.inScope(() ->
                fixture.service().consolidate("随便聊聊", "evidence-9",
                        "tenant-1", "alice"));

        assertTrue(outcome.degraded(), "失败必须显式标记降级");
        assertEquals(0, outcome.statesExtracted());
    }

    @Test
    @DisplayName("未来时间戳的候选被治理闸拒绝")
    void futureCandidatesAreRejectedByGuard() {
        Fixture fixture = new Fixture(new FallbackIntentReasoner());
        // 种入未来状态，提炼时候选时间戳取 nowSupplier（NOW），
        // 但种子状态 createdAt 在未来 —— 推理器时间截断后无依据，提炼为空。
        fixture.inScope(() -> fixture.store.upsert(new MindStateEntry("seed-future",
                "tenant-1", "alice", "emotion", "焦虑", 0.8, NOW + 999_999, false)));

        MindStateConsolidationService.ConsolidationOutcome outcome = fixture.inScope(() ->
                fixture.service().consolidate("用户很焦虑", "evidence-f",
                        "tenant-1", "alice"));

        assertEquals(0, outcome.statesExtracted());
    }

    /** 测试夹具：作用域、存储、溯源与被测服务。 */
    private static final class Fixture {
        private final ScopeResolver resolver = new ScopeResolver();
        private final MindStateGuardTest.InMemoryMindStateStore delegate =
                new MindStateGuardTest.InMemoryMindStateStore();
        private final ScopedMindStateStore store =
                new ScopedMindStateStore(delegate, resolver);
        private final MindStateGuardTest.InMemoryProvenanceStore provenanceDelegate =
                new MindStateGuardTest.InMemoryProvenanceStore();
        private final ScopedProvenanceStore provenance =
                new ScopedProvenanceStore(provenanceDelegate, resolver, store);
        private final IntentReasoner reasoner;

        Fixture(IntentReasoner reasoner) {
            this.reasoner = reasoner;
        }

        void seed() {
            inScope(() -> store.upsert(new MindStateEntry("seed-1", "tenant-1", "alice",
                    "emotion", "近期焦虑", 0.8, 1_000L, false)));
        }

        MindStateConsolidationService service() {
            MindStateExtractor extractor = new MindStateExtractor(
                    reasoner, store, provenance, () -> NOW);
            MindStateGuardChain guards = new MindStateGuardChain(List.of(
                    new TimeCutoffGuard(() -> NOW),
                    new RoleVisibilityGuard(
                            new java.util.HashSet<>(MindStateDimension.labels()))));
            return new MindStateConsolidationService(extractor, store, provenance, guards);
        }

        <T> T inScope(java.util.function.Supplier<T> action) {
            return resolver.withScopeResult(
                    new MemoryScope("tenant-1", "alice"), action);
        }

        void inScope(Runnable action) {
            resolver.withScope(new MemoryScope("tenant-1", "alice"), action);
        }
    }
}
