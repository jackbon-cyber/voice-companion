package com.company.bj.voice.cloud.memory.mindstate;

/**
 * 心智状态记录。
 *
 * <p>一条心智状态 = <b>对某个主体当下状态的推断判断</b>，
 * 按维度组织、带置信度、可被用户纠正。
 *
 * <p><b>它与长期记忆记录是两种不同的东西</b>：
 * 长期记忆记录承载<b>发生过的事</b>（客观、不可变）；
 * 心智状态承载<b>推断出的判断</b>（可错、可纠正、可归档）。
 * 把两者混在一处，就再也分不清「这是记录下来的」与「这是猜出来的」——
 * 而用户纠正一条猜测时，被改的应该是<b>猜测</b>，不是<b>记录</b>。
 *
 * <p><b>字段与底座契约逐字一致</b>：
 * 字段名与顺序必须与底座 {@code MindStateRecord} 完全相同，
 * 由 {@code MindStateContractAlignmentTest} 守住。
 * 唯一的形态差异是 {@code createdAt} 的类型 ——
 * 底座用 {@code java.time.Instant}，应用侧沿用既有
 * {@link com.company.bj.voice.cloud.memory.MemoryRecord} 的毫秒 {@code long}，
 * 两者语义等价（UTC 毫秒）。
 *
 * @param id         状态标识
 * @param tenantId   租户标识
 * @param ownerKey   归属主体标识
 * @param dimension  状态维度标签
 * @param value      推断出的判断内容
 * @param confidence 置信度，取值 {@code [0.0, 1.0]}
 * @param createdAt  创建时间戳（epoch 毫秒）
 * @param corrected  是否已被用户纠正
 */
public record MindStateEntry(
        String id,
        String tenantId,
        String ownerKey,
        String dimension,
        String value,
        double confidence,
        long createdAt,
        boolean corrected) {
}
