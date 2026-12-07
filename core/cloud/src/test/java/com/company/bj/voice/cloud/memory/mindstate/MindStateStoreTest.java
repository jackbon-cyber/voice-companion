package com.company.bj.voice.cloud.memory.mindstate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.company.bj.voice.cloud.memory.MemoryScope;
import com.company.bj.voice.cloud.memory.ScopeResolver;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 心智状态存储的行为守护。
 *
 * <p><b>它防的是什么缺陷</b>：
 * 心智状态与长期记忆是两种不同的东西 —— 前者存推断，后者存事实。
 * 一旦实现时把二者混同，最典型的症状是
 * <b>「同一条判断被反复写入，活跃记录越来越多」</b> ——
 * 而召回时同一个判断会刷屏，且没有任何报错。
 */
class MindStateStoreTest {

    /** 作用域解析器。 */
    private final ScopeResolver scopeResolver = new ScopeResolver();

    /** 底层存储。 */
    private final InMemoryStore store = new InMemoryStore();

    /** 被测的作用域包装。 */
    private final ScopedMindStateStore mindStates =
            new ScopedMindStateStore(store, scopeResolver);

    @Test
    @DisplayName("同维度同值的两次写入只保留一条活跃记录，取值为第二次")
    void upsertBySameDimensionValueUpdatesInsteadOfDuplicating() {
        scopeResolver.withScope(new MemoryScope("tenant-1", "alice"), () -> {
            mindStates.upsert(entry("state-1", "emotion", "焦虑", 0.8, 1000L));
            mindStates.upsert(entry("state-2", "emotion", "焦虑", 0.9, 2000L));
        });

        scopeResolver.withScope(new MemoryScope("tenant-1", "alice"), () -> {
            List<MindStateEntry> found = mindStates.byDimension("emotion");
            assertEquals(1, found.size(), "同维度同值的两次写入不得产生两条活跃记录");
            assertEquals(0.9, found.get(0).confidence(), "取值必须是第二次写入的");
            assertEquals(2000L, found.get(0).createdAt(), "时间戳必须是第二次写入的");
        });
    }

    @Test
    @DisplayName("语义等价的表述命中同一条记录")
    void semanticallyEquivalentValuesShareOneRecord() {
        scopeResolver.withScope(new MemoryScope("tenant-1", "alice"), () -> {
            mindStates.upsert(entry("state-1", "preference", "喜欢简短回答。", 0.8, 1000L));
            mindStates.upsert(entry("state-2", "preference", "喜欢简短回答", 0.8, 2000L));
        });

        scopeResolver.withScope(new MemoryScope("tenant-1", "alice"), () ->
            assertEquals(1, mindStates.byDimension("preference").size(),
                    "标点差异不应产生两条记录 —— 否则召回时同一判断会刷屏"));
    }

    @Test
    @DisplayName("归档后的状态不再出现在活跃列表，但仍可追溯")
    void archivedStateRemainsTraceable() {
        scopeResolver.withScope(new MemoryScope("tenant-1", "alice"), () -> {
            mindStates.upsert(entry("state-1", "emotion", "焦虑", 0.8, 1000L));
            assertTrue(mindStates.archive("state-1"));
        });

        scopeResolver.withScope(new MemoryScope("tenant-1", "alice"), () -> {
            assertTrue(mindStates.byDimension("emotion").isEmpty(),
                    "归档后不得再出现在活跃列表");
            assertEquals(1, mindStates.archived(10).size(),
                    "归档后必须仍可追溯 —— 审计与纠错都依赖它");
        });
    }

    @Test
    @DisplayName("纠正把状态标记为已纠正")
    void correctMarksTheEntry() {
        scopeResolver.withScope(new MemoryScope("tenant-1", "alice"), () -> {
            mindStates.upsert(entry("state-1", "emotion", "焦虑", 0.8, 1000L));
            assertTrue(mindStates.correct("state-1", "user"));
        });

        scopeResolver.withScope(new MemoryScope("tenant-1", "alice"), () -> {
            Optional<MindStateEntry> found = mindStates.find("state-1");
            assertTrue(found.isPresent());
            assertTrue(found.get().corrected(), "纠正后必须标记为已纠正");
        });
    }

    @Test
    @DisplayName("删除当前作用域下的全部状态")
    void deleteAllRemovesEverything() {
        scopeResolver.withScope(new MemoryScope("tenant-1", "alice"), () -> {
            mindStates.upsert(entry("state-1", "emotion", "焦虑", 0.8, 1000L));
            mindStates.upsert(entry("state-2", "trust", "信任", 0.7, 1000L));
            assertTrue(mindStates.deleteAll());
        });

        scopeResolver.withScope(new MemoryScope("tenant-1", "alice"), () -> {
            assertTrue(mindStates.byDimension("emotion").isEmpty());
            assertTrue(mindStates.byDimension("trust").isEmpty());
        });
    }

    @Test
    @DisplayName("切换主体后读不到前一主体的记录（失败路径）")
    void scopeIsEnforcedWithoutCallerParameter() {
        scopeResolver.withScope(new MemoryScope("tenant-1", "alice"), () ->
                mindStates.upsert(entry("state-1", "emotion", "焦虑", 0.8, 1000L)));

        scopeResolver.withScope(new MemoryScope("tenant-1", "bob"), () -> {
            assertTrue(mindStates.byDimension("emotion").isEmpty(),
                    "换主体后不得读到前一主体的状态 —— 隔离是结构性保证，不靠调用方自觉");
            assertTrue(mindStates.find("state-1").isEmpty(),
                    "换主体后不得读到前一主体的状态");
        });
    }

    @Test
    @DisplayName("归档与纠正越权状态时直接失败（失败路径）")
    void mutatingForeignStateFails() {
        scopeResolver.withScope(new MemoryScope("tenant-1", "alice"), () ->
                mindStates.upsert(entry("state-1", "emotion", "焦虑", 0.8, 1000L)));

        scopeResolver.withScope(new MemoryScope("tenant-1", "bob"), () -> {
            assertThrows(IllegalArgumentException.class, () -> mindStates.archive("state-1"),
                    "越权归档必须失败 —— 静默成功会让调用方以为改掉了，实际改的是别人的状态");
            assertThrows(IllegalArgumentException.class, () -> mindStates.correct("state-1", "user"),
                    "越权纠正必须失败");
        });
    }

    @Test
    @DisplayName("无活动作用域时直接拒绝（失败路径）")
    void noActiveScopeIsRejected() {
        assertThrows(IllegalStateException.class, () -> mindStates.byDimension("emotion"),
                "无活动作用域时必须拒绝 —— 退化成默认作用域会让调用方静默读到别人的数据");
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
    private static MindStateEntry entry(
            String id, String dimension, String value, double confidence, long createdAt) {
        return new MindStateEntry(
                id, "tenant-1", "alice", dimension, value, confidence, createdAt, false);
    }

    /**
     * 进程内的底层心智状态存储 —— 只用于验证作用域包装的行为。
     */
    private static final class InMemoryStore implements MindStateStore {

        /** 状态标识 → 记录。 */
        private final Map<String, MindStateEntry> entries = new LinkedHashMap<>();

        /** 归档的状态标识 → 记录。 */
        private final Map<String, MindStateEntry> archivedEntries = new LinkedHashMap<>();

        @Override
        public MindStateEntry upsert(MindStateEntry entry) {
            // 幂等键 = 作用域 + 维度 + 取值语义指纹 ——
            // 同键的写入更新既有记录而非新增。
            String key = ScopedMindStateStore.idempotencyKey(entry);
            for (Map.Entry<String, MindStateEntry> candidate : entries.entrySet()) {
                if (ScopedMindStateStore.idempotencyKey(candidate.getValue()).equals(key)) {
                    entries.put(candidate.getKey(), entry);
                    return entry;
                }
            }
            entries.put(entry.id(), entry);
            return entry;
        }

        @Override
        public List<MindStateEntry> byDimension(String dimension) {
            List<MindStateEntry> found = new ArrayList<>();
            for (MindStateEntry entry : entries.values()) {
                if (entry.dimension().equals(dimension)) {
                    found.add(entry);
                }
            }
            return List.copyOf(found);
        }

        @Override
        public Optional<MindStateEntry> find(String id) {
            MindStateEntry found = entries.get(id);
            if (found == null) {
                found = archivedEntries.get(id);
            }
            return Optional.ofNullable(found);
        }

        @Override
        public List<MindStateEntry> archived(int topK) {
            List<MindStateEntry> all = new ArrayList<>(archivedEntries.values());
            return List.copyOf(all.subList(0, Math.min(topK, all.size())));
        }

        @Override
        public boolean archive(String id) {
            MindStateEntry removed = entries.remove(id);
            if (removed == null) {
                return false;
            }
            archivedEntries.put(id, removed);
            return true;
        }

        @Override
        public boolean correct(String id, String correctedBy) {
            MindStateEntry existing = entries.get(id);
            if (existing == null) {
                return false;
            }
            entries.put(id, new MindStateEntry(
                    existing.id(),
                    existing.tenantId(),
                    existing.ownerKey(),
                    existing.dimension(),
                    existing.value(),
                    existing.confidence(),
                    existing.createdAt(),
                    true));
            return true;
        }

        @Override
        public boolean deleteAll() {
            boolean had = !entries.isEmpty() || !archivedEntries.isEmpty();
            entries.clear();
            archivedEntries.clear();
            return had;
        }
    }
}
