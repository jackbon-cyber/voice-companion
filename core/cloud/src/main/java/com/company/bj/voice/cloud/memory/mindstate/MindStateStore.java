package com.company.bj.voice.cloud.memory.mindstate;

import java.util.List;
import java.util.Optional;

/**
 * 心智状态存储。
 *
 * <p><b>它与长期记忆存储是两种不同的东西</b>：
 * 长期记忆存「发生过的事」（客观、不可变）；
 * 心智状态存「推断出的判断」（可错、可纠正、可归档）。
 *
 * <p><b>本接口不收作用域入参</b> —— 作用域由实现经
 * {@link com.company.bj.voice.cloud.memory.ScopeResolver} 自行取得。
 * 这不是风格问题：接口一旦接受作用域参数，
 * 调用方就有了「传错作用域」的可能，
 * 而「读到别人的心智状态」是这类缺陷里最严重的一种。
 */
public interface MindStateStore {

    /**
     * 写入或更新一条心智状态。
     *
     * <p><b>幂等语义</b>：同一作用域内，同维度且语义等价的取值
     * 必须命中同一条记录（更新而非新增）——
     * 否则离线提炼每跑一次就多一批重复记录，
     * 而重复的推断会让召回结果被同一个判断刷屏。
     *
     * @param entry 心智状态记录
     * @return 写入后的记录
     */
    MindStateEntry upsert(MindStateEntry entry);

    /**
     * 读取某个维度下的活跃心智状态。
     *
     * @param dimension 状态维度标签
     * @return 该维度下的活跃状态列表
     */
    List<MindStateEntry> byDimension(String dimension);

    /**
     * 按标识读取一条心智状态。
     *
     * @param id 状态标识
     * @return 心智状态记录；不存在或不属于当前作用域时返回空
     */
    Optional<MindStateEntry> find(String id);

    /**
     * 列出当前作用域下已归档的心智状态。
     *
     * @param topK 返回条数上限
     * @return 已归档的状态列表
     */
    List<MindStateEntry> archived(int topK);

    /**
     * 归档一条心智状态 —— 覆盖后仍可追溯，而非直接删除。
     *
     * @param id 状态标识
     * @return 是否确实归档了一条
     */
    boolean archive(String id);

    /**
     * 纠正一条心智状态 —— 标记它已被用户纠正。
     *
     * <p><b>纠正的是推断，不是记录</b>：
     * 情景证据（用户说了什么）保持原样，只有这条推断被标记。
     *
     * @param id          状态标识
     * @param correctedBy 纠正来源
     * @return 是否确实纠正了一条
     */
    boolean correct(String id, String correctedBy);

    /**
     * 删除当前作用域下的全部心智状态（含归档版本）。
     *
     * @return 是否确实删除了状态
     */
    boolean deleteAll();
}
