package com.company.ability.push;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * 把队列里 {@code channel='yijiebao'} 的行 POST 给易捷宝的
 * {@code DingMessageHandler.ashx}。
 *
 * <p><b>一次只发一个人</b>：对方支持 {@code userids} 逗号串（单次 100），
 * 但本端一人一行（每行链接带各自的 token），合并成一次调用就得把 N 个链接压进一条正文，
 * 除第一个之外全部打不开。批量只对「同一条消息发给一群人」有意义，我们不是那种形态。</p>
 *
 * <h3>为什么正文末尾要加时间戳</h3>
 *
 * <p>钉钉会把<b>短时间内内容完全一致</b>的工作通知判为重复并丢掉。能力测评的三种消息里，
 * 「催办」尤其容易撞：同一批人连着催两轮，标题一样（{@code 能力测评 · 请完成您的自评}）、
 * 正文里只有「尽快完成」——除了年度没别的可变量。第二轮就对多数人成了「重复消息」，
 * 钉钉直接忽略，而对方接口照样返回成功 —— 这比失败更难发现。</p>
 *
 * <p>追加一行发送时间让每条内容都不同，从而不会被判重。<b>代价是重试会真的再发一条</b>
 * （如果一次调用超时但对方其实已经发出，重试时时间戳变了，去重挡不住）。
 * 这是有意的取舍：对方文档 §6.6 本就写明「接口不做去重，重复调用会给同一人重复发送」，
 * 所以去重本来也不在对方那边。「偶发两条」比「静默一条都收不到」好。</p>
 *
 * <h3>为什么错误分类靠 message 文字</h3>
 *
 * <p>对方所有错误都是 <b>HTTP 400 + 同一套 JSON 结构</b>，没有错误码可判（实测见 doc 22 §3）。
 * 所以只能按 {@code message} 里的关键词分流。关键词表集中在这里一处，
 * 对方改文案时只需要改这张表。</p>
 *
 * @see <a href="file:docs/22-易捷宝2.0消息推送对接说明.md">22-易捷宝2.0消息推送对接说明</a>
 */
@Slf4j
@Component
public class YijiebaoDingDeliverer implements PushDeliverer {

    /**
     * 时间戳的时区。
     *
     * <p><b>必须显式指定</b>：服务器 {@code /etc/timezone} 是 {@code Etc/UTC}，
     * JVM 跟着走 UTC，直接用 {@code LocalDateTime.now()} 会写成早上 7 点 ——
     * 收消息的人看到时间比自己手表早 8 小时，会以为这条是昨天的。</p>
     */
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    /** 时间戳格式。精确到秒够区分，又不至于占掉半行 */
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * 不可重试的关键词 → 给人看的归因。
     *
     * <p>来自对方文档 §7 的失败原因表，已用真实调用验证过前四条（doc 22 §3）。
     * 命中的一律判死：重试一万次也不会变成成功，只会堵住队列里后面的人。</p>
     *
     * <p>顺序有意义：先匹配到的先用。「双向都为空」这类参数错与「密钥错」不会同时出现，
     * 但「超过 100 人」里也含「人」字，所以关键词要写得足够长、足够特异。</p>
     */
    private static final Map<String, String> FATAL_KEYWORDS = Map.of(
            "密钥校验失败", "调用密钥不对：请让运维核对部署配置里的 push.yijiebao.targets.*.key",
            "只支持 POST", "接口拒绝了请求方式：本端实现只会 POST，出现这条说明地址被改到了别的接口",
            "action 不合法", "action 参数写错：只支持 send / sendassess",
            "不能同时为空", "标题与正文都为空：属本端 bug，请报开发",
            "userids 不能为空", "没有传收件人工号：属本端 bug，请报开发",
            "不存在或未绑定钉钉", "该工号在对方系统里不存在或未绑定钉钉，"
                    + "请让对方核对人员档案（这类人重试也不会成功）",
            "超过单次上限", "单次超过 100 人：本端一人一调，不该出现，请报开发",
            "开关未开启", "对方环境的钉钉消息总开关（DingMessageEnable）没开，请让对方开启后重新催办"
    );

    private final YijiebaoPushProperties properties;
    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public YijiebaoDingDeliverer(YijiebaoPushProperties properties, ObjectMapper objectMapper,
                                 org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.jdbc = jdbc;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.getConnectTimeoutMs());
        factory.setReadTimeout(properties.getReadTimeoutMs());
        this.restTemplate = new RestTemplate(factory);
    }

    @Override
    public String channelType() {
        return YijiebaoPushChannel.TYPE;
    }

    /**
     * 发一条。
     *
     * <p>全流程不抛异常：调度器接住异常后只知道「失败了」，而这里能说清是哪一种失败 ——
     * 尤其是「工号不存在」这种重试无意义的，必须精确判死，否则会一直被重试。</p>
     */
    @Override
    public DeliverResult deliver(QueueRow row) {
        YijiebaoPushProperties.Target target = resolveTarget(row.target());
        if (target == null) {
            // 目标被从部署配置里删掉 / 名字打错。重试也不会自己好，但也不该默默丢掉 ——
            // 判死并写清原因，让运维看到后补配置、重新催办。
            return DeliverResult.fatal("推送目标 [" + row.target() + "] 在服务器上不存在或未配置齐全"
                    + "（push.yijiebao.targets），请让运维补上后重新催办");
        }
        String workcode = workcodeOf(row.receiverId());
        if (workcode == null) {
            return DeliverResult.fatal("人员 " + row.receiverId() + " 没有工号或已不在岗，"
                    + "对方无法定位收件人（本端入队时已挡过，出现这条说明入队后人员信息变了）");
        }

        String body = formBody(target, workcode, row);
        ResponseEntity<String> resp;
        try {
            HttpHeaders headers = new HttpHeaders();
            // 必须带 charset=utf-8：对方按 UTF-8 解 URL 编码，缺失时中文可能按别的编码解
            headers.setContentType(MediaType.parseMediaType(
                    "application/x-www-form-urlencoded; charset=utf-8"));
            resp = restTemplate.postForEntity(target.getUrl(),
                    new HttpEntity<>(body, headers), String.class);
        } catch (HttpStatusCodeException e) {
            // 对方 4xx 也带 JSON 体，不能丢 —— 那里面才有真实原因
            return classifyError(e.getStatusCode().value(), e.getResponseBodyAsString(), row);
        } catch (ResourceAccessException e) {
            // 连接超时 / 读超时 / 连不上：对方的服务可能只是抖了一下，重试有意义。
            // 但读超时也可能是「对方已经发出去了只是响应慢」，那样重试会重复发 —— 见类注释的取舍说明。
            return DeliverResult.retry("调用易捷宝超时或连不上：" + e.getMessage());
        } catch (RestClientException e) {
            return DeliverResult.retry("调用易捷宝出错：" + e.getMessage());
        }
        return classifyResponse(resp, row);
    }

    /**
     * 成功 / 失败的判定。
     *
     * <p><b>不只看 HTTP 状态码</b>：对方文档 §3 明确说失败时也返回同样的 JSON 结构，
     * 「请直接解析 message 字段，不要只看状态码」。实测所有失败都是 400，
     * 但把成功判定写成「200 且 success=true」更稳 —— 万一哪天他们对某类错误回 200。</p>
     */
    private DeliverResult classifyResponse(ResponseEntity<String> resp, QueueRow row) {
        int status = resp.getStatusCode().value();
        String body = resp.getBody();
        JsonNode json = YijiebaoPushChannel.tryParseJson(objectMapper, body);
        if (json == null) {
            // 非 JSON：地址配错（拿到一整页 HTML）、或者中间有网关。5xx 重试，其余判死。
            String preview = body == null ? "(空响应体)"
                    : body.replaceAll("\\s+", " ").trim();
            if (preview.length() > 120) {
                preview = preview.substring(0, 120) + "…";
            }
            String reason = "对方返回的不是 JSON（HTTP " + status + "）：" + preview;
            return status >= 500 ? DeliverResult.retry(reason) : DeliverResult.fatal(
                    reason + " —— 请确认接口地址是 DingMessageHandler.ashx，而不是登录页或门户首页");
        }
        if (json.path("success").asBoolean(false)) {
            String ids = json.path("result").asText("");
            // message 里可能带「以下工号…已跳过」。本端一人一调，真正跳过的人 success 为 false；
            // 走到这里说明发了，但把 message 一并记进成功日志，日后对账有用。
            String msg = json.path("message").asText("");
            return DeliverResult.sent("userid=" + ids + (msg.isBlank() ? "" : "（" + msg + "）"));
        }
        return classifyError(status, body, row);
    }

    /**
     * 失败分流。
     *
     * <p>先看关键词（不可重试的那批），剩下的按 HTTP 状态分批：5xx 重试、4xx 判死。
     * 对方现在所有错误都是 400，所以 4xx 基本等于「关键词没覆盖到的未知错误」——
     * 那种情况判死并原样带上对方的 message，让人能拿着这句话去找对方。</p>
     */
    private DeliverResult classifyError(int status, String body, QueueRow row) {
        String message = messageOf(body);
        for (Map.Entry<String, String> e : FATAL_KEYWORDS.entrySet()) {
            if (message.contains(e.getKey())) {
                // 原样保留对方的话，再补一句本端判断 —— 排查时两句都要
                return DeliverResult.fatal("对方拒绝发送：「" + message + "」。" + e.getValue());
            }
        }
        if (status >= 500) {
            return DeliverResult.retry("对方报错 HTTP " + status + "：「" + message + "」");
        }
        // 4xx 且关键词不认识的：判死，让人拿原话去找对方。重试只会刷日志。
        return DeliverResult.fatal("对方拒绝发送（HTTP " + status + "）：「" + message
                + "」。这是还没归类的失败原因，请把这句话报给易捷宝定位");
    }

    /** 取 JSON 里的 message；不是 JSON 就把原文截一段当 message */
    private static String messageOf(String body) {
        if (body == null || body.isBlank()) {
            return "(响应体为空)";
        }
        String trimmed = body.trim();
        if (trimmed.startsWith("{")) {
            int i = trimmed.indexOf("\"message\"");
            if (i >= 0) {
                int start = trimmed.indexOf('"', trimmed.indexOf(':', i));
                int end = start < 0 ? -1 : trimmed.indexOf('"', start + 1);
                if (start > 0 && end > start) {
                    return trimmed.substring(start + 1, end);
                }
            }
            return trimmed.length() > 200 ? trimmed.substring(0, 200) : trimmed;
        }
        String flat = trimmed.replaceAll("\\s+", " ");
        return flat.length() > 200 ? flat.substring(0, 200) : flat;
    }

    /**
     * 拼表单。
     *
     * <p>字段顺序<b>不影响</b>对方解析，但固定顺序便于测试断言、也让日志/抓包更好读。
     * 不传 {@code link}：{@code action=sendassess} 时对方固定跳测评页，传了会被忽略
     * （对方文档 §2），少传一个参数就少一处能填错的地方。</p>
     *
     * <p>{@code singleTitle} 可由维度配置的 {@code push_extra_json} 覆盖，
     * 与泛微用同一个高级项覆盖 msgType 的路子一致。</p>
     */
    private String formBody(YijiebaoPushProperties.Target target, String workcode, QueueRow row) {
        String markdown = markdownOf(row);
        Map<String, String> params = YijiebaoPushChannel.orderedParams();
        params.put("key", target.getKey());
        params.put("action", target.getAction());
        params.put("userids", workcode);
        params.put("title", row.title());
        params.put("markdown", markdown);
        params.put("singleTitle", singleTitleOf(target, row.extraJson()));
        return YijiebaoPushChannel.form(params);
    }

    /**
     * markdown 正文 = 业务正文 + 空行 + 时间戳。
     *
     * <p>用引用块（{@code > }）呈现，钉钉会渲染成一行浅色小字，不抢正文。
     * 时间戳<b>必须在最末</b>：钉钉判重比对的是整段内容，放中间也行，
     * 但放末尾改动最小、也最容易被人看懂。</p>
     */
    String markdownOf(QueueRow row) {
        String content = row.content() == null ? "" : row.content();
        return content + "\n\n> 发送时间：" + nowStamp();
    }

    /** 当前时间的时间戳。包一层是为了测试能覆盖时区（生产走真实时钟） */
    String nowStamp() {
        return LocalDateTime.now(ZONE).format(TS_FMT);
    }

    /** 按钮文字：维度配置覆盖 → 目标默认 */
    private static String singleTitleOf(YijiebaoPushProperties.Target target, String extraJson) {
        if (extraJson == null || extraJson.isBlank()) {
            return target.getSingleTitle();
        }
        try {
            JsonNode node = new ObjectMapper().readTree(extraJson);
            JsonNode t = node.get("singleTitle");
            return t != null && !t.asText().isBlank() ? t.asText() : target.getSingleTitle();
        } catch (Exception e) {
            log.warn("push_extra_json 不是合法 JSON，按钮文字退回默认：{}", extraJson);
            return target.getSingleTitle();
        }
    }

    private YijiebaoPushProperties.Target resolveTarget(String name) {
        String targetName = name == null || name.isBlank() ? properties.getDefaultTarget() : name;
        YijiebaoPushProperties.Target t = properties.getTargets().get(targetName);
        return t != null && t.ready() ? t : null;
    }

    /**
     * 工号。入队时已查过一次并写进了 receiver_id 对应的人，这里再查一次是因为
     * 从入队到发送之间可能隔了几分钟（退避重试时更久），人员可能刚好离职 ——
     * 那种情况判死比发给一个已停用账号好。
     */
    private String workcodeOf(long receiverId) {
        try {
            String code = jdbc.queryForObject(
                    "SELECT TOP 1 CAST(workcode AS VARCHAR(64)) FROM HrmResource "
                            + "WHERE id = ? AND status IN (0,1,2,3)",
                    String.class, receiverId);
            return code == null || code.isBlank() ? null : code.trim();
        } catch (Exception e) {
            log.warn("发送前查工号失败 resourceId={}：{}", receiverId, e.getMessage());
            return null;
        }
    }
}
