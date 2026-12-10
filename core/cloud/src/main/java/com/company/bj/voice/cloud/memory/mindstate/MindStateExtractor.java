package com.company.bj.voice.cloud.memory.mindstate;

import com.company.bj.voice.cloud.memory.intent.IntentReasoner;
import com.company.bj.voice.cloud.memory.intent.ReasonedIntent;
import com.company.bj.voice.cloud.memory.companion.SemanticFingerprint;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 离线状态提炼器 —— 从一段对话证据中提炼候选心智状态。
 *
 * <p><b>为什么提炼在离线、召回只读</b>：心智状态是推断判断，必须在会话外
 * 慢速提炼；在线路径只消费已落库状态。在线提炼会把模型延迟与失败带进主链路。
 *
 * <p><b>提炼不写情景证据</b>：证据由交互路径写入长期记忆，本类只写推断，
 * 两者故障域分离；提炼失败只影响推断质量，不影响事实记录。
 *
 * <p><b>幂等</b>：状态标识由作用域、维度与取值指纹的稳定哈希构成前六段，
 * 同一证据重复提炼命中同一标识，存储层 upsert 更新而非新增。
 */
public class MindStateExtractor {

    private static final Logger LOGGER = LoggerFactory.getLogger(MindStateExtractor.class);

    /** 默认提炼置信度 —— 规则兜底路径的保守取值。 */
    public static final double DEFAULT_CONFIDENCE = 0.6;

    private final IntentReasoner reasoner;
    private final MindStateStore store;
    private final ProvenanceStore provenance;
    private final LongSupplier nowSupplier;

    /**
     * 构造提炼器（使用系统时钟）。
     *
     * @param reasoner 意图推理器
     * @param store 心智状态存储
     * @param provenance 溯源存储
     */
    public MindStateExtractor(IntentReasoner reasoner, MindStateStore store,
            ProvenanceStore provenance) {
        this(reasoner, store, provenance, System::currentTimeMillis);
    }

    /**
     * 构造提炼器。
     *
     * @param reasoner 意图推理器
     * @param store 心智状态存储
     * @param provenance 溯源存储
     * @param nowSupplier 当前时刻来源
     * @throws IllegalArgumentException 依赖为 null 时抛出
     */
    public MindStateExtractor(IntentReasoner reasoner, MindStateStore store,
            ProvenanceStore provenance, LongSupplier nowSupplier) {
        if (reasoner == null || store == null || provenance == null || nowSupplier == null) {
            throw new IllegalArgumentException("提炼器依赖不能为空");
        }
        this.reasoner = reasoner;
        this.store = store;
        this.provenance = provenance;
        this.nowSupplier = nowSupplier;
    }

    /**
     * 提炼结果。
     *
     * @param statesExtracted 已提炼状态数
     * @param statesRejected 被治理闸拒绝数（由上层填充时为 0）
     * @param degraded 是否走了降级路径
     * @param entries 已通过治理闸的候选状态（未落库时供上层写入）
     */
    public record ExtractionOutcome(int statesExtracted, int statesRejected,
            boolean degraded, List<MindStateEntry> entries) {
        public ExtractionOutcome {
            entries = entries == null ? List.of() : List.copyOf(entries);
        }
    }

    /**
     * 从对话文本中提炼候选心智状态。
     *
     * @param conversationText 对话文本
     * @param evidenceId 证据标识
     * @param tenantId 租户标识
     * @param ownerKey 归属主体标识
     * @return 提炼结果；推理失败时 degraded=true 且不抛异常
     */
    public ExtractionOutcome extract(String conversationText, String evidenceId,
            String tenantId, String ownerKey) {
        long now = nowSupplier.getAsLong();
        List<MindStateEntry> candidates = new ArrayList<>();
        boolean degraded = false;
        try {
            Optional<ReasonedIntent> intent = reasoner.reason(
                    conversationText, null, storeSnapshot(tenantId, ownerKey, now), now);
            if (intent.isEmpty()) {
                return new ExtractionOutcome(0, 0, false, List.of());
            }
            ReasonedIntent produced = intent.get();
            degraded = produced.degraded();
            // 以意图的检索关键词构成候选，维度归到 emotion 为默认推断维度；
            // 具体维度由治理闸的可见集合收口，这里只负责产出结构完整候选。
            for (String keyword : produced.retrievalKeywords()) {
                String value = keyword.trim();
                if (value.isEmpty()) {
                    continue;
                }
                String id = stableId(tenantId, ownerKey,
                        MindStateDimension.EMOTION.label(), value);
                candidates.add(new MindStateEntry(id, tenantId, ownerKey,
                        MindStateDimension.EMOTION.label(), value,
                        DEFAULT_CONFIDENCE, now, false));
            }
        } catch (RuntimeException ex) {
            LOGGER.warn("离线心智状态提炼失败，返回降级结果: evidenceId={}", evidenceId, ex);
            return new ExtractionOutcome(0, 0, true, List.of());
        }
        List<MindStateEntry> deduped = ScopedMindStateStore.deduplicate(candidates);
        return new ExtractionOutcome(deduped.size(), 0, degraded, deduped);
    }

    /**
     * 快照当前可用状态供推理器选取依据（时间截断在推理器内再做一遍）。
     */
    private List<MindStateEntry> storeSnapshot(String tenantId, String ownerKey, long now) {
        List<MindStateEntry> all = new ArrayList<>();
        for (MindStateDimension dimension : MindStateDimension.values()) {
            all.addAll(store.byDimension(dimension.label()));
        }
        return all;
    }

    /**
     * 稳定状态标识：由作用域、维度与指纹经 UUID 确定性哈希派生。
     *
     * @param tenantId 租户
     * @param ownerKey 主体
     * @param dimension 维度标签
     * @param value 取值
     * @return 稳定标识，重复提炼命中同一标识
     */
    static String stableId(String tenantId, String ownerKey, String dimension, String value) {
        String material = tenantId + "|" + ownerKey + "|" + dimension + "|"
                + SemanticFingerprint.of(value);
        return "mind-" + UUID.nameUUIDFromBytes(
                material.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
