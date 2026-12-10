package com.company.bj.voice.cloud.memory.mindstate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 四道治理闸的行为守护 —— 时间截断、角色可见、身份分离与闸链短路。
 */
public class MindStateGuardTest {

    private static final long NOW = 10_000L;

    @Test
    @DisplayName("时间截断拒绝未来状态，放行当下状态")
    void timeCutoffRejectsFutureState() {
        TimeCutoffGuard guard = new TimeCutoffGuard(() -> NOW);
        assertNull(guard.admit(entry("emotion", "焦虑", NOW + 1)));
        assertNotNull(guard.admit(entry("emotion", "焦虑", NOW)));
    }

    @Test
    @DisplayName("角色可见闸拒绝不可见维度")
    void roleVisibilityRejectsInvisibleDimension() {
        RoleVisibilityGuard guard = new RoleVisibilityGuard(Set.of("emotion", "trust"));
        assertNull(guard.admit(entry("preference", "喜欢简短回答", NOW)));
        assertNotNull(guard.admit(entry("trust", "信任助手", NOW)));
    }

    @Test
    @DisplayName("身份分离闸拒绝同时命中用户事实与角色扮演的内容")
    void identitySeparationRejectsMixedAttribution() {
        IdentitySeparationGuard guard = new IdentitySeparationGuard(
                Set.of("用户喜欢安静独处"), Set.of("用户喜欢安静独处"));
        assertNull(guard.admit(entry("preference", "用户喜欢安静独处", NOW)));
        assertNotNull(guard.admit(entry("preference", "用户喜欢热闹聚会", NOW)));
    }

    @Test
    @DisplayName("闸链依次施加，任一拒绝即整体拒绝")
    void chainAppliesAllGuards() {
        MindStateGuardChain chain = new MindStateGuardChain(List.of(
                new TimeCutoffGuard(() -> NOW),
                new RoleVisibilityGuard(Set.of("emotion"))));
        assertNull(chain.admit(entry("trust", "信任", NOW)));
        assertNull(chain.admit(entry("emotion", "焦虑", NOW + 100)));
        assertNotNull(chain.admit(entry("emotion", "焦虑", NOW)));
    }

    @Test
    @DisplayName("纠正入口标记纠正状态，删除后无残留")
    void correctionEntryPointMarksAndDeletes() {
        InMemoryMindStateStore store = new InMemoryMindStateStore();
        store.upsert(entry("emotion", "焦虑", NOW));
        CorrectionEntryPoint entryPoint =
                new CorrectionEntryPoint(store, new InMemoryProvenanceStore());
        assertTrue(entryPoint.correct("state-1", "user"));
        assertTrue(store.find("state-1").orElseThrow().corrected());
        assertTrue(entryPoint.deleteAll());
        assertTrue(store.find("state-1").isEmpty());
    }

    /**
     * 构造测试用状态（租户/主体固定，标识按维度派生）。
     */
    static MindStateEntry entry(String dimension, String value, long createdAt) {
        String id = "state-" + dimension.hashCode();
        if ("emotion".equals(dimension) && "焦虑".equals(value)) {
            id = "state-1";
        }
        return new MindStateEntry(id, "tenant-1", "alice", dimension, value, 0.8,
                createdAt, false);
    }

    /**
     * 进程内存储桩 —— 仅供闸与纠正入口测试。
     */
    public static final class InMemoryMindStateStore implements MindStateStore {
        private final java.util.Map<String, MindStateEntry> entries =
                new java.util.LinkedHashMap<>();

        @Override
        public MindStateEntry upsert(MindStateEntry e) {
            entries.put(e.id(), e);
            return e;
        }

        @Override
        public List<MindStateEntry> byDimension(String dimension) {
            return entries.values().stream()
                    .filter(e -> e.dimension().equals(dimension)).toList();
        }

        @Override
        public java.util.Optional<MindStateEntry> find(String id) {
            return java.util.Optional.ofNullable(entries.get(id));
        }

        @Override
        public List<MindStateEntry> archived(int topK) {
            return List.of();
        }

        @Override
        public boolean archive(String id) {
            return entries.remove(id) != null;
        }

        @Override
        public boolean correct(String id, String correctedBy) {
            MindStateEntry e = entries.get(id);
            if (e == null) {
                return false;
            }
            entries.put(id, new MindStateEntry(e.id(), e.tenantId(), e.ownerKey(),
                    e.dimension(), e.value(), e.confidence(), e.createdAt(), true));
            return true;
        }

        @Override
        public boolean deleteAll() {
            boolean had = !entries.isEmpty();
            entries.clear();
            return had;
        }
    }

    /** 溯源存储桩。 */
    public static final class InMemoryProvenanceStore implements ProvenanceStore {
        private final java.util.Map<String, List<String>> byState =
                new java.util.LinkedHashMap<>();
        private final java.util.Map<String, List<String>> byEvidence =
                new java.util.LinkedHashMap<>();

        @Override
        public void link(String stateId, String evidenceId) {
            byState.computeIfAbsent(stateId, k -> new java.util.ArrayList<>(4))
                    .add(evidenceId);
            byEvidence.computeIfAbsent(evidenceId, k -> new java.util.ArrayList<>(4))
                    .add(stateId);
        }

        @Override
        public void unlink(String evidenceId) {
            byEvidence.remove(evidenceId);
        }

        @Override
        public List<String> evidenceIdsOf(String stateId) {
            return byState.getOrDefault(stateId, List.of());
        }

        @Override
        public List<String> stateIdsOf(String evidenceId) {
            return byEvidence.getOrDefault(evidenceId, List.of());
        }
    }
}
