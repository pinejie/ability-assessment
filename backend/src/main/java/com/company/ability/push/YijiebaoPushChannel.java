package com.company.ability.push;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 易捷宝钉钉工作通知渠道（{@code channel='yijiebao'}）。
 *
 * <p><b>它只做入队，不做发送</b>：真正的 POST 由 {@code YijiebaoDingDeliverer}
 * 在定时任务里完成。这样发起测评这件事不被对方接口的可用性绑架 ——
 * 对方停机时，任务照常发起，消息在队列里等到它恢复。</p>
 *
 * <p><b>为什么入队时要先查工号</b>：对方接口按工号发（{@code userids}），
 * 而我们手里只有 {@code HrmResource.id}。不查的话就得把 id 当工号传，
 * 那会发给另一个工号恰好等于这个人 id 的员工 —— 静默发错人。
 * 查不到工号的人在这里就跳过并记日志，不留一条「永远发不出去」的队列行。</p>
 *
 * <p><b>为什么不像泛微那样每次现算</b>：泛微要在<b>目标库</b>里再查一次 id
 * （两套泛微 id 不通用）。易捷宝那一侧只认工号，没有第二套 id，所以只需要
 * 「业务 id → 工号」这一步。</p>
 *
 * @see <a href="file:docs/22-易捷宝2.0消息推送对接说明.md">22-易捷宝2.0消息推送对接说明</a>
 */
@Slf4j
@Component
public class YijiebaoPushChannel implements PushChannel {

    public static final String TYPE = "yijiebao";

    /**
     * 正文上限，比泛微的 500 宽松一些但也不无限。
     *
     * <p>钉钉 markdown 本身没给硬上限，但正文越长，卡片在手机上被折叠得越多，
     * 且还有时间戳要追加。600 是一个「信息完整又不用展开」的量级。</p>
     */
    private static final int CONTENT_MAX = 600;

    private static final String INSERT_SQL =
            "INSERT INTO uf_push_msg (receiver_id, msg_type, title, content, "
                    + "pc_url, mobile_url, status, channel, target, extra_json) "
                    + "VALUES (?, ?, ?, ?, ?, ?, 0, ?, ?, ?)";

    /**
     * 消息类型码列是 NOT NULL 且带检查约束（0/1/2 之外的语义由泛微那边解释）。
     *
     * <p>本条链路不经过泛微，这个值没人读；但列不能为空，所以写 0 并在这里说清楚
     * —— 免得以后有人看到一列恒为 0 的值，以为是漏填或坏数据。</p>
     */
    private static final int MSG_TYPE_UNUSED = 0;

    private final YijiebaoPushProperties properties;
    private final JdbcTemplate jdbc;

    public YijiebaoPushChannel(YijiebaoPushProperties properties, JdbcTemplate jdbc) {
        this.properties = properties;
        this.jdbc = jdbc;
        log.info("易捷宝钉钉推送目标就绪：{}（默认 {}）",
                readyTargets(), properties.getDefaultTarget());
    }

    @Override
    public String channelType() {
        return TYPE;
    }

    @Override
    public String label() {
        return "钉钉工作通知（易捷宝）";
    }

    /**
     * 卡片上的按钮，不是一段可点的文字 —— 文案里要说「按钮」。
     */
    @Override
    public String clickableWord() {
        return "按钮";
    }

    /**
     * 货架的人没有泛微账号，只能从钉钉工作台进。
     *
     * <p>不写「点消息里的按钮」这件事 —— 正文里已经说了，这里补的是<b>另一个</b>入口：
     * 消息被划掉、或者人在别的设备上时，从工作台也能进去。
     * 具体是「工作台 → 能力测评」还是「工作台 → 其它应用」，交给对方确认（doc 22 §8 待确认项），
     * 现阶段写最保守的一层，不编造二级菜单名。</p>
     */
    @Override
    public String entryHint() {
        return "也可从钉钉工作台进入「能力测评」。";
    }

    /**
     * 配置页只需要「推到哪个目标」。
     *
     * <p>按钮文字（{@code singleTitle}）在部署配置里，不在页面上：它与「用哪个 key」
     * 是同一层的事实（这套账号的卡片长什么样），不是「这个维度怎么推」。
     * 真要按维度区分时，走 {@code push_extra_json} 覆盖（下面那个高级项）。</p>
     */
    @Override
    public PushShape shape() {
        java.util.List<String> ready = readyTargets();
        boolean ok = !ready.isEmpty();
        String hint = null;
        if (!ok) {
            hint = "服务器上还没有配置任何可用的易捷宝推送目标（push.yijiebao.targets），"
                    + "该渠道入队时会跳过。请让运维在部署配置里补上接口地址与密钥后重启。";
        }
        return new PushShape(
                java.util.List.of(
                        PushField.target("pushTarget", "推送到",
                                "选这批人走哪个易捷宝目标。密钥与接口地址在服务器上配置，页面上只选名字。"),
                        PushField.optionalText("pushExtraJson", "高级：覆盖卡片按钮文字",
                                "填 JSON 如 {\"singleTitle\":\"立即测评\"}。留空则用目标的默认值；"
                                        + "只有需要按维度换按钮文字时才改。")),
                ready,
                ok,
                hint);
    }

    private java.util.List<String> readyTargets() {
        java.util.List<String> ready = new java.util.ArrayList<>();
        for (Map.Entry<String, YijiebaoPushProperties.Target> e : properties.getTargets().entrySet()) {
            if (e.getValue().ready()) {
                ready.add(e.getKey());
            }
        }
        return ready;
    }

    /**
     * 入队：解析工号，写一行待发。
     *
     * <p>每一种「什么都没做」的原因都要说清楚（目标没配、查不到工号），
     * 静默返回 0 会让人以为推送正常，而实际一条都没发。</p>
     */
    @Override
    public int enqueue(PushMessage message) {
        String targetName = message.target() == null || message.target().isBlank()
                ? properties.getDefaultTarget() : message.target();
        YijiebaoPushProperties.Target target = properties.getTargets().get(targetName);
        if (target == null || !target.ready()) {
            log.warn("易捷宝目标 {} 未配置或未就绪，跳过入队 receiverId={}", targetName, message.receiverId());
            return 0;
        }
        String workcode = workcodeOf(message.receiverId());
        if (workcode == null) {
            // 没有工号 = 对方无法定位这个人。硬写 id 会发给工号恰好等于该 id 的另一个人
            log.warn("易捷宝目标 {} 里按工号找不到人员（HrmResource.workcode 为空），"
                    + "跳过入队 resourceId={}", targetName, message.receiverId());
            return 0;
        }
        return jdbc.update(INSERT_SQL,
                message.receiverId(), MSG_TYPE_UNUSED, message.title(),
                truncate(message.content()), message.pcUrl(), message.mobileUrl(),
                TYPE, targetName, message.extraJson());
    }

    /**
     * 业务库人员 ID → 工号。
     *
     * <p>只认在岗（{@code status 0-3}，与登录同一套口径）：一个人已离职，
     * 消息发过去也没人看，而且对方接口会因为「未绑定钉钉」把他跳过 ——
     * 在这里先挡掉，日志指向「此人不在岗」比事后查「为什么没收到」省事。</p>
     *
     * @return 去掉首尾空格的工号；查不到或为空时返回 null
     */
    private String workcodeOf(long receiverId) {
        try {
            String code = jdbc.queryForObject(
                    "SELECT TOP 1 CAST(workcode AS VARCHAR(64)) FROM HrmResource "
                            + "WHERE id = ? AND status IN (0,1,2,3)",
                    String.class, receiverId);
            if (code == null || code.isBlank()) {
                return null;
            }
            return code.trim();
        } catch (Exception e) {
            log.warn("查工号失败 resourceId={}：{}", receiverId, e.getMessage());
            return null;
        }
    }

    private static String truncate(String s) {
        if (s == null) {
            return null;
        }
        return s.length() <= CONTENT_MAX ? s : s.substring(0, CONTENT_MAX);
    }

    // ==================== 发送端共用的工具 ====================

    /**
     * 表单编码。密钥与中文正文都要编码，且必须是 UTF-8（对方文档 §1）。
     *
     * <p>放在这个类里而不是发送端，是因为「本渠道的接口怎么编码」属于渠道事实，
     * 测试也更好写（不用起 Spring 容器）。</p>
     */
    static String form(Map<String, String> params) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (e.getValue() == null) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8))
                    .append('=')
                    .append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
        }
        return sb.toString();
    }

    /** 按插入顺序的可变 map，便于拼表单时字段顺序稳定（也便于测试断言） */
    static Map<String, String> orderedParams() {
        return new LinkedHashMap<>();
    }

    /**
     * 解析对方返回的 JSON。
     *
     * <p><b>不是 JSON 也算失败，但要分清是哪一种</b>：专线断了会拿到网关的 HTML 错误页，
     * 那种情况重试有意义；而「返回了一整页登录页 HTML」说明地址配错了，重试没意义。
     * 这里只做解析，判断在发送端（它知道 HTTP 状态码）。</p>
     */
    static JsonNode tryParseJson(ObjectMapper mapper, String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return mapper.readTree(body);
        } catch (Exception e) {
            return null;
        }
    }
}
