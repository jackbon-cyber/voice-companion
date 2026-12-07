package com.company.bj.voice.cloud.memory.intent;

import com.company.bj.voice.cloud.memory.mindstate.MindStateEntry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * 模型驱动的意图推理器 —— 「先想」的生产实现。
 *
 * <p><b>为什么模型调用是函数式入参</b>：
 * 本类<b>不引入新的模型客户端类型</b> ——
 * 客户端形态由装配层决定，而这里只需要「给一段提示词、拿一段文本」。
 * 用 {@link Function} 承载这一点，既让本类<b>可测</b>
 * （不需要真实模型），又不把客户端形态焊进推理逻辑。
 *
 * <p><b>为什么模型不可用时降级而不是抛异常</b>：
 * 意图推理只是「检索前的加成」——
 * 它失败时整条链路仍应能以原话继续。
 * 一次模型抖动若直接抛异常，整轮对话就断了。
 * 降级产出结构完整、依据合法的意图，并把降级事实标记在意图上，
 * 于是「这次推理是降级的」会随意图一路走到下游，而不是只留在日志里。
 *
 * <p><b>为什么模型输出无法解析时不能直接透传</b>：
 * 模型可能回一段散文。把散文当「意图概述」直接透传，
 * 下游拿到的就是一条<b>看似正常、实则未经结构化</b>的意图 ——
 * 它会一路流到检索输入，而检索无法察觉它不是结构化的。
 */
public class LlmIntentReasoner implements IntentReasoner {

    /** 系统提示词 —— 规定模型必须输出结构化 JSON。 */
    private static final String SYSTEM_PROMPT = """
            你是一个对话系统的「先想」环节。
            根据给定的当前上下文、角色设定与已有心智状态，判断此刻应当想起什么。
            只输出 JSON 对象，不要输出任何解释文字或代码块标记。
            JSON 必须包含三个字段：
              intentSummary —— 一句话说明此刻需要什么证据；
              retrievalKeywords —— 检索关键词组成的字符串数组；
              basisStateIds —— 依据的心智状态标识组成的字符串数组。
            basisStateIds 只能取自给定的状态标识，不得编造。
            """;

    /** 传给模型的状态数量上限 —— 过多会让提示词过长且稀释注意力。 */
    private static final int MAX_STATES_TO_MODEL = 12;

    /** 模型标识。 */
    private final String modelName;

    /** 模型调用 —— 接收构造好的提示词，返回模型原始输出文本。 */
    private final Function<String, String> modelInvoker;

    /** 降级实现 —— 模型不可用时接管。 */
    private final FallbackIntentReasoner fallback;

    /**
     * 构造模型推理器。
     *
     * @param modelInvoker 模型调用；接收提示词、返回模型原始输出文本
     * @param modelName    模型标识；不可为空白
     * @throws IllegalArgumentException 参数非法时抛出
     */
    public LlmIntentReasoner(Function<String, String> modelInvoker, String modelName) {
        if (modelInvoker == null) {
            throw new IllegalArgumentException("模型调用不能为空");
        }
        if (modelName == null || modelName.isBlank()) {
            throw new IllegalArgumentException("模型标识不能为空");
        }
        this.modelInvoker = modelInvoker;
        this.modelName = modelName.trim();
        this.fallback = new FallbackIntentReasoner();
    }

    @Override
    public Optional<ReasonedIntent> reason(
            String currentContext,
            String persona,
            List<MindStateEntry> accessibleStates,
            long nowMillis) {
        if (currentContext == null) {
            throw new IllegalArgumentException("当前对话上下文不能为空");
        }
        if (accessibleStates == null) {
            throw new IllegalArgumentException("可访问的心智状态不能为空");
        }

        // 时间截断在调用模型之前 —— 不依赖模型自觉。
        List<MindStateEntry> usable = usableStates(accessibleStates, nowMillis);
        if (usable.isEmpty()) {
            // 没有合法依据 ⇒ 没有意图，而不是「无依据的意图」。
            return Optional.empty();
        }

        try {
            String output = modelInvoker.apply(
                    SYSTEM_PROMPT + "\n" + buildUserPrompt(currentContext, persona, usable));
            return Optional.of(parseIntent(output));
        } catch (RuntimeException exception) {
            // 模型不可用、输出无法解析、依据不合法 —— 都归到降级路径。
            // 降级事实由降级产出的意图承载 —— 它会随意图走到下游。
            return fallback.reason(currentContext, persona, accessibleStates, nowMillis)
                    .map(intent -> new ReasonedIntent(
                            intent.intentSummary(),
                            intent.retrievalKeywords(),
                            intent.basisStateIds(),
                            true));
        }
    }

    /**
     * 筛出发生时间不晚于「此刻」的状态。
     *
     * @param states     全部可访问状态
     * @param nowMillis  当前时刻
     * @return 发生时间不晚于 {@code nowMillis} 的状态；按发生时间倒序
     */
    private static List<MindStateEntry> usableStates(
            List<MindStateEntry> states, long nowMillis) {
        List<MindStateEntry> usable = new ArrayList<>();
        for (MindStateEntry state : states) {
            if (state != null && state.createdAt() <= nowMillis) {
                usable.add(state);
            }
        }
        usable.sort(Comparator.comparingLong(MindStateEntry::createdAt).reversed());
        return usable;
    }

    /**
     * 构造用户提示词 —— 把上下文、角色与可用的心智状态摆给模型。
     *
     * @param currentContext 当前对话上下文
     * @param persona        角色设定；可为 {@code null}
     * @param usable         已按时间截断的可引用状态
     * @return 用户提示词
     */
    private static String buildUserPrompt(
            String currentContext, String persona, List<MindStateEntry> usable) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("当前上下文：\n").append(currentContext).append('\n');
        if (persona != null && !persona.isBlank()) {
            prompt.append("角色设定：\n").append(persona).append('\n');
        }
        prompt.append("可用的心智状态：\n");
        int limit = Math.min(usable.size(), MAX_STATES_TO_MODEL);
        for (int index = 0; index < limit; index++) {
            MindStateEntry state = usable.get(index);
            prompt.append("- ")
                    .append(state.id())
                    .append('（')
                    .append(state.dimension())
                    .append("：")
                    .append(state.value())
                    .append("，置信度 ")
                    .append(state.confidence())
                    .append("）\n");
        }
        return prompt.toString();
    }

    /**
     * 解析模型输出为结构化意图。
     *
     * <p><b>为什么解析失败要抛出去而不是返回半成品</b>：
     * 解析失败意味着模型没有给出可用的结构 ——
     * 拼一个「意图概述 = 原始输出」出来会让下游拿到一条看似正常、
     * 实则未经结构化的意图。抛出去由调用方转降级路径，
     * 降级产出的是<b>真正结构完整</b>的意图。
     *
     * @param output 模型输出文本
     * @return 结构化意图
     * @throws IllegalArgumentException 输出无法解析为合法意图时抛出
     */
    private static ReasonedIntent parseIntent(String output) {
        String json = extractJsonObject(output);
        String summary = readString(json, "intentSummary");
        List<String> keywords = readStringArray(json, "retrievalKeywords");
        List<String> basis = readStringArray(json, "basisStateIds");

        if (summary == null || summary.isBlank()) {
            throw new IllegalArgumentException("模型输出缺少意图概述");
        }
        if (keywords.isEmpty()) {
            throw new IllegalArgumentException("模型输出缺少检索关键词");
        }
        if (basis.isEmpty()) {
            // 无依据的意图在契约层不可表示 ——
            // 宁可让这次推理降级，也不造一条没有依据的意图。
            throw new IllegalArgumentException("模型输出缺少依据状态标识");
        }
        return new ReasonedIntent(summary, keywords, basis, false);
    }

    /**
     * 从模型输出中取出 JSON 对象文本。
     *
     * <p><b>为什么要剥掉代码块标记</b>：
     * 模型经常把 JSON 包在 {@code ```json} 里 ——
     * 那是<b>呈现约定</b>，不是数据本身。
     * 不剥掉会让明明合规的输出被判为「解析失败」，
     * 于是模型每次都在降级 —— 降级成了常态而非例外。
     *
     * @param output 模型输出文本
     * @return JSON 对象文本
     * @throws IllegalArgumentException 找不到 JSON 对象时抛出
     */
    private static String extractJsonObject(String output) {
        if (output == null) {
            throw new IllegalArgumentException("模型输出不能为空");
        }
        int start = output.indexOf('{');
        int end = output.lastIndexOf('}');
        if (start < 0 || end < start) {
            throw new IllegalArgumentException("模型输出中没有 JSON 对象: " + output);
        }
        return output.substring(start, end + 1);
    }

    /**
     * 从 JSON 文本中读出字符串字段。
     *
     * @param json JSON 文本
     * @param key  键名
     * @return 字符串值；未找到时返回 {@code null}
     */
    private static String readString(String json, String key) {
        String marker = "\"" + key + "\"";
        int keyIndex = json.indexOf(marker);
        if (keyIndex < 0) {
            return null;
        }
        int colonIndex = json.indexOf(':', keyIndex + marker.length());
        if (colonIndex < 0) {
            return null;
        }
        int quoteStart = json.indexOf('"', colonIndex);
        if (quoteStart < 0) {
            return null;
        }
        StringBuilder value = new StringBuilder();
        for (int index = quoteStart + 1; index < json.length(); index++) {
            char character = json.charAt(index);
            if (character == '\\' && index + 1 < json.length()) {
                value.append(json.charAt(index + 1));
                index++;
                continue;
            }
            if (character == '"') {
                return value.toString();
            }
            value.append(character);
        }
        return null;
    }

    /**
     * 从 JSON 文本中读出字符串数组字段。
     *
     * <p><b>为什么用轻量扫描而不引入 JSON 库</b>：
     * 本层只取几个标量字段，引入 JSON 库会扩大依赖面。
     *
     * @param json JSON 文本
     * @param key  键名
     * @return 字符串清单；字段缺失或为空时返回空列表
     */
    private static List<String> readStringArray(String json, String key) {
        String marker = "\"" + key + "\"";
        int keyIndex = json.indexOf(marker);
        if (keyIndex < 0) {
            return List.of();
        }
        int arrayStart = json.indexOf('[', keyIndex);
        if (arrayStart < 0) {
            return List.of();
        }
        int arrayEnd = json.indexOf(']', arrayStart);
        if (arrayEnd < 0) {
            return List.of();
        }
        String array = json.substring(arrayStart + 1, arrayEnd);

        Set<String> values = new LinkedHashSet<>();
        int cursor = 0;
        while (cursor < array.length()) {
            int quoteStart = array.indexOf('"', cursor);
            if (quoteStart < 0) {
                break;
            }
            int quoteEnd = array.indexOf('"', quoteStart + 1);
            if (quoteEnd < 0) {
                break;
            }
            String value = array.substring(quoteStart + 1, quoteEnd).trim();
            if (!value.isEmpty()) {
                values.add(value);
            }
            cursor = quoteEnd + 1;
        }
        return List.copyOf(values);
    }
}
