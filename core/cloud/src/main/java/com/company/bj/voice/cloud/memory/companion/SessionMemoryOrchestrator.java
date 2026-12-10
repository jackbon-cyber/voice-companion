package com.company.bj.voice.cloud.memory.companion;

import com.company.bj.voice.cloud.memory.MemoryRecord;
import com.company.bj.voice.cloud.memory.MemoryScope;
import com.company.bj.voice.cloud.memory.ScopeResolver;
import com.company.bj.voice.cloud.memory.ScoredMemoryRecord;
import com.company.bj.voice.cloud.memory.SessionOwnerRegistry;
import java.util.List;
import java.util.Optional;

/**
 * 会话记忆编排服务。
 *
 * <p>把「一轮对话」与「记忆」接起来：写入用户说过的事实、按当前作用域召回事实，
 * 并把召回结果作为**引用来源**交给上层生成回复。
 *
 * <p><b>为什么这一层必须存在</b>：记忆的写入与召回此前只存在于类里，
 * 没有接到运行链路上 —— 云端能收到上行意图，但从不写记忆、也从不召回。
 * 表现为"机器人每次都是第一次见面"，而代码里看不出缺了什么。
 *
 * <p><b>作用域绑定在这一层完成</b>：{@link ScopeResolver} 是 {@code ThreadLocal} 实现，
 * 跨线程不可见。上行消息的处理线程与调用方未必是同一个线程，
 * 因此本类在每个操作前显式用 {@code withScope} 绑定作用域，
 * 保证「读到的记忆一定属于本会话的用户」。
 *
 * <p><b>隔离不依赖调用方</b>：本类不接受作用域入参 ——
 * 作用域永远由会话标识推导，调用方没有机会传错。
 */
public class SessionMemoryOrchestrator {

    /** 召回条数上限。 */
    public static final int RECALL_LIMIT = 5;

    /** 陪伴域长期记忆存储。带作用域强制过滤。 */
    private final ScopedCompanionMemoryStore store;

    /** 作用域解析器。 */
    private final ScopeResolver scopeResolver;

    /** 会话归属注册表。 */
    private final SessionOwnerRegistry ownerRegistry;

    /** 记忆分类器。 */
    private final CompanionMemoryClassifier classifier;

    /** 记忆更新服务。 */
    private final MemoryUpdateService updateService;

    /**
     * 构造编排服务。
     *
     * @param store          陪伴域长期记忆存储（带作用域强制过滤）
     * @param scopeResolver  作用域解析器
     * @param ownerRegistry  会话归属注册表
     * @param classifier     记忆分类器
     * @param updateService  记忆更新服务
     * @throws IllegalArgumentException 参数为 null 时抛出
     */
    public SessionMemoryOrchestrator(
        ScopedCompanionMemoryStore store,
        ScopeResolver scopeResolver,
        SessionOwnerRegistry ownerRegistry,
        CompanionMemoryClassifier classifier,
        MemoryUpdateService updateService) {

        if (store == null || scopeResolver == null || ownerRegistry == null
            || classifier == null || updateService == null) {
            throw new IllegalArgumentException("编排服务依赖不能为 null");
        }
        this.store = store;
        this.scopeResolver = scopeResolver;
        this.ownerRegistry = ownerRegistry;
        this.classifier = classifier;
        this.updateService = updateService;
    }

    /**
     * 记录一轮对话里用户说过的话。
     *
     * <p>只有<b>长期类</b>的记忆才写入：一次性指令与寒暄写进去是噪音，
     * 当次情绪属于情景记忆，不进长期层。
     *
     * @param sessionId 会话标识
     * @param text      用户原话
     * @return 写入结果；未写入时返回 {@link MemoryUpdateService.UpdateOutcome#rejected(String)}
     */
    public MemoryUpdateService.UpdateOutcome remember(String sessionId, String text) {
        if (text == null || text.isBlank()) {
            return MemoryUpdateService.UpdateOutcome.rejected("用户原话为空");
        }
        if (!classifier.shouldPersistLongTerm(text)) {
            return MemoryUpdateService.UpdateOutcome.rejected(
                "不属于长期记忆：" + classifier.classify(text));
        }
        MemoryScope scope = scopeResolverFor(sessionId);
        return scopeResolver.withScopeResult(scope, () -> updateService.upsert(text));
    }

    /**
     * 按当前会话的用户召回记忆。
     *
     * @param sessionId 会话标识
     * @param query     查询文本
     * @param limit     返回条数上限
     * @return 命中的记忆记录；没有命中时返回空列表
     */
    public List<MemoryRecord> recall(String sessionId, String query, int limit) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        MemoryScope scope = scopeResolverFor(sessionId);
        return scopeResolver.withScopeResult(
            scope, () -> store.search(query, Math.max(1, limit)));
    }

    /**
     * 召回并转成引用来源标识。
     *
     * <p>引用来源是 {@code text-reply} 协议里的 {@code citations} 字段 ——
     * 它让「这条回复依据了哪条记忆」成为**可机器断言**的事实，
     * 而不是只能靠人读回复文本去猜。
     *
     * @param sessionId 会话标识
     * @param query     查询文本
     * @param limit     返回条数上限
     * @return 引用来源标识列表
     */
    public List<String> recallCitations(String sessionId, String query, int limit) {
        return recall(sessionId, query, limit).stream()
                .map(MemoryRecord::id)
                .toList();
    }

    /**
     * 按当前会话的用户召回记忆，并带上检索得分。
     *
     * <p>与 {@link #recall} 的差别是<b>多带一个得分</b>。
     * 得分让调用方能区分"排在第一但其实不相关"与"排在第三但正是答案"，
     * 从而决定「可以当事实陈述」还是「宁可说没有记录」。
     *
     * @param sessionId 会话标识
     * @param query     查询文本
     * @param limit     返回条数上限
     * @return 带得分的命中记录，按得分降序
     */
    public List<ScoredMemoryRecord> recallScored(String sessionId, String query, int limit) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        MemoryScope scope = scopeResolverFor(sessionId);
        return scopeResolver.withScopeResult(
                scope, () -> store.searchScored(query, Math.max(1, limit)));
    }

    /**
     * 召回一条<b>通过相关性准入</b>的记忆。
     *
     * <p>这是回复生成的<b>唯一入口</b>：它把"召回"与"能不能当事实陈述"
     * 两件事合在一起，避免调用方各自实现一套准入规则 ——
     * 一旦出现两套，"有的路径会陈述不相关记忆"就只是时间问题。
     *
     * @param sessionId 会话标识
     * @param query     查询文本
     * @param limit     候选条数上限
     * @param policy    相关性准入策略
     * @return 可作为事实陈述的记忆；没有时为空
     */
    public Optional<ScoredMemoryRecord> recallForStatement(
        String sessionId, String query, int limit, MemoryRelevancePolicy policy) {

        List<ScoredMemoryRecord> candidates = recallScored(sessionId, query, limit);
        return policy.select(candidates);
    }

    /**
     * 按<b>结构化意图</b>召回记忆 —— 「先想再搜」的检索入口。
     *
     * <p><b>与 {@link #recall} 的差别是查询输入的形态</b>：
     * {@code recall} 用<b>用户原话</b>检索，
     * 本方法用<b>意图的检索关键词</b>检索。
     * 这不是措辞优化 —— 用户原话说的是<b>字面</b>，
     * 而此刻真正该想起什么，取决于<b>关系</b>。
     *
     * <p><b>为什么既有 {@code recall} 一字不改</b>：
     * 既有路径被回复生成与评测打分器共同使用，
     * 改它的语义会让历史评测结果不可比。
     * 本期<b>只新增入口</b>，由调用方显式选择走哪条路。
     *
     * @param sessionId 会话标识
     * @param intent    结构化意图
     * @param limit     返回条数上限
     * @return 命中的记忆记录；没有命中时返回空列表
     */
    public List<MemoryRecord> recallByIntent(
            String sessionId, com.company.bj.voice.cloud.memory.intent.ReasonedIntent intent, int limit) {
        if (intent == null) {
            return List.of();
        }
        List<String> keywords = intent.retrievalKeywords();
        if (keywords.isEmpty()) {
            return List.of();
        }
        MemoryScope scope = scopeResolverFor(sessionId);
        return scopeResolver.withScopeResult(scope, () -> {
            // 多关键词时逐个查后合并去重 ——
            // 单次多词查询在向量检索里会被平均成一个方向，
            // 而「想起 A」与「想起 B」往往需要分别命中。
            java.util.Map<String, MemoryRecord> merged = new java.util.LinkedHashMap<>();
            int perKeyword = Math.max(1, limit);
            for (String keyword : keywords) {
                for (MemoryRecord record : store.search(keyword, perKeyword)) {
                    merged.putIfAbsent(record.id(), record);
                }
                if (merged.size() >= limit) {
                    break;
                }
            }
            return List.copyOf(merged.values());
        });
    }

    /**
     * 按<b>结构化意图</b>召回记忆，并带上检索得分。
     *
     * @param sessionId 会话标识
     * @param intent    结构化意图
     * @param limit     返回条数上限
     * @return 带得分的命中记录，按得分降序
     */
    public List<ScoredMemoryRecord> recallScoredByIntent(
            String sessionId,
            com.company.bj.voice.cloud.memory.intent.ReasonedIntent intent,
            int limit) {
        if (intent == null) {
            return List.of();
        }
        List<String> keywords = intent.retrievalKeywords();
        if (keywords.isEmpty()) {
            return List.of();
        }
        MemoryScope scope = scopeResolverFor(sessionId);
        return scopeResolver.withScopeResult(scope, () -> {
            java.util.Map<String, ScoredMemoryRecord> merged = new java.util.LinkedHashMap<>();
            int perKeyword = Math.max(1, limit);
            for (String keyword : keywords) {
                for (ScoredMemoryRecord record : store.searchScored(keyword, perKeyword)) {
                    merged.putIfAbsent(record.id(), record);
                }
                if (merged.size() >= limit) {
                    break;
                }
            }
            List<ScoredMemoryRecord> mergedRecords = new java.util.ArrayList<>(merged.values());
            mergedRecords.sort(
                    java.util.Comparator.comparingDouble(ScoredMemoryRecord::score).reversed());
            return List.copyOf(mergedRecords);
        });
    }

    /**
     * 列出当前会话用户的记忆。
     *
     * @param sessionId 会话标识
     * @param limit     返回条数上限
     * @return 记忆记录列表
     */
    public List<MemoryRecord> listForSession(String sessionId, int limit) {
        MemoryScope scope = scopeResolverFor(sessionId);
        return scopeResolver.withScopeResult(
            scope, () -> store.list(Math.max(1, limit)));
    }

    /**
     * 解析会话对应的作用域。
     *
     * @param sessionId 会话标识
     * @return 记忆作用域
     */
    private MemoryScope scopeResolverFor(String sessionId) {
        return ownerRegistry.scopeOf(sessionId);
    }
}
