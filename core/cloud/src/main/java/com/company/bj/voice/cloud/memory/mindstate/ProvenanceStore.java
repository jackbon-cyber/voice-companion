package com.company.bj.voice.cloud.memory.mindstate;

import java.util.List;

/**
 * 溯源映射存储 —— 心智状态与情景证据之间的<b>双向</b>映射。
 *
 * <p><b>为什么必须是双向的</b>：
 * 只做「状态 → 证据」的单向映射时，
 * 用户问「你为什么这么说我」能答上来，
 * 但审计问「这条证据支撑了哪些判断」答不上来。
 * 单向映射只服务了一半的场景，
 * 而另一半（追溯一次推断影响了哪些后续行为）恰恰是审计与纠错的关键路径。
 *
 * <p><b>它与心智状态存储分开</b>：两者<b>故障域不同</b> ——
 * 溯源写入失败不应让心智状态的读写一起不可用。
 */
public interface ProvenanceStore {

    /**
     * 建立一条溯源关系：某条状态由某条证据支撑。
     *
     * <p><b>幂等</b>：重复建立同一条关系不应产生重复记录。
     *
     * @param stateId    状态标识
     * @param evidenceId 证据标识
     */
    void link(String stateId, String evidenceId);

    /**
     * 解除一条证据的全部溯源关系。
     *
     * <p><b>为什么按证据解除而不是按状态</b>：
     * 证据被删除时，它支撑的那些状态就<b>失去了依据</b> ——
     * 那条推断的置信度就不再成立。
     * 若只提供按状态解除，删除证据这条路径就没有对应的操作，
     * 而「删了证据却留着指向它的推断」是最隐蔽的一种数据不一致。
     *
     * @param evidenceId 证据标识
     */
    void unlink(String evidenceId);

    /**
     * 返回支撑某条状态的全部证据标识。
     *
     * @param stateId 状态标识
     * @return 证据标识列表
     */
    List<String> evidenceIdsOf(String stateId);

    /**
     * 返回被某条证据支撑的全部状态标识。
     *
     * @param evidenceId 证据标识
     * @return 状态标识列表
     */
    List<String> stateIdsOf(String evidenceId);
}
