package com.company.bj.voice.cloud.memory.intent;

import com.company.bj.voice.cloud.memory.ScoredMemoryRecord;
import com.company.bj.voice.cloud.memory.companion.RecallFusion;
import com.company.bj.voice.cloud.memory.companion.SessionMemoryOrchestrator;
import com.company.bj.voice.cloud.memory.mindstate.MindStateEntry;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 意图驱动的召回服务 —— 「先想再搜」的编排入口。
 *
 * <p><b>它做的事只有一件</b>：决定本次召回用<b>意图</b>还是<b>用户原话</b>。
 * 意图可用就走意图，不可用就<b>显式回退</b>到原话。
 *
 * <p><b>为什么回退必须显式且可观测</b>：
 * 「先想再搜」的效果是要靠<b>消融</b>验证的 ——
 * 若回退是静默的，那么「到底有多少比例的对话真的走了意图」就无从统计，
 * 效果数据也就失去意义。
 * 因此回退事实用<b>计数器 + 日志</b>记录，
 * 且随 {@link RecallOutcome} 一路返回给调用方。
 *
 * <p><b>为什么既有召回路径不变</b>：
 * 回退时走的就是既有的 {@code recall(sessionId, userText, limit)} ——
 * 行为逐字不变，历史评测结果仍然可比。
 */
public class IntentDrivenRecallService {

    /** 日志器。 */
    private static final Logger LOGGER = LoggerFactory.getLogger(IntentDrivenRecallService.class);

    /** 意图推理器。 */
    private final IntentReasoner reasoner;

    /** 会话记忆编排服务。 */
    private final SessionMemoryOrchestrator orchestrator;

    /** 召回融合排序器。 */
    private final RecallFusion fusion;

    /** 回退到用户原话的次数 —— 可被运行期查询。 */
    private final AtomicLong fallbackCount = new AtomicLong();

    /** 意图驱动的召回结果。 */
    public record RecallOutcome(
            List<IntentAwareMemoryRecord> memories,
            List<String> evidenceCitations,
            ReasonedIntent intent,
            boolean fallbackToUserText) {

        /**
         * 规范化构造 —— 列表去空。
         *
         * @param memories           召回的条目
         * @param evidenceCitations  原始证据的引用标识
         * @param intent             产出该次召回的意图；回退时可能为空
         * @param fallbackToUserText 是否回退到了用户原话
         */
        public RecallOutcome {
            memories = memories == null ? List.of() : List.copyOf(memories);
            evidenceCitations =
                    evidenceCitations == null ? List.of() : List.copyOf(evidenceCitations);
        }

        /**
         * 判断本次召回是否走了意图路径。
         *
         * @return 走了意图路径返回 {@code true}
         */
        public boolean intentDriven() {
            return !fallbackToUserText && intent != null;
        }
    }

    /**
     * 构造意图驱动召回服务。
     *
     * @param reasoner    意图推理器
     * @param orchestrator 会话记忆编排服务
     * @param fusion      召回融合排序器
     * @throws IllegalArgumentException 参数为 {@code null} 时抛出
     */
    public IntentDrivenRecallService(
            IntentReasoner reasoner,
            SessionMemoryOrchestrator orchestrator,
            RecallFusion fusion) {
        if (reasoner == null || orchestrator == null || fusion == null) {
            throw new IllegalArgumentException("意图驱动召回服务的依赖不能为 null");
        }
        this.reasoner = reasoner;
        this.orchestrator = orchestrator;
        this.fusion = fusion;
    }

    /**
     * 按意图召回当前会话的记忆。
     *
     * @param sessionId 会话标识
     * @param userText  用户原话
     * @param limit     返回条数上限
     * @return 召回结果
     */
    public RecallOutcome recall(String sessionId, String userText, int limit) {
        Optional<ReasonedIntent> produced =
                reasoner.reason(userText, null, accessibleStates(sessionId), nowMillis());

        if (produced.isEmpty()) {
            return fallback(sessionId, userText, limit, "意图不可用");
        }
        ReasonedIntent intent = produced.get();
        if (intent.degraded()) {
            // 降级意图的关键词只是从用户原话里抽词，不含推理增量 ——
            // 走意图路径等于原地打转，还会污染消融统计，必须显式回退。
            return fallback(sessionId, userText, limit, "意图已降级");
        }
        if (intent.retrievalKeywords().isEmpty()) {
            // 意图存在但没有可用的检索词 ——
            // 此时走意图等于什么都不搜，比按原话搜更差。
            return fallback(sessionId, userText, limit, "意图缺少检索关键词");
        }

        List<IntentAwareMemoryRecord> memories = recallByIntent(sessionId, intent, limit);
        List<String> citations = memories.stream()
                .filter(IntentAwareMemoryRecord::evidenceEntry)
                .map(IntentAwareMemoryRecord::id)
                .toList();
        return new RecallOutcome(memories, citations, intent, false);
    }

    /**
     * 返回回退到用户原话次数。
     *
     * @return 回退次数
     */
    public long fallbackCount() {
        return fallbackCount.get();
    }

    /**
     * 按意图召回并包装为意图感知条目。
     *
     * @param sessionId 会话标识
     * @param intent    结构化意图
     * @param limit     返回条数上限
     * @return 意图感知条目列表
     */
    private List<IntentAwareMemoryRecord> recallByIntent(
            String sessionId, ReasonedIntent intent, int limit) {
        List<ScoredMemoryRecord> scored =
                orchestrator.recallScoredByIntent(sessionId, intent, limit);
        List<IntentAwareMemoryRecord> entries = new java.util.ArrayList<>(scored.size());
        for (ScoredMemoryRecord record : scored) {
            // 依据状态标识与条目标识同名时，该条目就是意图依据本身 ——
            // 它必须与「被检索命中的原始证据」可区分。
            boolean isBasis = intent.basisStateIds().contains(record.id());
            entries.add(new IntentAwareMemoryRecord(
                    record,
                    intent.intentSummary(),
                    isBasis ? List.of(record.id()) : List.of(),
                    isBasis));
        }
        return List.copyOf(entries);
    }

    /**
     * 回退到用户原话召回 —— 行为与既有路径逐字一致。
     *
     * @param sessionId 会话标识
     * @param userText  用户原话
     * @param limit     返回条数上限
     * @param reason    回退原因
     * @return 召回结果
     */
    private RecallOutcome fallback(
            String sessionId, String userText, int limit, String reason) {
        long count = fallbackCount.incrementAndGet();
        LOGGER.info("意图召回回退到用户原话：原因={}，累计次数={}", reason, count);

        List<ScoredMemoryRecord> scored = orchestrator.recallScored(sessionId, userText, limit);
        List<IntentAwareMemoryRecord> entries = new java.util.ArrayList<>(scored.size());
        for (ScoredMemoryRecord record : scored) {
            // 回退路径产出的全部是原始证据 ——
            // 没有意图，就不存在「依据状态标识」这回事。
            entries.add(new IntentAwareMemoryRecord(record, "", List.of(), false));
        }
        List<String> citations = entries.stream()
                .map(IntentAwareMemoryRecord::id)
                .toList();
        return new RecallOutcome(entries, citations, null, true);
    }

    /**
     * 取当前会话可访问的心智状态。
     *
     * <p><b>本期取不到状态时返回空列表</b> ——
     * 离线提炼链路（Task 11）落地后，这里才会真正拿到状态。
     * 在那之前，意图推理恒定回退到用户原话，
     * 而<b>回退是显式且被计数���</b>的 —— 这比「假装有状态」诚实。
     *
     * @param sessionId 会话标识
     * @return 可访问的心智状态列表
     */
    private List<MindStateEntry> accessibleStates(String sessionId) {
        return List.of();
    }

    /**
     * 返回当前时刻（epoch 毫秒）。
     *
     * @return 当前时刻
     */
    private static long nowMillis() {
        return System.currentTimeMillis();
    }
}
