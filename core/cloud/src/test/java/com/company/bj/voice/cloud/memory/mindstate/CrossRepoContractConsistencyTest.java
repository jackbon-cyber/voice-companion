package com.company.bj.voice.cloud.memory.mindstate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.company.bj.voice.cloud.memory.intent.IntentReasoner;
import com.company.bj.voice.cloud.memory.intent.ReasonedIntent;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 跨仓契约一致性校验 —— 应用侧实现与契约形态的双向守护。
 *
 * <p>真正的跨仓一致性由两份逐字相同的契约文档 + 两侧各自的
 * 「文档 ↔ 代码」测试共同保证。本类额外断言 {@code contract-shape} 块的
 * SHA-256 指纹：任一侧单改文档而漏改指纹都会被拦下。
 * 改契约时必须同步更新指纹常量，且两侧文档保持逐字相同。
 */
class CrossRepoContractConsistencyTest {

    /** 已知良好指纹（2026-12-10 与底座文档逐字对齐时的块内容哈希）。 */
    private static final String EXPECTED_SHAPE_SHA256 =
            "361fd728322071e5531d4022685b7999363474cba6de71677f31916c86f22622";

    private static final String CONTRACT_PATH = "docs/contracts/mind-state-contract.md";

    @Test
    @DisplayName("契约形态块 SHA-256 与已知良好指纹一致（双仓相对照）")
    void shapeFingerprintMatchesKnownGood() {
        String shape = extractShapeJson(readContractDocument());
        assertEquals(EXPECTED_SHAPE_SHA256, sha256(shape.trim()),
                "contract-shape 块已变更 —— 若为有意契约变更，须同步底座文档并更新本指纹");
    }

    @Test
    @DisplayName("MindStateEntry 字段名单与文档声明一致")
    void entryFieldsMatchDocument() {
        String shape = extractShapeJson(readContractDocument());
        assertEquals(recordComponentNames(MindStateEntry.class),
                readStringArray(shape, "mindStateRecordFields"));
    }

    @Test
    @DisplayName("MindStateDimension 标签集合与文档声明一致")
    void dimensionLabelsMatchDocument() {
        String shape = extractShapeJson(readContractDocument());
        assertEquals(MindStateDimension.labels(), readStringArray(shape, "dimensions"));
    }

    @Test
    @DisplayName("ReasonedIntent 字段名单与文档声明一致")
    void intentFieldsMatchDocument() {
        String shape = extractShapeJson(readContractDocument());
        assertEquals(recordComponentNames(ReasonedIntent.class),
                readStringArray(shape, "intentFields"));
    }

    @Test
    @DisplayName("IntentReasoner 方法签名与底座 IntentReasoningPort 同形（reason/4 参）")
    void reasonerSignatureMatchesPlatformPort() {
        List<Method> methods = new ArrayList<>();
        for (Method method : IntentReasoner.class.getDeclaredMethods()) {
            if (!method.isSynthetic()) {
                methods.add(method);
            }
        }
        assertEquals(1, methods.size(), "意图推理端口应只有一个方法");
        assertEquals("reason", methods.get(0).getName());
        assertEquals(4, methods.get(0).getParameterCount(),
                "reason(currentContext, persona, accessibleStates, now) 四参 —— 与底座同形");
        assertTrue(java.util.Optional.class.isAssignableFrom(
                methods.get(0).getReturnType()), "必须返回 Optional —— 冷启动无意图而非无依据意图");
    }

    // ---- 工具方法 --------------------------------------------------------------------

    private static String readContractDocument() {
        Path path = locateContractDocument();
        try {
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取契约对齐文档失败: " + path, e);
        }
    }

    private static Path locateContractDocument() {
        Path current = Path.of("").toAbsolutePath();
        while (current != null) {
            Path candidate = current.resolve(CONTRACT_PATH);
            if (Files.exists(candidate)) {
                return candidate;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("未能定位契约对齐文档（向上未找到 " + CONTRACT_PATH + "）");
    }

    private static String extractShapeJson(String content) {
        Matcher matcher = Pattern.compile(
                "```(\\w*)\\s+(\\S+)\\s*\\R(.*?)```", Pattern.DOTALL).matcher(content);
        while (matcher.find()) {
            if ("contract-shape".equals(matcher.group(2))) {
                return matcher.group(3);
            }
        }
        throw new IllegalStateException("契约对齐文档缺少 contract-shape 块");
    }

    private static List<String> readStringArray(String json, String key) {
        Matcher matcher = Pattern.compile(
                "\"" + Pattern.quote(key) + "\"\\s*:\\s*\\[([^\\]]*)]",
                Pattern.DOTALL).matcher(json);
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

    private static List<String> recordComponentNames(Class<?> recordType) {
        List<String> names = new ArrayList<>();
        for (java.lang.reflect.RecordComponent component : recordType.getRecordComponents()) {
            names.add(component.getName());
        }
        return names;
    }

    private static String sha256(String text) {
        try {
            // 行尾规范化：Windows 检出可能为 CRLF，内容相同不应误判漂移。
            String normalized = text.replace("\r\n", "\n").replace("\r", "\n");
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(
                    digest.digest(normalized.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
