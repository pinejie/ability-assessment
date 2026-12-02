package com.company.ability.push;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 泛微推送目标的部署配置（前缀 {@code push.weaver}）。
 *
 * <p><b>为什么连接信息在这里、不在配置页</b>：数据库账号密码一旦能被人从页面上填，
 * 就等于把泛微的库钥匙开放给任何一个能打开配置页的人；而且它属于「这套部署连哪台机器」，
 * 不是「这个维度怎么推」—— 前者是运维事实，后者是业务配置。维度只记目标<b>名字</b>。</p>
 *
 * <p><b>两套泛微 = 两个目标，不是两个渠道</b>：两边的代码完全一样，差别只有
 * 「连哪个库」「消息类型码多少」「人员 id 怎么换」。所以一个 {@code weaver} 渠道，
 * 下面挂几个 target 就行。</p>
 *
 * <pre>
 * push:
 *   weaver:
 *     default-target: oa-8080
 *     targets:
 *       oa-8080:                      # 老泛微（与测评同库，id 直接可用）
 *         url: jdbc:sqlserver://...
 *         username: ...
 *         password: ...
 *         default-msg-type: 596
 *         resolve-by: none
 *       oa-7080:                      # 新泛微（另一套库，id 要按工号换）
 *         url: ${PUSH_WEAVER_NEW_DB_URL:}
 *         username: ${PUSH_WEAVER_NEW_DB_USER:}
 *         password: ${PUSH_WEAVER_NEW_DB_PASSWORD:}
 *         default-msg-type: ${PUSH_WEAVER_NEW_MSG_TYPE:596}
 *         resolve-by: workcode
 * </pre>
 */
@Data
@Component
@ConfigurationProperties(prefix = "push.weaver")
public class WeaverPushProperties {

    /**
     * 维度没有指定目标时用哪个。
     *
     * <p>必须给：老维度升级上来时 {@code push_target} 有默认值，但手工写库的行可能为 null，
     * 那种行应当照旧推到老泛微，而不是变成「不推」。</p>
     */
    private String defaultTarget = "oa-8080";

    /** 目标名 → 连接信息 */
    private Map<String, Target> targets = new LinkedHashMap<>();

    /**
     * 一个目标库。
     *
     * <p><b>url / username / password 三项齐了才算就绪</b>（或声明 {@code primary: true}
     * 用应用自己的数据源）。缺任何一项的目的一律不出现在
     * 配置页的下拉里 —— 让人选一个连不上的目标，等于让人把推送配成静默失效。</p>
     */
    @Data
    public static class Target {

        /**
         * 直接用应用自己的数据源（老泛微：测评与泛微同库，本来就连着）。
         *
         * <p>为 true 时下面三项都不用填，也不会有第二个连接池。这是<b>存量行为的默认</b>——
         * 升级前所有消息都写在本库里，升级后必须一模一样，不能因为重构多出一个连不上的池。</p>
         */
        private boolean primary;

        /** JDBC 地址，库名必须是那套泛微的 ecology */
        private String url;

        private String username;

        private String password;

        /**
         * 消息类型码：对方 {@code ECOLOGY_MESSAGE_TYPE.id}。
         *
         * <p>两套泛微的类型码各自独立（老的是 596），所以这是<b>目标</b>的属性而不是渠道的常量。
         * 维度配置里可以在 {@code push_extra_json} 覆盖它，用于「同一套泛微里给不同维度
         * 用不同分类」这种少数情况。</p>
         */
        private Integer defaultMsgType;

        /**
         * 收件人 id 怎么换算到目标库的 {@code HrmResource.id}。
         *
         * <ul>
         *   <li>{@code none} —— 目标库就是测评自己的库（老泛微），id 直接可用，不查</li>
         *   <li>{@code workcode} / {@code loginid} —— 目标库是另一套系统，按这个字段查一次</li>
         * </ul>
         *
         * <p><b>为什么可以不换算、但不能猜</b>：两套泛微的同一个人 id 完全不同
         * （实测老 4345 / 新 1414 是同一个人），拿老 id 往新库写，消息会发给一个不相干的人 ——
         * 这比发不出去严重得多。所以缺省值是 {@code none}（只对同库部署正确），
         * 跨库部署必须显式写成 workcode。</p>
         */
        private String resolveBy = "none";

        /**
         * 这个目标现在能不能推。
         *
         * <p>三条都要：连得上（或声明 primary）、<b>且消息类型码已登记</b>。
         * 类型码是必须的 —— 泛微按它决定消息落到哪个分类，写 0 或猜一个值，
         * 消息会进不相干的地方。</p>
         */
        public boolean ready() {
            boolean connected = primary
                    || (notBlank(url) && notBlank(username) && notBlank(password));
            return connected && defaultMsgType != null && defaultMsgType > 0;
        }

        private static boolean notBlank(String s) {
            return s != null && !s.isBlank();
        }
    }
}
