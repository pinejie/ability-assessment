package com.company.ability.security.provider;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 按「字段路径」从 JSON 响应里取值，支持点号表示嵌套。
 *
 * <p><b>为什么需要它</b>：配置里的「用户标识字段」原本只当顶层字段名用
 * （{@code response.path(field)}）。而泛微 {@code /sso/oauth2.0/profile} 的工号
 * 不在顶层，在 {@code attributes.workcode} 下 —— 顶层 {@code id} 是登录名。
 * 两套泛微的这个接口都把人员属性收在 {@code attributes} 里，只认顶层就取不到工号。</p>
 *
 * <p><b>为什么不能直接 {@code path("attributes.workcode")}</b>：{@link JsonNode#path(String)}
 * 只查<b>单个字段名</b>，点号不会被当作层级分隔符 —— 它会去找一个名字字面等于
 * {@code "attributes.workcode"} 的字段，找不到就返回 {@code MissingNode}，
 * 于是配置页上填得再对也取不到值。这条已实测确认，不是推测。</p>
 *
 * <p><b>为什么做成公共工具而不是各 Provider 各写一遍</b>：weaver / oauth2 / ticket
 * 三个协议都从配置里读字段名，行为必须一致 —— 同一栏配置在 A 协议支持嵌套、
 * 在 B 协议不支持，是最难排查的一类问题。改一处、三处同时生效。</p>
 */
final class JsonFieldPath {

    private JsonFieldPath() {
    }

    /**
     * 按点号路径取值。
     *
     * <p>路径上任一段不存在都返回 {@code null}（而不是抛异常）：调用方拿 null
     * 就能走「缺少字段 X」的统一报错，那里还带着实际字段名，比栈信息有用。</p>
     *
     * <p>只去前后空白，<b>不做其它规整</b>：前导零是身份值的一部分
     * （工号 {@code 00123} 与 {@code 123} 是两个人）。</p>
     *
     * @param root 响应根节点，可为 null
     * @param path 配置里的字段路径，如 {@code id} 或 {@code attributes.workcode}
     * @return 取到的文本值；任一段缺失、或末节点为空值/空白时返回 null
     */
    static String text(JsonNode root, String path) {
        if (root == null || path == null || path.isBlank()) {
            return null;
        }
        JsonNode node = root;
        for (String segment : path.trim().split("\\.")) {
            if (segment.isEmpty()) {
                return null;
            }
            node = node.path(segment);
        }
        String value = node.asText(null);
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
