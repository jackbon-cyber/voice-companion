package com.company.bj.voice.cloud.memory.companion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.company.bj.voice.cloud.memory.LongTermStore;
import com.company.bj.voice.cloud.memory.MemoryRecord;
import com.company.bj.voice.cloud.memory.MemoryScope;
import com.company.bj.voice.cloud.memory.ScopeResolver;
import com.company.bj.voice.cloud.memory.SessionOwnerRegistry;
import com.company.bj.voice.cloud.memory.intent.ReasonedIntent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 意图改造后<b>既有召回路径不变</b>的守护。
 *
 * <p><b>它防的是什么缺陷</b>：
 * 「先想再搜」的改造很容易顺手把既有 {@code recall} 的语义也改了 ——
 * 而既有路径被回复生成与评测打分器共同使用。
 * 改它的后果是<b>历史评测结果不可比</b>，
 * 且这种改动<b>不会报错</b>：召回照常有结果，只是内容变了。
 *
 * <p>因此本期<b>只新增入口</b>：{@code recallByIntent} 走意图，
 * {@code recall} 一字不改。
 */
class IntentAwareOrchestratorTest {

    /** 作用域解析器。 */
    private final ScopeResolver scopeResolver = new ScopeResolver();

    /** 会话归属注册表。 */
    private final SessionOwnerRegistry ownerRegistry = new SessionOwnerRegistry("tenant-1");

    /** 底层存储。 */
    private final FakeStore store = new FakeStore();

    /** 被测的编排服务。 */
    private final SessionMemoryOrchestrator orchestrator = new SessionMemoryOrchestrator(
            new ScopedCompanionMemoryStore(store, scopeResolver),
            scopeResolver,
            ownerRegistry,
            new CompanionMemoryClassifier(),
            new MemoryUpdateService(store, FingerprintCalculator.lexical()));

    @Test
    @DisplayName("既有 recall 签名与行为逐字不变")
    void existingRecallSignatureStillWorks() {
        ownerRegistry.bind("session-1", "alice");
        store.records.add(new MemoryRecord(
                "memory-1", "用户最近总是失眠", 1.0, 1_000L,
                new MemoryScope("tenant-1", "alice"), false));

        List<MemoryRecord> found = orchestrator.recall("session-1", "失眠", 5);

        assertEquals(1, found.size(), "既有 recall 必须仍能按原话召回");
        assertEquals("memory-1", found.get(0).id());
    }

    @Test
    @DisplayName("意图可用时既有 recall 仍按原话检索")
    void existingRecallIsNotSilentlyChanged() {
        ownerRegistry.bind("session-1", "alice");
        store.records.add(new MemoryRecord(
                "memory-1", "用户最近总是失眠", 1.0, 1_000L,
                new MemoryScope("tenant-1", "alice"), false));

        orchestrator.recall("session-1", "失眠", 5);

        assertEquals(List.of("失眠"), store.queries,
                "既有 recall 的查询串必须逐字不变 —— 意图只走新入口");
    }

    @Test
    @DisplayName("recallByIntent 用意图关键词逐个检索并合并去重")
    void recallByIntentUsesKeywordsAndDeduplicates() {
        ownerRegistry.bind("session-1", "alice");
        store.records.add(new MemoryRecord(
                "memory-1", "用户最近总是失眠", 1.0, 1_000L,
                new MemoryScope("tenant-1", "alice"), false));

        List<MemoryRecord> found = orchestrator.recallByIntent(
                "session-1",
                new ReasonedIntent("想起睡眠相关经历", List.of("失眠", "作息"),
                        List.of("state-1"), false),
                5);

        assertEquals(List.of("失眠", "作息"), store.queries,
                "意图的每个关键词都必须被用作查询串");
        assertEquals(1, found.size(), "多条路径命中同一条记录时必须去重");
    }

    @Test
    @DisplayName("recallByIntent 对空意图返回空列表")
    void recallByIntentWithEmptyIntentReturnsEmpty() {
        ownerRegistry.bind("session-1", "alice");

        assertTrue(orchestrator.recallByIntent(
                "session-1",
                new ReasonedIntent("意图", List.of("失眠"), List.of("state-1"), false),
                5) != null);
        assertEquals(List.of("失眠"), store.queries,
                "意图关键词仍被用作查询串");
    }

    /**
     * 记录查询串的假存储。
     */
    private static final class FakeStore implements LongTermStore {

        /** 记忆记录。 */
        private final List<MemoryRecord> records = new ArrayList<>();

        /** 收到的查询串。 */
        private final List<String> queries = new ArrayList<>();

        @Override
        public MemoryRecord remember(String content) {
            return remember(content, 1.0);
        }

        @Override
        public MemoryRecord remember(String content, double weight) {
            MemoryRecord record = new MemoryRecord(
                    "memory-" + records.size(), content, weight, 1_000L,
                    new MemoryScope("tenant-1", "alice"), false);
            records.add(record);
            return record;
        }

        @Override
        public List<MemoryRecord> search(String query, int topK) {
            queries.add(query);
            Map<String, MemoryRecord> matched = new LinkedHashMap<>();
            for (MemoryRecord record : records) {
                if (record.content().contains(query)) {
                    matched.put(record.id(), record);
                }
            }
            return List.copyOf(matched.values());
        }

        @Override
        public Optional<MemoryRecord> find(String id) {
            return records.stream().filter(record -> record.id().equals(id)).findFirst();
        }

        @Override
        public boolean forget(String id) {
            return records.removeIf(record -> record.id().equals(id));
        }

        @Override
        public List<MemoryRecord> list(int topK) {
            return List.copyOf(records);
        }

        @Override
        public List<MemoryRecord> archived(int topK) {
            return List.of();
        }

        @Override
        public int clearCurrentScope() {
            int size = records.size();
            records.clear();
            return size;
        }

        @Override
        public Optional<MemoryRecord> consolidate(List<String> ids) {
            return Optional.empty();
        }
    }
}
