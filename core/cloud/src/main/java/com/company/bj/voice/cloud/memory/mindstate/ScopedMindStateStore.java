package com.company.bj.voice.cloud.memory.mindstate;

import com.company.bj.voice.cloud.memory.MemoryScope;
import com.company.bj.voice.cloud.memory.ScopeResolver;
import com.company.bj.voice.cloud.memory.companion.SemanticFingerprint;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 心智状态存储的作用域包装 —— 跨用户隔离由<b>存储层强制</b>。
 *
 * <p><b>隔离的三道防线</b>（与既有 {@code ScopedCompanionMemoryStore} 同构）：
 * <ol>
 *   <li><b>接口层不收作用域入参</b> —— 调用方没有机会传错或漏传；</li>
 *   <li><b>无活动作用域时直接拒绝</b> —— 而不是退化成某个默认作用域。
 *       退化成默认作用域会让「忘了设作用域」的代码<b>静默地读到别人的数据</b>；</li>
 *   <li><b>读出后再做一次归属校验</b> —— 即使底层存储的实现有疏漏，
 *       越权的记录也不会被交给上层。</li>
 * </ol>
 *
 * <p>第三道防线是「纵深防御」：前两道防的是调用方犯错，第三道防的是实现出错。
 *
 * <p><b>幂等键复用既有的 {@link SemanticFingerprint}</b>：
 * 语义等价的不同表述命中同一把指纹，因此只产生一条记录。
 * <b>不新造归一化算法</b> —— 两套归一化规则意味着
 * 「底层认为等价、幂等键认为不等价」的记录会重复出现，
 * 而这种重复极难被发现。
 */
public class ScopedMindStateStore implements MindStateStore {

    /** 底层心智状态存储。 */
    private final MindStateStore delegate;

    /** 作用域解析器。 */
    private final ScopeResolver scopeResolver;

    /**
     * 构造作用域心智状态存储。
     *
     * @param delegate       底层心智状态存储
     * @param scopeResolver 作用域解析器
     */
    public ScopedMindStateStore(MindStateStore delegate, ScopeResolver scopeResolver) {
        this.delegate = delegate;
        this.scopeResolver = scopeResolver;
    }

    @Override
    public MindStateEntry upsert(MindStateEntry entry) {
        MemoryScope scope = scopeResolver.current();
        MindStateEntry scoped = entry.tenantId().equals(scope.tenantId())
                && entry.ownerKey().equals(scope.ownerKey())
                ? entry
                : new MindStateEntry(
                        entry.id(),
                        scope.tenantId(),
                        scope.ownerKey(),
                        entry.dimension(),
                        entry.value(),
                        entry.confidence(),
                        entry.createdAt(),
                        entry.corrected());
        return delegate.upsert(scoped);
    }

    @Override
    public List<MindStateEntry> byDimension(String dimension) {
        MemoryScope scope = scopeResolver.current();
        List<MindStateEntry> found = delegate.byDimension(dimension);
        List<MindStateEntry> visible = new ArrayList<>(found.size());
        for (MindStateEntry entry : found) {
            if (belongsTo(entry, scope)) {
                visible.add(entry);
            }
        }
        return List.copyOf(visible);
    }

    @Override
    public Optional<MindStateEntry> find(String id) {
        MemoryScope scope = scopeResolver.current();
        Optional<MindStateEntry> found = delegate.find(id);
        if (found.isEmpty() || !belongsTo(found.get(), scope)) {
            return Optional.empty();
        }
        return found;
    }

    @Override
    public List<MindStateEntry> archived(int topK) {
        MemoryScope scope = scopeResolver.current();
        List<MindStateEntry> found = delegate.archived(topK);
        List<MindStateEntry> visible = new ArrayList<>(found.size());
        for (MindStateEntry entry : found) {
            if (belongsTo(entry, scope)) {
                visible.add(entry);
            }
        }
        return List.copyOf(visible);
    }

    @Override
    public boolean archive(String id) {
        requireOwned(id);
        return delegate.archive(id);
    }

    @Override
    public boolean correct(String id, String correctedBy) {
        requireOwned(id);
        return delegate.correct(id, correctedBy);
    }

    @Override
    public boolean deleteAll() {
        scopeResolver.current();
        return delegate.deleteAll();
    }

    /**
     * 判断一条状态是否属于当前作用域。
     *
     * @param entry 状态记录
     * @param scope 当前作用域
     * @return 属于当前作用域返回 {@code true}
     */
    private static boolean belongsTo(MindStateEntry entry, MemoryScope scope) {
        return entry.tenantId().equals(scope.tenantId())
                && entry.ownerKey().equals(scope.ownerKey());
    }

    /**
     * 要求目标状态存在于当前作用域 —— 越权操作直接失败。
     *
     * <p><b>为什么归档与纠正要先校验归属</b>：
     * 这两个操作<b>没有返回值</b>可供上层观察归属，
     * 若不校验，调用方会收到「成功」而实际改的是别人的状态。
     *
     * @param id 状态标识
     */
    private void requireOwned(String id) {
        MemoryScope scope = scopeResolver.current();
        Optional<MindStateEntry> found = delegate.find(id);
        if (found.isEmpty() || !belongsTo(found.get(), scope)) {
            throw new IllegalArgumentException("心智状态不存在或不属于当前作用域: " + id);
        }
    }

    /**
     * 计算一条状态的幂等键。
     *
     * <p><b>键的构成</b>：作用域 + 维度 + 取值的语义指纹。
     * 同作用域同维度下，语义等价的取值命中同一把键 ——
     * 因此「我妈妈叫李芳。」与「我妈妈叫李芳」是同一条状态。
     *
     * @param entry 状态记录
     * @return 幂等键
     */
    public static String idempotencyKey(MindStateEntry entry) {
        return entry.tenantId() + "|" + entry.ownerKey() + "|" + entry.dimension()
                + "|" + SemanticFingerprint.of(entry.value());
    }

    /**
     * 把一组状态按幂等键归并 —— 同键的状态只保留一条。
     *
     * <p><b>为什么需要它</b>：离线提炼链路可能对同一条判断反复产出记录。
     * 归并发生在<b>写入之前</b>，因此重复的判断不会落库 ——
     * 而落库之后再归并，重复记录已经污染了召回结果。
     *
     * @param entries 候选状态
     * @return 按幂等键归并后的状态列表；后者覆盖前者
     */
    public static List<MindStateEntry> deduplicate(List<MindStateEntry> entries) {
        Map<String, MindStateEntry> byKey = new LinkedHashMap<>();
        for (MindStateEntry entry : entries) {
            byKey.put(idempotencyKey(entry), entry);
        }
        return List.copyOf(byKey.values());
    }
}
