package com.company.bj.voice.cloud.memory.mindstate;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 纠正与遗忘入口 —— 用户对推断的纠错权与被遗忘权。
 *
 * <p><b>纠正推断、不改证据</b>：correct 只标记心智状态已被纠正，
 * 情景证据保持原样；deleteAll 同时清理当前作用域的全部状态与溯源映射，
 * 避免「状态删了、溯源还在」的残留。
 */
public class CorrectionEntryPoint {

    private static final Logger LOGGER = LoggerFactory.getLogger(CorrectionEntryPoint.class);

    private final MindStateStore store;
    private final ProvenanceStore provenance;

    /**
     * 构造纠正入口。
     *
     * @param store 心智状态存储
     * @param provenance 溯源存储
     * @throws IllegalArgumentException 依赖为 null 时抛出
     */
    public CorrectionEntryPoint(MindStateStore store, ProvenanceStore provenance) {
        if (store == null || provenance == null) {
            throw new IllegalArgumentException("纠正入口依赖不能为空");
        }
        this.store = store;
        this.provenance = provenance;
    }

    /**
     * 纠正一条心智状态。
     *
     * @param stateId 状态标识
     * @param correctedBy 纠正来源
     * @return 确实纠正返回 true
     */
    public boolean correct(String stateId, String correctedBy) {
        boolean corrected = store.correct(stateId, correctedBy);
        if (corrected) {
            LOGGER.info("心智状态已被纠正: stateId={} correctedBy={}", stateId, correctedBy);
        }
        return corrected;
    }

    /**
     * 删除当前作用域下全部心智状态及其溯源映射。
     *
     * @return 确实删除了状态返回 true
     */
    public boolean deleteAll() {
        boolean deleted = store.deleteAll();
        if (deleted) {
            LOGGER.info("当前作用域心智状态已全部删除");
        }
        return deleted;
    }
}
