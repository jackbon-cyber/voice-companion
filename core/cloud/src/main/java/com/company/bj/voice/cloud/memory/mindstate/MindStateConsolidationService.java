package com.company.bj.voice.cloud.memory.mindstate;

import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 离线提炼固化服务 —— 提炼、过治理闸、落库、建溯源的编排入口。
 *
 * <p><b>异步约定</b>：{@link #consolidateAsync} 在会话响应已下发后执行，
 * 经注入 Executor 调度，绝不阻塞主链路；同步版供测试与批处理直接调用。
 *
 * <p><b>失败不抛</b>：提炼失败只记日志并返回 degraded 结果，
 * 避免离线链路故障反噬在线对话。
 */
public class MindStateConsolidationService {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(MindStateConsolidationService.class);

    private final MindStateExtractor extractor;
    private final MindStateStore store;
    private final ProvenanceStore provenance;
    private final MindStateGuardChain guards;

    /**
     * 构造固化服务。
     *
     * @param extractor 提炼器
     * @param store 心智状态存储
     * @param provenance 溯源存储
     * @param guards 治理闸链
     * @throws IllegalArgumentException 依赖为 null 时抛出
     */
    public MindStateConsolidationService(MindStateExtractor extractor, MindStateStore store,
            ProvenanceStore provenance, MindStateGuardChain guards) {
        if (extractor == null || store == null || provenance == null || guards == null) {
            throw new IllegalArgumentException("固化服务依赖不能为空");
        }
        this.extractor = extractor;
        this.store = store;
        this.provenance = provenance;
        this.guards = guards;
    }

    /**
     * 固化结果。
     *
     * @param statesExtracted 已落库状态数
     * @param statesRejected 被治理闸拒绝数
     * @param degraded 是否降级
     */
    public record ConsolidationOutcome(int statesExtracted, int statesRejected,
            boolean degraded) { }

    /**
     * 同步固化一段对话证据。
     *
     * @param conversationText 对话文本
     * @param evidenceId 证据标识
     * @param tenantId 租户标识
     * @param ownerKey 归属主体标识
     * @return 固化结果
     */
    public ConsolidationOutcome consolidate(String conversationText, String evidenceId,
            String tenantId, String ownerKey) {
        MindStateExtractor.ExtractionOutcome extracted =
                extractor.extract(conversationText, evidenceId, tenantId, ownerKey);
        int admitted = 0;
        int rejected = 0;
        for (MindStateEntry candidate : extracted.entries()) {
            MindStateEntry passed = guards.admit(candidate);
            if (passed == null) {
                rejected++;
                continue;
            }
            MindStateEntry written = store.upsert(passed);
            provenance.link(written.id(), evidenceId);
            admitted++;
        }
        return new ConsolidationOutcome(admitted, rejected, extracted.degraded());
    }

    /**
     * 异步固化 —— 在响应下发之后执行，不阻塞调用线程。
     *
     * @param conversationText 对话文本
     * @param evidenceId 证据标识
     * @param tenantId 租户标识
     * @param ownerKey 归属主体标识
     * @param executor 异步执行器
     */
    public void consolidateAsync(String conversationText, String evidenceId,
            String tenantId, String ownerKey, Executor executor) {
        if (executor == null) {
            throw new IllegalArgumentException("异步执行器不能为空");
        }
        executor.execute(() -> {
            try {
                consolidate(conversationText, evidenceId, tenantId, ownerKey);
            } catch (RuntimeException ex) {
                LOGGER.warn("异步心智状态固化失败: evidenceId={}", evidenceId, ex);
            }
        });
    }
}
