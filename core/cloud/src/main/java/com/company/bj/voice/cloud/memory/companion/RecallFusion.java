package com.company.bj.voice.cloud.memory.companion;

import java.util.Comparator;
import java.util.List;

/**
 * 召回融合排序器。
 *
 * <p>把多路召回（短期 / 长期 / 情景）的候选合并成一条有序列表。
 *
 * <p><b>排序公式</b>：
 * <pre>
 *   分数 = 倒数排名分 × 时间衰减系数 × 重要度系数
 * </pre>
 *
 * <p><b>为什么用倒数排名（RRF）而不是直接比较相似度</b>：
 * 三路召回的相似度<b>不在同一量纲上</b> —— 长期记忆走向量余弦（0~1），
 * 短期记忆是命中/未命中（0 或 1），情景记忆可能是时间序位。
 * 直接加权求和需要先把三者归一到同一量纲，而这个归一化本身就是主观的。
 * RRF 只用<b>名次</b>，天然免疫量纲差异 —— 这是它被广泛使用的根本原因。
 *
 * <p><b>衰减与重要度是乘性因子而非加性项</b>：加性项会让"高重要度"
 * 盖过"排第一"，导致一条久远的核心事实被一条崭新的次要事实挤下去。
 * 乘性因子保证名次始终是主导项。
 */
public class RecallFusion {

    /** 倒数排名融合的常数。取值 60 是信息检索领域的常用经验值。 */
    public static final double RRF_CONSTANT = 60.0;

    /** 时间衰减的半衰期（毫秒）：默认 30 天。 */
    public static final long DEFAULT_HALF_LIFE_MILLIS = 30L * 24L * 60L * 60L * 1000L;

    /** 最小衰减系数：防止久远记忆被完全压成 0 而永远无法召回。 */
    public static final double MIN_DECAY_FACTOR = 0.1;

    /**
     * 命中意图依据时的提权因子。
     *
     * <p><b>为什么是 1.5 而不是更大</b>：
     * 提权的作用是「让依据相关的候选不被埋掉」，
     * 不是「让依据相关的内容压过一切」。
     * 因子过大时，一条恰好与某条状态同名的旧记录会盖过真正相关的内容 ——
     * 而这种错误<b>看不出来</b>：召回结果仍然是「合理的记忆」，
     * 只是不是最相关的那条。
     */
    public static final double INTENT_BASIS_PROMOTION = 1.5;

    /** 融合后的候选条目。 */
    public record FusedCandidate(
        String id,
        String content,
        int rank,
        double fusionScore,
        double decayFactor,
        double importanceFactor,
        CompanionMemoryCategory category,
        long createdAt) {
    }

    /**
     * 融合多路召回结果。
     *
     * @param routes      各路召回的候选列表，按该路的排名从优到劣排列
     * @param now         当前时间戳，用于计算时间衰减
     * @param halfLifeMillis 时间衰减半衰期
     * @param limit       最终保留条数上限
     * @return 按融合分数降序排列的候选列表
     */
    public List<FusedCandidate> fuse(
        List<List<FusionCandidate>> routes,
        long now,
        long halfLifeMillis,
        int limit) {

        if (routes == null || routes.isEmpty()) {
            return List.of();
        }

        // 同一 id 可能被多路召回。用累加器把各路的贡献合并，
        // 而不是后到覆盖先到 —— 覆盖会让"被更多路召回"的记忆反而分数更低。
        java.util.Map<String, Accumulator> accumulators = new java.util.LinkedHashMap<>();
        for (List<FusionCandidate> route : routes) {
            if (route == null) {
                continue;
            }
            for (int index = 0; index < route.size(); index++) {
                FusionCandidate candidate = route.get(index);
                if (candidate == null) {
                    continue;
                }
                int rank = index + 1;
                Accumulator accumulator = accumulators.computeIfAbsent(candidate.id(),
                    key -> new Accumulator(candidate));
                accumulator.fusionScore += 1.0 / (RRF_CONSTANT + rank);
                accumulator.bestRank = Math.min(accumulator.bestRank, rank);
                accumulator.routeCount++;
            }
        }

        List<FusedCandidate> fused = new java.util.ArrayList<>(accumulators.size());
        for (Accumulator accumulator : accumulators.values()) {
            double decay = decayFactor(accumulator.candidate.createdAt(), now, halfLifeMillis);
            double importance = importanceFactor(accumulator.candidate.weight());
            fused.add(new FusedCandidate(
                accumulator.candidate.id(),
                accumulator.candidate.content(),
                accumulator.bestRank,
                accumulator.fusionScore * decay * importance,
                decay,
                importance,
                accumulator.candidate.category(),
                accumulator.candidate.createdAt()));
        }

        fused.sort(Comparator.comparingDouble(FusedCandidate::fusionScore).reversed());
        return fused.size() <= limit ? List.copyOf(fused) : List.copyOf(fused.subList(0, limit));
    }

    /**
     * 融合多路召回结果，并按<b>意图依据</b>给候选提权。
     *
     * <p><b>提权口径</b>：与既有的「衰减与重要度为乘性因子」一致 ——
     * 命中意图依据的候选得分<b>乘</b>一个提权因子，而不是<b>加</b>一项。
     * 乘性保证「名次仍是主导项」：
     * 若用加法，一条名次靠后但恰好命中依据的候选会直接冲到第一，
     * 而它在<b>内容上</b>未必比名次靠前的候选更相关。
     *
     * <p><b>为什么提权是必要的</b>：
     * 意图的依据正是「此刻该想起什么」的答案。
     * 但依据本身（心智状态）与要召回的证据（历史交互事实）
     * 是<b>两类不同的东西</b> ——
     * 检索按关键词命中的是证据，而意图依据指向的是「与该状态相关的经历」。
     * 不提权，意图就只是<b>换了个查询词</b>，而非「按关系去想起」。
     *
     * <p><b>既有 {@link #fuse} 一字不改</b>：意图提权是<b>新路径</b>的语义，
     * 混进既有方法会让既有评测结果不可比。
     *
     * @param routes      各路召回的候选列表，按该路的排名从优到劣排列
     * @param intent      产出该次召回的意图；不可为 {@code null}
     * @param now         当前时间戳，用于计算时间衰减
     * @param halfLifeMillis 时间衰减半衰期
     * @param limit       最终保留条数上限
     * @return 按融合分数降序排列的候选列表
     */
    public List<FusedCandidate> fuseWithIntent(
        List<List<FusionCandidate>> routes,
        com.company.bj.voice.cloud.memory.intent.ReasonedIntent intent,
        long now,
        long halfLifeMillis,
        int limit) {

        if (intent == null) {
            return List.of();
        }
        List<FusedCandidate> fused = fuse(routes, now, halfLifeMillis, Integer.MAX_VALUE);
        if (fused.isEmpty()) {
            return List.of();
        }

        java.util.Set<String> basis = new java.util.HashSet<>(intent.basisStateIds());
        List<FusedCandidate> promoted = new java.util.ArrayList<>(fused.size());
        for (FusedCandidate candidate : fused) {
            boolean hitsBasis = basis.contains(candidate.id());
            promoted.add(hitsBasis
                ? new FusedCandidate(
                    candidate.id(),
                    candidate.content(),
                    candidate.rank(),
                    candidate.fusionScore() * INTENT_BASIS_PROMOTION,
                    candidate.decayFactor(),
                    candidate.importanceFactor(),
                    candidate.category(),
                    candidate.createdAt())
                : candidate);
        }
        promoted.sort(Comparator.comparingDouble(FusedCandidate::fusionScore).reversed());
        return promoted.size() <= limit
            ? List.copyOf(promoted)
            : List.copyOf(promoted.subList(0, limit));
    }

    /**
     * 计算时间衰减系数。
     *
     * <p>采用<b>指数半衰期</b>：距今恰好一个半衰期时系数为 0.5。
     * 线性衰减在"很久以前"时会归零，把所有老记忆都压死；
     * 指数衰减则给老记忆留了一条下限通道。
     *
     * @param createdAt     创建时间戳
     * @param now           当前时间戳
     * @param halfLifeMillis 半衰期
     * @return 衰减系数，范围在 {@link #MIN_DECAY_FACTOR} 与 1 之间
     */
    public double decayFactor(long createdAt, long now, long halfLifeMillis) {
        if (halfLifeMillis <= 0L) {
            return 1.0;
        }
        long age = Math.max(0L, now - createdAt);
        double factor = Math.pow(0.5, (double) age / halfLifeMillis);
        return Math.max(MIN_DECAY_FACTOR, factor);
    }

    /**
     * 计算重要度系数。
     *
     * @param weight 重要度权重
     * @return 系数，范围在 0.1 与 2.0 之间
     */
    public double importanceFactor(double weight) {
        if (weight <= 0.0) {
            return 0.1;
        }
        return Math.min(2.0, Math.max(0.1, weight));
    }

    /** 单路的召回候选。 */
    public record FusionCandidate(
        String id,
        String content,
        double weight,
        CompanionMemoryCategory category,
        long createdAt) {
    }

    /** 融合累加器。 */
    private static final class Accumulator {

        /** 该 id 的融合分数。 */
        private double fusionScore;

        /** 该 id 在各路中的最好名次。 */
        private int bestRank = Integer.MAX_VALUE;

        /** 命中该 id 的路数。 */
        private int routeCount;

        /** 该 id 的候选信息，取首次出现的那一条。 */
        private final FusionCandidate candidate;

        Accumulator(FusionCandidate candidate) {
            this.candidate = candidate;
        }
    }
}
