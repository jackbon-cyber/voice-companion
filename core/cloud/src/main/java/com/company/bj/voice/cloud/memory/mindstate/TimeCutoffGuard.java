package com.company.bj.voice.cloud.memory.mindstate;

import java.util.function.LongSupplier;

/**
 * 时间截断闸 —— 拒绝创建时间晚于当前时刻的状态。
 *
 * <p>未来的判断在逻辑上不可能成立，却会污染所有按时间排序的推理
 * （意图推理会把它当依据）。因此在落库入口直接拒绝，而不是写入后再清洗 ——
 * 已落库的坏数据没有任何显眼征兆。
 */
public class TimeCutoffGuard implements MindStateGuard {

    /** 当前时刻来源（epoch 毫秒）——可注入以便测试。 */
    private final LongSupplier nowSupplier;

    /**
     * 构造时间截断闸。
     *
     * @param nowSupplier 当前时刻来源；不可为 {@code null}
     * @throws IllegalArgumentException 参数为 {@code null} 时抛出
     */
    public TimeCutoffGuard(LongSupplier nowSupplier) {
        if (nowSupplier == null) {
            throw new IllegalArgumentException("当前时刻来源不能为空");
        }
        this.nowSupplier = nowSupplier;
    }

    @Override
    public MindStateEntry admit(MindStateEntry entry) {
        if (entry == null || entry.createdAt() > nowSupplier.getAsLong()) {
            return null;
        }
        return entry;
    }
}
