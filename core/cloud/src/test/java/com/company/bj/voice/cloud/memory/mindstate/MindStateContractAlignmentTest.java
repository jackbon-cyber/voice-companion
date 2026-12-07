package com.company.bj.voice.cloud.memory.mindstate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.company.bj.voice.cloud.memory.intent.ReasonedIntent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 心智状态契约对齐守护 —— 校验「契约对齐文档 = 应用契约」。
 *
 * <p><b>它守住的是哪一侧</b>：
 * 底座构件未发布到公共仓库，应用侧无法依赖底座的 SPI 类 ——
 * 两边必须各写一份实现。两侧漂移的防线是<b>这份文档</b>：
 * 底座侧由 {@code MindStateContractAlignmentTest} 校验「文档 = 底座契约」，
 * 应用侧由本测试校验「文档 = 应用契约」。
 * 两边合起来构成<b>双向校验</b>。
 *
 * <p><b>为什么不断言字段类型</b>：
 * {@code createdAt} 在底座是 {@code java.time.Instant}，
 * 在应用侧是毫秒 {@code long} —— 两者语义等价（UTC 毫秒），但类型不同。
 * 断言类型会让「等价但不同形」成为违约项，
 * 而那恰恰是<b>有意为之</b>的差异。字段名与顺序才是真正的判据。
 */
class MindStateContractAlignmentTest {

    /** 契约对齐文档的相对路径。 */
    private static final String CONTRACT_PATH = "docs/contracts/mind-state-contract.md";

    /** 契约形态 JSON 块的标题。 */
    private static final String SHAPE_BLOCK_TITLE = "contract-shape";

    /** fenced 代码块匹配 —— 捕获语言标记与标题。 */
    private static final Pattern FENCED_BLOCK = Pattern.compile(
            "```(\\w*)\\s+(\\S+)\\s*\\R(.*?)```", Pattern.DOTALL);

    @Test
    @DisplayName("契约 对齐文档存在且含 contract-shape 块")
    void contractDocumentExistsWithShapeBlock() {
        String content = readContractDocument();

        assertFalse(content.isBlank(), "契约对齐文档必须存在 —— 它是两侧实现者唯一的同步点");
        assertFalse(extractShapeJson(content).isBlank(),
                "文档必须含标题为 " + SHAPE_BLOCK_TITLE + " 的 JSON 块 —— 守护测试据此抽取判据");
    }

    @Test
    @DisplayName("契约 文档声明的心智状态字段与 MindStateEntry 逐项一致")
    void documentedRecordFieldsMatchRecordComponents() {
        String content = readContractDocument();
        String shape = extractShapeJson(content);

        List<String> documented = readStringArray(shape, "mindStateRecordFields");
        List<String> actual = recordComponentNames(MindStateEntry.class);

        assertFalse(documented.isEmpty(), "文档声明的心智状态字段清单不能为空");
        assertEquals(actual, documented,
                "文档声明的字段名与顺序必须与 MindStateEntry 逐字一致 —— "
                        + "字段名漂移会让应用侧读到不存在的值");
    }

    @Test
    @DisplayName("契约 文档声明的维度与 MindStateDimension 各成员一致")
    void documentedDimensionsMatchEnumMembers() {
        String content = readContractDocument();
        String shape = extractShapeJson(content);

        List<String> documented = readStringArray(shape, "dimensions");

        assertEquals(MindStateDimension.labels(), documented,
                "文档声明的维度标签必须与枚举成员逐字一致 —— "
                        + "维度是心智状态的组织轴，标签漂移会让两边存到不同的桶里");
    }

    @Test
    @DisplayName("契约 文档声明的端口标识与三个心智状态端口一致")
    void documentedPortIdsMatchContract() {
        String content = readContractDocument();
        String shape = extractShapeJson(content);

        List<String> documented = readStringArray(shape, "portIds");

        assertEquals(List.of("memory.mindstate", "memory.provenance", "memory.intent"), documented,
                "文档声明的端口标识必须与底座契约逐字一致");
    }

    @Test
    @DisplayName("契约 文档声明的意图字段与 ReasonedIntent 逐项一致")
    void documentedIntentFieldsMatchRecordComponents() {
        String content = readContractDocument();
        String shape = extractShapeJson(content);

        List<String> documented = readStringArray(shape, "intentFields");
        List<String> actual = recordComponentNames(ReasonedIntent.class);

        assertFalse(documented.isEmpty(), "文档声明的意图字段清单不能为空");
        assertEquals(actual, documented,
                "文档声明的意图字段名与顺序必须与 ReasonedIntent 逐字一致");
    }

    @Test
    @DisplayName("契约 文档声明的治理闸要求齐备")
    void documentedGovernanceFlagsPresent() {
        String content = readContractDocument();
        String shape = extractShapeJson(content);

        assertTrue(readBoolean(shape, "provenanceBidirectional"),
                "溯源必须是双向映射 —— 单向映射让「这条判断凭什么成立」无从追溯");
        assertTrue(readBoolean(shape, "timeTruncationRequired"),
                "时间截断是必需的 —— 未来的判断会污染按时间排序的推理");
        assertTrue(readBoolean(shape, "intentBasisRequired"),
                "意图必须标注依据 —— 无依据的意图就是凭空猜测");
        assertTrue(readBoolean(shape, "intentReasoningReturnsOptional"),
                "意图推理必须返回 Optional —— 冷启动时宁可无意图，不要编一个无依据的意图");
    }

    @Test
    @DisplayName("契约 文档声明的置信度区间与实现一致")
    void documentedConfidenceRangeMatchesImplementation() {
        String content = readContractDocument();
        String shape = extractShapeJson(content);

        List<Double> range = readDoubleArray(shape, "confidenceRange");

        assertEquals(2, range.size(), "置信度区间必须显式声明 —— 隐含的区间无法被文档校验");
        assertEquals(0.0d, range.get(0), "置信度下界必须是 0.0");
        assertEquals(1.0d, range.get(1), "置信度上界必须是 1.0 —— 超过 1.0 的置信度是伪精确");
    }

    // ---- 工具方法 --------------------------------------------------------------------

    /**
     * 读取契约对齐文档。
     *
     * @return 文档内容
     */
    private static String readContractDocument() {
        Path path = locateContractDocument();
        try {
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new IllegalStateException("读取契约对齐文档失败: " + path, exception);
        }
    }

    /**
     * 定位契约对齐文档 —— 从当前目录向上找到含该文件的���一层。
     *
     * <p><b>为什么不写死相对路径</b>：
     * Surefire 的工作目录在不同环境下可能不同
     * （模块目录、工程根、或 IDE 指定目录）。
     * 写死 {@code ../docs} 会在某些环境下读不到文件 ——
     * 而读不到文件时，失败信息会指向「文档不存在」，实则是路径错了。
     *
     * @return 文档路径
     */
    private static Path locateContractDocument() {
        Path current = Path.of("").toAbsolutePath();
        while (current != null) {
            Path candidate = current.resolve(CONTRACT_PATH);
            if (Files.exists(candidate)) {
                return candidate;
            }
            current = current.getParent();
        }
        throw new IllegalStateException(
                "未能定位契约对齐文档（向上未找到 " + CONTRACT_PATH + "）");
    }

    /**
     * 从文档中抽取标题为 {@code contract-shape} 的 JSON 块内容。
     *
     * @param content 文档全文
     * @return JSON 块内容
     */
    private static String extractShapeJson(String content) {
        Matcher matcher = FENCED_BLOCK.matcher(content);
        while (matcher.find()) {
            String title = matcher.group(2);
            if (SHAPE_BLOCK_TITLE.equals(title)) {
                return matcher.group(3);
            }
        }
        throw new IllegalStateException(
                "契约对齐文档缺少标题为 " + SHAPE_BLOCK_TITLE + " 的 fenced JSON 块");
    }

    /**
     * 从 JSON 文本中读取字符串数组。
     *
     * @param json JSON 文本
     * @param key  键名
     * @return 字符串列表
     */
    private static List<String> readStringArray(String json, String key) {
        Matcher matcher = Pattern.compile(
                "\"" + Pattern.quote(key) + "\"\\s*:\\s*\\[([^\\]]*)]", Pattern.DOTALL).matcher(json);
        if (!matcher.find()) {
            throw new IllegalStateException("契约形态 JSON 缺少数组字段: " + key);
        }
        List<String> values = new ArrayList<>();
        Matcher element = Pattern.compile("\"([^\"]*)\"").matcher(matcher.group(1));
        while (element.find()) {
            values.add(element.group(1));
        }
        return values;
    }

    /**
     * 从 JSON 文本中读取数值数组。
     *
     * @param json JSON 文本
     * @param key  键名
     * @return 数值列表
     */
    private static List<Double> readDoubleArray(String json, String key) {
        Matcher matcher = Pattern.compile(
                "\"" + Pattern.quote(key) + "\"\\s*:\\s*\\[([^\\]]*)]", Pattern.DOTALL).matcher(json);
        if (!matcher.find()) {
            throw new IllegalStateException("契约形态 JSON 缺少数组字段: " + key);
        }
        List<Double> values = new ArrayList<>();
        Matcher element = Pattern.compile("(-?\\d+(?:\\.\\d+)?)").matcher(matcher.group(1));
        while (element.find()) {
            values.add(Double.valueOf(element.group(1)));
        }
        return values;
    }

    /**
     * 从 JSON 文本中读取布尔值。
     *
     * @param json JSON 文本
     * @param key  键名
     * @return 布尔值
     */
    private static boolean readBoolean(String json, String key) {
        Matcher matcher = Pattern.compile(
                "\"" + Pattern.quote(key) + "\"\\s*:\\s*(true|false)", Pattern.DOTALL).matcher(json);
        if (!matcher.find()) {
            throw new IllegalStateException("契约形态 JSON 缺少布尔字段: " + key);
        }
        return Boolean.parseBoolean(matcher.group(1));
    }

    /**
     * 反射读取 record 的组件名清单 —— 保持声明顺序。
     *
     * @param recordType record 类型
     * @return 组件名列表
     */
    private static List<String> recordComponentNames(Class<?> recordType) {
        List<String> names = new ArrayList<>();
        for (java.lang.reflect.RecordComponent component : recordType.getRecordComponents()) {
            names.add(component.getName());
        }
        return names;
    }
}
