package com.company.ability.push;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 泛微渠道：往某套泛微的 {@code uf_push_msg} 队列里写一行，由那套泛微里的
 * {@code PushMsgJob} 定时取走并调 {@code Util_Message.sendAndpublishMessage} 发出。
 *
 * <p><b>为什么只写库、不调接口</b>：{@code sendAndpublishMessage} 是泛微里的 Java
 * 静态方法，不是 HTTP 端点 —— 测评后端拿不到（§8.1 已核实）。写库之后，跨系统交互
 * 从「同步 HTTP」降级成「异步消息表」，任一方停机都不影响另一方主流程。</p>
 *
 * <p><b>两套泛微共用这一个类</b>：老环境里测评与泛微同库（{@code primary}），
 * 新环境是另一台库（自建连接池）。除了「连哪个库」和「人员 id 怎么换」，
 * 两边的逻辑一字不差 —— 拆成两个类只会变成互相抄。</p>
 */
@Slf4j
@Component
public class WeaverPushChannel implements PushChannel {

    public static final String TYPE = "weaver";

    /** 正文上限：泛微 truncateMessage 会截断，超了就是半个链接 */
    private static final int CONTENT_MAX = 500;

    private static final String INSERT_SQL =
            "INSERT INTO uf_push_msg (receiver_id, msg_type, title, content, "
                    + "pc_url, mobile_url, status, channel) VALUES (?, ?, ?, ?, ?, ?, 0, ?)";

    private final WeaverPushProperties properties;

    /**
     * 应用自己的数据源，供 {@code primary} 目标使用。
     *
     * <p>为什么不每次都从 properties 读 url：老环境下这个池已经由 Spring 管着，
     * 再建一个等于同一台库两个池，连接数翻倍而没有任何好处。</p>
     */
    private final JdbcTemplate primaryJdbc;

    /** 目标名 → 自建连接池；只对非 primary 目标且三项齐全时创建 */
    private final Map<String, JdbcTemplate> targetJdbc = new LinkedHashMap<>();

    public WeaverPushChannel(WeaverPushProperties properties, JdbcTemplate primaryJdbc) {
        this.properties = properties;
        this.primaryJdbc = primaryJdbc;
        buildTargetPools();
    }

    /**
     * 启动时给每个非 primary 目标建一个小连接池。
     *
     * <p><b>建池不连通</b>：HikariCP 默认懒连接，配置写错不会让服务起不来 ——
     * 这是有意的。推送连不上不该拖垮测评主业，它只在真正入队时才报错（ERROR 日志），
     * 业务事务照常提交。</p>
     *
     * <p>池开得很小（2）：消息入队是低频操作（一次发起最多几十行，一天几次），
     * 不需要并发能力，多了只是白占对方库的连接数。</p>
     */
    private void buildTargetPools() {
        for (Map.Entry<String, WeaverPushProperties.Target> e : properties.getTargets().entrySet()) {
            String name = e.getKey();
            WeaverPushProperties.Target t = e.getValue();
            if (t.isPrimary() || !t.ready()) {
                continue;
            }
            try {
                com.zaxxer.hikari.HikariConfig cfg = new com.zaxxer.hikari.HikariConfig();
                cfg.setPoolName("push-" + TYPE + "-" + name);
                cfg.setJdbcUrl(t.getUrl());
                cfg.setUsername(t.getUsername());
                cfg.setPassword(t.getPassword());
                cfg.setMaximumPoolSize(2);
                cfg.setMinimumIdle(0);
                cfg.setConnectionTimeout(10_000);
                targetJdbc.put(name, new JdbcTemplate(new com.zaxxer.hikari.HikariDataSource(cfg)));
            } catch (RuntimeException ex) {
                // 建池失败也不能让服务起不来：这个目标在 shape() 里会显示成未就绪
                log.error("推送目标 {} 的连接池创建失败，该目标暂不可用：{}", name, ex.getMessage());
            }
        }
        log.info("泛微推送目标就绪：{}（默认 {}）", readyTargets(), properties.getDefaultTarget());
    }

    @Override
    public String channelType() {
        return TYPE;
    }

    @Override
    public String label() {
        return "泛微 OA 站内消息";
    }

    /**
     * 泛微消息点开的是一段带下划线的链接文字，所以文案里说「链接」。
     *
     * <p>这两句之所以要显式返回（而不是吃接口的默认值），是因为它们是<b>存量文案的一部分</b>：
     * 上线前所有人收到的消息都是这两句。改成从渠道取之后，泛微这一侧必须逐字不变。</p>
     */
    @Override
    public String clickableWord() {
        return "链接";
    }

    /**
     * 泛微的第二个入口说明。
     *
     * <p>PC 与移动端入口位置不一样（e9 的门户菜单和 APP 工作台是两个配置体系），
     * 所以两端都要写清楚，不能只说「从系统进入」。这是 2026-11-24 加这句时的原意，
     * 一个字节都没改。</p>
     */
    @Override
    public String entryHint() {
        return "也可从系统入口进入：PC 端「我的门户 → 能力测评」，移动端「工作台 → 其它应用 → 能力测评」。";
    }

    /**
     * 配置页只显示一个「推到哪套泛微」。
     *
     * <p>原来页面上还有 agentId / 密钥 / 扩展 JSON 三个框，全都没有消费端 ——
     * 填了不生效比没有这个框更糟，所以撤掉。扩展 JSON 保留为「高级项」：它还有真实用途
     * （覆盖消息类型码），但绝大多数维度不需要改，靠 shape 的 required=false 让它不挡保存。</p>
     */
    @Override
    public PushShape shape() {
        List<String> ready = readyTargets();
        boolean ok = !ready.isEmpty();
        String hint = null;
        if (!ok) {
            hint = "服务器上还没有配置任何可用的泛微推送目标（push.weaver.targets），"
                    + "该渠道入队时会跳过。请让运维在部署配置里补上连接信息后重启。";
        }
        return new PushShape(
                List.of(
                        PushField.target("pushTarget", "推送到",
                                "选这套维度的人在哪套泛微里。两套泛微的人员 id 不通用，选错会发给别人。"),
                        PushField.optionalText("pushExtraJson", "高级：覆盖消息类型码",
                                "填 JSON 如 {\"msgType\":596}。留空则用目标的默认类型码；"
                                        + "只有同一套泛微里需要不同消息分类时才改。")),
                ready,
                ok,
                hint);
    }

    private List<String> readyTargets() {
        List<String> ready = new ArrayList<>();
        for (Map.Entry<String, WeaverPushProperties.Target> e : properties.getTargets().entrySet()) {
            if (e.getValue().ready()) {
                ready.add(e.getKey());
            }
        }
        return ready;
    }

    /**
     * 写一行到目标库的队列。
     *
     * <p>这条路径上一次「什么都没做」的原因有好几种，都要说清楚：目标没配、
     * 收件人在这套系统里查不到、数据库连不上。静默返回 0 会让人以为推送正常，
     * 而实际一条都没发 —— 所以每种情况都记日志，且措辞统一为「跳过入队」，
     * 与真正的「已入队」区分开。</p>
     */
    @Override
    public int enqueue(PushMessage message) {
        String targetName = message.target() == null || message.target().isBlank()
                ? properties.getDefaultTarget() : message.target();
        WeaverPushProperties.Target target = properties.getTargets().get(targetName);
        if (target == null || !target.ready()) {
            log.warn("推送目标 {} 未配置或未就绪，跳过入队 receiverId={}", targetName, message.receiverId());
            return 0;
        }
        JdbcTemplate targetJdbc = jdbcOf(targetName, target);
        if (targetJdbc == null) {
            log.error("推送目标 {} 的连接池不可用，跳过入队 receiverId={}", targetName, message.receiverId());
            return 0;
        }
        Long receiverId = resolveReceiverId(targetJdbc, target, message.receiverId());
        if (receiverId == null) {
            // 跨库目标里找不到这个人：不能拿原 id 硬写 —— 那会发给另一个不相干的人
            log.warn("推送目标 {} 里按 {} 找不到人员，跳过入队 resourceId={}",
                    targetName, target.getResolveBy(), message.receiverId());
            return 0;
        }
        int msgType = msgTypeOf(target, message.extraJson());
        if (msgType <= 0) {
            // 目标还没登记消息类型码：不能拿别的地方的值硬写 —— 那在新库可能是完全另一个分类，
            // 消息会落进不相干的地方，或者被泛微拒收
            log.error("推送目标 {} 没有配置消息类型码（default-msg-type），跳过入队 receiverId={}。"
                    + "请让运维在新泛微里登记消息类型后把它的 id 填进部署配置",
                    targetName, message.receiverId());
            return 0;
        }
        return targetJdbc.update(INSERT_SQL,
                receiverId, msgType, message.title(), truncate(message.content()),
                message.pcUrl(), message.mobileUrl(), TYPE);
    }

    private JdbcTemplate jdbcOf(String targetName, WeaverPushProperties.Target target) {
        if (target.isPrimary()) {
            return primaryJdbc;
        }
        return targetJdbc.get(targetName);
    }

    /**
     * 把业务库的人员 ID 换成目标库的人员 ID。
     *
     * <p>{@code none} 直接返回原值 —— 目标库就是业务库，不查。</p>
     *
     * <p><b>两次查询必须打在两个库上，这是本方法最容易写错的地方</b>：
     * 第一次「业务 id → 工号」要查<b>业务库</b>（{@code resourceId} 只在那里有意义），
     * 第二次「工号 → 目标 id」要查<b>目标库</b>。两次都打在目标库上，第一次会用目标库里
     * 恰好同号的那个人（4345）去取工号，得到的是另一个人的工号，然后把他人的消息
     * 发给这个人 —— 静默发错人，比发不出去严重得多。</p>
     *
     * <p><b>只认在岗的</b>（status 0-3，与登录同一套口径）：一个人如果在目标泛微里已离职，
     * 那条消息发过去也没人看，而且 PushMsgJob 也会拒收（它有自己的在岗检查）——
     * 在这里先挡掉，日志指向「此人不在目标系统」，比事后查「为什么没收到」省事。</p>
     */
    private Long resolveReceiverId(JdbcTemplate targetJdbc, WeaverPushProperties.Target target,
                                   long resourceId) {
        String by = target.getResolveBy();
        if (by == null || by.isBlank() || "none".equalsIgnoreCase(by)) {
            return resourceId;
        }
        // 列名来自配置白名单，不是用户输入透传
        String column;
        if ("workcode".equalsIgnoreCase(by)) {
            column = "workcode";
        } else if ("loginid".equalsIgnoreCase(by)) {
            column = "loginid";
        } else {
            log.error("推送目标的人员换算字段配置非法：{}（只支持 none/workcode/loginid），跳过入队",
                    by);
            return null;
        }
        // 第一步认人：在业务库里按 id 取工号 / 登录名
        String key = primaryJdbc.queryForObject(
                "SELECT TOP 1 CAST(" + column + " AS VARCHAR(64)) FROM HrmResource WHERE id = ?",
                String.class, resourceId);
        if (key == null || key.isBlank()) {
            return null;
        }
        // 第二步换号：拿这个工号去目标库里找那套系统给这个人的 id
        List<Long> ids = targetJdbc.queryForList(
                "SELECT id FROM HrmResource WHERE " + column + " = ? AND status IN (0,1,2,3)",
                Long.class, key);
        if (ids.isEmpty()) {
            return null;
        }
        if (ids.size() > 1) {
            // 工号重复在目标系统里是数据问题，指定第一个并告警：不发的话整批人都收不到
            log.warn("推送目标 {} 里按 {}={} 命中 {} 人（{}），取 id={}",
                    target.getResolveBy(), column, key, ids.size(), ids, ids.get(0));
        }
        return ids.get(0);
    }

    /**
     * 消息类型码：维度配了 {@code msgType} 就用它，否则用目标的默认值。
     *
     * <p>解析失败（填了个不是 JSON 的值）时退回默认值并记 warn —— 推送不该因为
     * 一个高级项写错就整条不发。返回 0 表示这个目标根本没有类型码，由调用方拒绝入队。</p>
     */
    private int msgTypeOf(WeaverPushProperties.Target target, String extraJson) {
        Integer fallback = target.getDefaultMsgType();
        int base = fallback == null ? 0 : fallback;
        if (extraJson == null || extraJson.isBlank()) {
            return base;
        }
        try {
            com.fasterxml.jackson.databind.JsonNode node =
                    new com.fasterxml.jackson.databind.ObjectMapper().readTree(extraJson);
            com.fasterxml.jackson.databind.JsonNode t = node.get("msgType");
            return t != null && t.canConvertToInt() ? t.asInt() : base;
        } catch (Exception ex) {
            log.warn("push_extra_json 不是合法 JSON，消息类型码退回 {}：{}", base, extraJson);
            return base;
        }
    }

    private static String truncate(String s) {
        if (s == null) {
            return null;
        }
        return s.length() <= CONTENT_MAX ? s : s.substring(0, CONTENT_MAX);
    }
}
