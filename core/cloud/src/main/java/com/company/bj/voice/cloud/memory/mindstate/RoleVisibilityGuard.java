package com.company.bj.voice.cloud.memory.mindstate;

import java.util.Set;

/**
 * 角色可见维度闸 —— 只放行当前角色可见维度的状态。
 *
 * <p>不同角色（persona）能看到的心智维度不同：例如陪伴角色可见 emotion 与
 * trust，但未必可见 turning_point 的全部细节。不可见维度的状态若被注入
 * 上下文，等于把不该给这个角色的信息递了过去。
 */
public class RoleVisibilityGuard implements MindStateGuard {

    /** 可见维度标签集合。 */
    private final Set<String> visibleDimensions;

    /**
     * 构造角色可见维度闸。
     *
     * @param visibleDimensions 可见维度标签集合；不可为 {@code null}
     * @throws IllegalArgumentException 参数为 {@code null} 时抛出
     */
    public RoleVisibilityGuard(Set<String> visibleDimensions) {
        if (visibleDimensions == null) {
            throw new IllegalArgumentException("可见维度集合不能为空");
        }
        this.visibleDimensions = Set.copyOf(visibleDimensions);
    }

    @Override
    public MindStateEntry admit(MindStateEntry entry) {
        if (entry == null || !visibleDimensions.contains(entry.dimension())) {
            return null;
        }
        return entry;
    }
}
