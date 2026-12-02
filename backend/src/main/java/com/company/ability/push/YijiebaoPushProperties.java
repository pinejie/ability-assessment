package com.company.ability.push;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 易捷宝钉钉工作通知的部署配置（前缀 {@code push.yijiebao}）。
 *
 * <p><b>为什么 key 在这里、不在配置页</b>：与泛微的数据库口令同源 ——
 * 谁拿到这个 key 就等于拿到「以测评系统名义给任何人发钉钉」的权限（对方文档 §6.2 原话：
 * 「密钥保密…不要硬编码进前端、不要提交到公开仓库」）。而且它属于「这套部署连哪台机器、
 * 用谁的密钥」，不是「这个维度怎么推」。维度只记目标<b>名字</b>。</p>
 *
 * <p><b>为什么单列一个渠道、不复用泛微那个</b>：泛微是「写库让 OA 自己取」，
 * 易捷宝是「我方 POST 一个 HTTP 接口」—— 一个入队即结束，一个入队后还要有人去发。
 * 两者的 shape、失败处理、重试语义都不同，硬合并只会到处 if。</p>
 *
 * <pre>
 * push:
 *   yijiebao:
 *     default-target: yijiebao-ding
 *     targets:
 *       yijiebao-ding:
 *         url: http://125.122.14.20:8089/ashx/DingMessageHandler.ashx
 *         key: ${PUSH_YIJIEBAO_KEY:}
 *         action: sendassess      # CA 场景固定这个，跳转与登录态由对方负责
 *         single-title: 立即测评   # 卡片按钮文字
 * </pre>
 */
@Data
@Component
@ConfigurationProperties(prefix = "push.yijiebao")
public class YijiebaoPushProperties {

    /**
     * 维度没指定目标时用哪个。
     *
     * <p>与泛微那套同理：手工写库的行 {@code push_target} 可能为 null，
     * 那种行应当照旧走本渠道的默认目标，而不是变成「不推」。</p>
     */
    private String defaultTarget = "yijiebao-ding";

    /** 目标名 → 连接信息 */
    private Map<String, Target> targets = new LinkedHashMap<>();

    /**
     * 单次投递的连接 / 读超时（毫秒）。
     *
     * <p>读超时给到 10 秒：对方要落库、再等钉钉受理，实测往返在 1 秒内，
     * 但专线抖动时 3 秒会误判成失败。超时的代价是「可能重复发」，
     * 所以宁可等久一点，也别把成功当失败去重试。</p>
     */
    private int connectTimeoutMs = 5000;

    private int readTimeoutMs = 10000;

    /**
     * 一个投递目标。
     *
     * <p><b>url / key 两项齐了才算就绪</b>。缺任何一项的目标不出现在配置页的下拉里 ——
     * 让人选一个发不出去的目标，等于让人把推送配成静默失效。</p>
     */
    @Data
    public static class Target {

        /** 发送接口完整地址，仅支持 POST */
        private String url;

        /** 调用密钥。校验失败时对方直接拒绝发送（文档 §7） */
        private String key;

        /**
         * {@code sendassess}（固定跳测评页、登录态由对方完成）或 {@code send}（自定义跳转）。
         *
         * <p><b>只有 sendassess 能省掉登录</b>：点击后走对方钉钉小程序的身份识别，
         * 再打开测评页时人已经是登录态。{@code send} 只是把链接塞进卡片，
         * 用户点开落在我们的登录页上 —— 对他们来说等于「消息里那个链接打不开」。
         * 留成可配置是为了对方接口变动时能一行切换，不是让人随便改。</p>
         */
        private String action = "sendassess";

        /** 卡片按钮文字 */
        private String singleTitle = "立即测评";

        public boolean ready() {
            return notBlank(url) && notBlank(key);
        }

        private static boolean notBlank(String s) {
            return s != null && !s.isBlank();
        }
    }
}
