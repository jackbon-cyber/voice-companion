package com.company.bj.voice.cloud.memory.mindstate;

import java.util.List;

/**
 * 治理闸链 —— 按构造顺序依次施加，任一拒绝即整体拒绝。
 *
 * <p>链式编排使新增治理规则只需新增一个实现类并注入清单，
 * 既有提炼流程零改动（策略模式扩展点）。
 */
public class MindStateGuardChain {

    /** 按顺序施加的治理闸清单。 */
    private final List<MindStateGuard> guards;

    /**
     * 构造治理闸链。
     *
     * @param guards 治理闸清单；不可为 {@code null}
     * @throws IllegalArgumentException 参数为 {@code null} 时抛出
     */
    public MindStateGuardChain(List<MindStateGuard> guards) {
        if (guards == null) {
            throw new IllegalArgumentException("治理闸清单不能为空");
        }
        this.guards = List.copyOf(guards);
    }

    /**
     * 对候选状态依次施加全部治理闸。
     *
     * @param entry 候选状态
     * @return 全部通过返回条目；任一闸拒绝返回 {@code null}
     */
    public MindStateEntry admit(MindStateEntry entry) {
        MindStateEntry current = entry;
        for (MindStateGuard guard : guards) {
            current = guard.admit(current);
            if (current == null) {
                return null;
            }
        }
        return current;
    }
}
