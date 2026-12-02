package com.company.ability.security.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 字段路径取值：顶层与嵌套都要能取到，取不到要干净地返回 null。
 *
 * <p>这套用例的存在理由：{@code JsonNode.path("a.b")} 只查单个字段名、不认点号，
 * 于是「配置填对了却取不到值」曾经是个真实故障。这里把两种形态都钉死。</p>
 */
class JsonFieldPathTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 泛微 profile 真实形态（取自《异构系统接入OAuth2认证开发说明》1.3 节示例） */
    private static final String PROFILE = """
            {
              "msg": "SUCCESS",
              "code": "0",
              "status": 200,
              "id": "yhm01",
              "attributes": {
                "id": 3,
                "workcode": "70053341",
                "certificatenum": "320621199211072048",
                "mobile": "13666638888",
                "email": "yhm01@weaver.cn"
              }
            }
            """;

    private static JsonNode profile() throws Exception {
        return MAPPER.readTree(PROFILE);
    }

    @Test
    @DisplayName("顶层字段：配 id 取到登录名")
    void topLevel() throws Exception {
        assertThat(JsonFieldPath.text(profile(), "id")).isEqualTo("yhm01");
    }

    @Test
    @DisplayName("嵌套字段：配 attributes.workcode 取到工号，而不是登录名")
    void nested() throws Exception {
        assertThat(JsonFieldPath.text(profile(), "attributes.workcode")).isEqualTo("70053341");
    }

    @Test
    @DisplayName("点号路径直传 path() 取不到 —— 这正是本工具类要解决的问题")
    void dotPathIsNotNativePath() throws Exception {
        // 保留这条，防止有人把 JsonFieldPath 改回 response.path(field)
        assertThat(profile().path("attributes.workcode").asText(null)).isNull();
        assertThat(profile().path("attributes").path("workcode").asText(null)).isEqualTo("70053341");
    }

    @Test
    @DisplayName("多层嵌套")
    void deepNested() throws Exception {
        JsonNode node = MAPPER.readTree("{\"a\":{\"b\":{\"c\":\"deep\"}}}");
        assertThat(JsonFieldPath.text(node, "a.b.c")).isEqualTo("deep");
    }

    @Test
    @DisplayName("数字型字段转成文本（attributes.id 是 number）")
    void numeric() throws Exception {
        assertThat(JsonFieldPath.text(profile(), "attributes.id")).isEqualTo("3");
    }

    @Test
    @DisplayName("前导零不丢：00123 与 123 是两个不同的人")
    void leadingZero() throws Exception {
        JsonNode node = MAPPER.readTree("{\"attributes\":{\"workcode\":\"00123\"}}");
        assertThat(JsonFieldPath.text(node, "attributes.workcode")).isEqualTo("00123");
    }

    @Test
    @DisplayName("前后空白去掉")
    void trimsSurroundingWhitespace() throws Exception {
        JsonNode node = MAPPER.readTree("{\"id\":\"  yhm01  \"}");
        assertThat(JsonFieldPath.text(node, "id")).isEqualTo("yhm01");
    }

    @Test
    @DisplayName("字段不存在 / 中间层不存在 / 空值 / 空白，一律返回 null")
    void missingReturnsNull() throws Exception {
        JsonNode node = profile();
        assertThat(JsonFieldPath.text(node, "nope")).isNull();
        assertThat(JsonFieldPath.text(node, "nope.deeper")).isNull();
        assertThat(JsonFieldPath.text(node, "attributes.nope")).isNull();
        assertThat(JsonFieldPath.text(MAPPER.readTree("{\"id\":\"\"}"), "id")).isNull();
        assertThat(JsonFieldPath.text(MAPPER.readTree("{\"id\":\"   \"}"), "id")).isNull();
        assertThat(JsonFieldPath.text(MAPPER.readTree("{\"id\":null}"), "id")).isNull();
    }

    @Test
    @DisplayName("路径为空 / 为 null / 含空段，返回 null 而不是抛异常")
    void blankPathReturnsNull() throws Exception {
        JsonNode node = profile();
        assertThat(JsonFieldPath.text(node, null)).isNull();
        assertThat(JsonFieldPath.text(node, "")).isNull();
        assertThat(JsonFieldPath.text(node, "   ")).isNull();
        assertThat(JsonFieldPath.text(node, "attributes..workcode")).isNull();
        assertThat(JsonFieldPath.text(node, ".attributes")).isNull();
    }

    @Test
    @DisplayName("根节点为 null 时不抛 NPE")
    void nullRoot() {
        assertThat(JsonFieldPath.text(null, "id")).isNull();
    }

    @Test
    @DisplayName("路径走到数组上时取不到（不把数组当对象往里猜）")
    void arrayNode() throws Exception {
        JsonNode node = MAPPER.readTree("{\"list\":[{\"workcode\":\"x\"}]}");
        assertThat(JsonFieldPath.text(node, "list.workcode")).isNull();
    }
}
