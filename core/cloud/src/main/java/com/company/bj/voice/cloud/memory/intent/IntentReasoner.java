package com.company.bj.voice.cloud.memory.intent;

import com.company.bj.voice.cloud.memory.mindstate.MindStateEntry;
import java.util.List;
import java.util.Optional;

/**
 * 意图推理器 —— 「先想再搜」里的「想」。
 *
 * <p><b>它是一个独立的环节，不是一次检索前的提示词技巧</b>：
 * 规格要求意图推理有<b>明确的输入与输出</b>，
 * 且它的输出（结构化意图）是检索的<b>唯一</b>输入形态。
 * 降级成「检索前调一下提示词」会让这一步变得不可观测、不可消融 ——
 * 而效果恰恰需要靠消融来验证。
 *
 * <p><b>为什么返回 {@link Optional}</b>：
 * 无可用状态时<b>没有依据</b>，因此<b>没有意图</b> ——
 * 而不是「一条没有依据的意图」。
 * 返回 {@code Optional.empty()} 让「冷启动」成为可表达的状态，
 * 而不是靠一个空列表糊弄过去。
 */
public interface IntentReasoner {

    /**
     * 产出此刻的检索意图。
     *
     * @param currentContext   当前对话上下文；不可为 {@code null}
     * @param persona          角色设定；可为 {@code null}
     * @param accessibleStates 当前可访问的心智状态；不可为 {@code null}
     * @param nowMillis        当前时刻（epoch 毫秒）；不可为负
     * @return 结构化意图；无可用依据时返回空
     */
    Optional<ReasonedIntent> reason(
            String currentContext,
            String persona,
            List<MindStateEntry> accessibleStates,
            long nowMillis);
}
