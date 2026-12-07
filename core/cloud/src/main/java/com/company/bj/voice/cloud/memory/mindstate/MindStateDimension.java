package com.company.bj.voice.cloud.memory.mindstate;

/**
 * 心智状态维度。
 *
 * <p>维度是心智状态的<b>组织轴</b>：同一条记录只表达一个维度上的判断。
 * 不这样切分的话，「用户焦虑且偏好简短回答且信任我」会被写成一条记录 ——
 * 而这三个判断的<b>置信度、时效、纠正时机各不相同</b>，
 * 捆在一起就等于「整体作废或整体更新」，没有中间状态。
 *
 * <p>成员与底座契约<b>一一对应</b>，标签逐字相同 ——
 * 由 {@code MindStateContractAlignmentTest} 守住。
 * 标签漂移会让两边把状态存到不同的桶里，而读写各自都「看起来正常」。
 */
public enum MindStateDimension {

    /** 情绪状态 —— 用户当下的情绪基调。 */
    EMOTION("emotion"),

    /** 关系状态 —— 用户与助手之间的关系亲疏。 */
    RELATIONSHIP("relationship"),

    /** 偏好状态 —— 用户在交互上的稳定偏好。 */
    PREFERENCE("preference"),

    /** 转折点 —— 关系或情绪发生关键转折的事件。 */
    TURNING_POINT("turning_point"),

    /** 信任状态 —— 用户对助手的信任程度。 */
    TRUST("trust");

    /** 维度标签 —— 落库与跨仓对齐都用它。 */
    private final String label;

    /**
     * 构造维度。
     *
     * @param label 维度标签
     */
    MindStateDimension(String label) {
        this.label = label;
    }

    /**
     * 返回维度标签。
     *
     * @return 维度标签
     */
    public String label() {
        return label;
    }

    /**
     * 按标签解析维度。
     *
     * <p><b>未知标签必须抛异常而不是回落到某个默认值</b>：
     * 回落会让「拼错的维度名」静默写进默认维度 ——
     * 数据看上去正常，但那条状态被归错了类，
     * 而且归错了之后**没有任何迹象表明它归错了**。
     *
     * @param label 维度标签
     * @return 维度枚举
     * @throws IllegalArgumentException 标签为空白或不是已知维度时抛出
     */
    public static MindStateDimension fromLabel(String label) {
        if (label == null || label.isBlank()) {
            throw new IllegalArgumentException("维度标签不能为空");
        }
        String trimmed = label.trim();
        for (MindStateDimension dimension : values()) {
            if (dimension.label.equals(trimmed)) {
                return dimension;
            }
        }
        throw new IllegalArgumentException(
                "未知的维度标签: " + label + "，已知维度: " + labels());
    }

    /**
     * 返回全部维度标签。
     *
     * @return 维度标签列表
     */
    public static java.util.List<String> labels() {
        java.util.List<String> labels = new java.util.ArrayList<>(values().length);
        for (MindStateDimension dimension : values()) {
            labels.add(dimension.label);
        }
        return java.util.List.copyOf(labels);
    }
}
