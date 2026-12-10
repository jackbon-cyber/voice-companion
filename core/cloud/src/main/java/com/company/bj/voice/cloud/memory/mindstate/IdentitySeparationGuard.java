package com.company.bj.voice.cloud.memory.mindstate;

import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 身份来源分离闸 —— 同一内容不得同时归属用户事实与角色扮演信息。
 *
 * <p>心智状态的推断可能来自两个来源：用户陈述的事实、角色扮演设定里的虚构内容。
 * 两者混在一起时，一条「角色设定」会被当成「用户真的这样」而写进记忆，
 * 后续召回再把它当事实说出。归属含糊的条目宁可拒绝、计数告警，
 * 也不要让它含糊地落库。
 *
 * <p><b>判定口径</b>：候选状态的取值经语义指纹归一后，同时命中用户事实集合
 * 与角色事实集合，即视为混合归属而拒绝。
 */
public class IdentitySeparationGuard implements MindStateGuard {

    /** 日志器。 */
    private static final Logger LOGGER =
            LoggerFactory.getLogger(IdentitySeparationGuard.class);

    /** 用户事实集合（原文）。 */
    private final Set<String> userFacts;

    /** 角色扮演事实集合（原文）。 */
    private final Set<String> personaFacts;

    /**
     * 构造身份来源分离闸。
     *
     * @param userFacts    用户事实集合；不可为 {@code null}
     * @param personaFacts 角色扮演事实集合；不可为 {@code null}
     * @throws IllegalArgumentException 参数为 {@code null} 时抛出
     */
    public IdentitySeparationGuard(Set<String> userFacts, Set<String> personaFacts) {
        if (userFacts == null || personaFacts == null) {
            throw new IllegalArgumentException("用户事实与角色事实集合不能为空");
        }
        this.userFacts = Set.copyOf(userFacts);
        this.personaFacts = Set.copyOf(personaFacts);
    }

    @Override
    public MindStateEntry admit(MindStateEntry entry) {
        if (entry == null) {
            return null;
        }
        boolean fromUser = containsFact(userFacts, entry.value());
        boolean fromPersona = containsFact(personaFacts, entry.value());
        if (fromUser && fromPersona) {
            LOGGER.warn("心智状态归属混合（用户事实与角色扮演同时命中），拒绝落库: value={}",
                    entry.value());
            return null;
        }
        return entry;
    }

    /**
     * 判断集合中是否存在与给定取值语义等价的事实。
     *
     * @param facts 事实集合
     * @param value 待判取值
     * @return 命中返回 {@code true}
     */
    private static boolean containsFact(Set<String> facts, String value) {
        for (String fact : facts) {
            if (com.company.bj.voice.cloud.memory.companion.SemanticFingerprint
                    .equivalent(fact, value)) {
                return true;
            }
        }
        return false;
    }
}
