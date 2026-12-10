package com.company.bj.voice.cloud.memory.mindstate;

/**
 * 心智状态治理闸。
 *
 * <p>提炼出的候选状态在落库前必须依次通过治理闸：时间截断、角色可见维度、
 * 身份来源分离。为何用「返回 null 表示拒绝」而不是抛异常：离线提炼是批处理，
 * 单条坏数据不应中断整批；拒绝原因由计数与日志呈现，而不是异常栈。
 */
public interface MindStateGuard {

    /**
     * 审核一条候选心智状态。
     *
     * @param entry 候选状态
     * @return 放行返回原条目（或规范化后的条目）；拒绝返回 {@code null}
     */
    MindStateEntry admit(MindStateEntry entry);
}
