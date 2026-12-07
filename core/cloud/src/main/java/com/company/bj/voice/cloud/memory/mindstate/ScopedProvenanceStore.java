package com.company.bj.voice.cloud.memory.mindstate;

import com.company.bj.voice.cloud.memory.ScopeResolver;
import java.util.List;

/**
 * 溯源映射存储的作用域包装 —— 跨用户隔离由<b>存储层强制</b>。
 *
 * <p><b>与心智状态存储分开成两个包装</b>：两者<b>故障域不同</b> ——
 * 溯源写入失败不应让心智状态的读写一起不可用。
 *
 * <p><b>作用域如何施加</b>：溯源关系的两端都是<b>标识</b>而非记录，
 * 因此「这条关系属于哪个作用域」无法从关系本身读出。
 * 本包装的做法是：建立关系前<b>先确认状态端在当前作用域内可见</b> ——
 * 状态端是这条关系的<b>锚点</b>，锚点不可见则整条关系不可见。
 *
 * <p><b>为什么必须这样而不是靠底层过滤</b>：
 * 若只在读出时过滤，写入时是可以把关系挂到别的作用域的状态上的 ——
 * 那条关系会一直躺在存储里，直到某次读取才被发现「查无此项」。
 * 写入前校验把问题挡在入口。
 */
public class ScopedProvenanceStore implements ProvenanceStore {

    /** 底层溯源存储。 */
    private final ProvenanceStore delegate;

    /** 作用域解析器。 */
    private final ScopeResolver scopeResolver;

    /** 心智状态存储 —— 用于确认状态端的归属。 */
    private final MindStateStore stateStore;

    /**
     * 构造作用域溯源存储。
     *
     * @param delegate       底层溯源存储
     * @param scopeResolver  作用域解析器
     * @param stateStore     心智状态存储，用于确认状态端的归属
     */
    public ScopedProvenanceStore(
            ProvenanceStore delegate, ScopeResolver scopeResolver, MindStateStore stateStore) {
        this.delegate = delegate;
        this.scopeResolver = scopeResolver;
        this.stateStore = stateStore;
    }

    @Override
    public void link(String stateId, String evidenceId) {
        requireVisibleState(stateId);
        delegate.link(stateId, evidenceId);
    }

    @Override
    public void unlink(String evidenceId) {
        scopeResolver.current();
        delegate.unlink(evidenceId);
    }

    @Override
    public List<String> evidenceIdsOf(String stateId) {
        requireVisibleState(stateId);
        return delegate.evidenceIdsOf(stateId);
    }

    @Override
    public List<String> stateIdsOf(String evidenceId) {
        scopeResolver.current();
        return delegate.stateIdsOf(evidenceId);
    }

    /**
     * 要求状态端在当前作用域内可见。
     *
     * <p>状态端不可见时抛异常而非静默跳过 —— 静默跳过会让调用方
     * 以为「这条关系没有证据」，而实际是「你不该看到这条关系」。
     * 这两种情况的处置动作完全不同。
     *
     * @param stateId 状态标识
     */
    private void requireVisibleState(String stateId) {
        scopeResolver.current();
        if (stateStore.find(stateId).isEmpty()) {
            throw new IllegalArgumentException("心智状态不存在或不属于当前作用域: " + stateId);
        }
    }
}
