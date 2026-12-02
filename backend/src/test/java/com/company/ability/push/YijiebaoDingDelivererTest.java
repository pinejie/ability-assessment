package com.company.ability.push;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * 易捷宝发送端：错误分流与正文时间戳。
 *
 * <p>这里用真实的本地 HTTP 假服务端（{@code com.sun.net.httpserver}，JDK 自带），
 * 而不是 mock {@code RestTemplate}。原因：要钉住的行为全部在「拿到对方的真实响应怎么判断」上
 * —— 状态码、非 JSON 的 HTML、{@code {"success":false}} 套在 200 里这类组合，
 * mock 掉 HTTP 层就等于把这些组合自己编出来，测的是想象不是事实。
 * 编造的假响应正是这一块最容易出错的地方（对方真实返回与文档不符，见 doc 22 §3）。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class YijiebaoDingDelivererTest {

    @Mock
    private JdbcTemplate jdbc;

    private HttpServer server;
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private final AtomicReference<String> lastContentType = new AtomicReference<>();
    private YijiebaoDingDeliverer deliverer;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        when(jdbc.queryForObject(anyString(), eq(String.class), eq(2505L))).thenReturn("2024188");
        deliverer = newDeliverer(properties(server.getAddress().getPort()));
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    // ==================== 成功 ====================

    @Test
    @DisplayName("success=true：判成功，结果里带对方返回的 userid")
    void success() {
        respond(200, "{\"success\":true,\"message\":\"发送成功\",\"result\":\"603603690726221637\"}");

        PushDeliverer.DeliverResult r = deliverer.deliver(row());

        assertThat(r.outcome()).isEqualTo(PushDeliverer.DeliverResult.Outcome.SENT);
        assertThat(r.message()).contains("603603690726221637");
    }

    @Test
    @DisplayName("表单：POST + UTF-8 表单编码，关键字段齐全，且不传 link")
    void requestShape() {
        respond(200, "{\"success\":true,\"message\":\"发送成功\",\"result\":\"u1\"}");

        deliverer.deliver(row());

        String body = lastBody.get();
        assertThat(lastContentType.get()).contains("application/x-www-form-urlencoded")
                .contains("charset=utf-8");
        assertThat(body).contains("key=").contains("action=sendassess")
                .contains("userids=2024188");
        // 不传 link：sendassess 下对方固定跳测评页，传了也被忽略（对方文档 §2）
        assertThat(body).doesNotContain("link=");
        // 中文必须编码过（否则按 UTF-8 解不出来）
        assertThat(body).contains("markdown=").doesNotContain("能力测评 ·");
    }

    // ==================== 时间戳 ====================

    @Test
    @DisplayName("markdown 末尾追加时间戳：钉钉会把内容完全一致的消息判重并丢掉")
    void markdownEndsWithTimestamp() {
        String md = deliverer.markdownOf(row());

        assertThat(md).startsWith("2026 年度能力测评已发起");
        assertThat(md).contains("> 发送时间：");
        // 必须在最末：比对的是整段内容，放中间虽然也唯一，但读起来像正文的一部分
        assertThat(md).matches("(?s).*发送时间：\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}$");
    }

    @Test
    @DisplayName("时间戳用北京时间：服务器是 UTC，直接用 now() 会写早 8 小时")
    void timestampUsesShanghaiZone() {
        // 库里存的是「现在」，比对日期的上界取北京时间的今天与明天，覆盖两种时区都可能落在的日期
        String stamp = deliverer.nowStamp();
        LocalDate shanghaiToday = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));

        assertThat(stamp).startsWith(shanghaiToday.toString());
        // 反证：若是 UTC，早上 8 点前会写成昨天的日期
        assertThat(stamp).doesNotStartWith(LocalDate.now(java.time.ZoneOffset.UTC).minusDays(1).toString());
    }

    @Test
    @DisplayName("两次调用的正文不同（时间戳精确到秒）：连发的两条不会被判重")
    void twoCallsProduceDifferentMarkdown() throws Exception {
        String first = deliverer.markdownOf(row());
        Thread.sleep(1100L);
        String second = deliverer.markdownOf(row());

        assertThat(first).isNotEqualTo(second);
    }

    // ==================== 不可重试 ====================

    @Test
    @DisplayName("密钥校验失败：判死，不重试（重试一万次也不会变对）")
    void wrongKeyIsFatal() {
        // 实测：HTTP 400 + 这套 JSON，没有错误码可用（doc 22 §3）
        respond(400, "{\"success\":false,\"message\":\"密钥校验失败\",\"result\":\"\"}");

        PushDeliverer.DeliverResult r = deliverer.deliver(row());

        assertThat(r.outcome()).isEqualTo(PushDeliverer.DeliverResult.Outcome.FATAL);
        assertThat(r.message()).contains("密钥校验失败").contains("push.yijiebao.targets");
    }

    @Test
    @DisplayName("工号不存在或未绑定钉钉：判死（这类人重试也不会成功，只会堵住队列）")
    void unknownWorkcodeIsFatal() {
        respond(400, "{\"success\":false,\"message\":\"以下工号不存在或未绑定钉钉，已跳过：2024188\","
                + "\"result\":\"\"}");

        PushDeliverer.DeliverResult r = deliverer.deliver(row());

        assertThat(r.outcome()).isEqualTo(PushDeliverer.DeliverResult.Outcome.FATAL);
        assertThat(r.message()).contains("未绑定钉钉").contains("让对方核对人员档案");
    }

    @Test
    @DisplayName("对方消息开关未开：判死并指向开关名，别让人以为是我们的问题")
    void switchOffIsFatal() {
        respond(400, "{\"success\":false,\"message\":\"钉钉消息开关未开启，请联系管理员\",\"result\":\"\"}");

        PushDeliverer.DeliverResult r = deliverer.deliver(row());

        assertThat(r.outcome()).isEqualTo(PushDeliverer.DeliverResult.Outcome.FATAL);
        assertThat(r.message()).contains("DingMessageEnable");
    }

    @Test
    @DisplayName("只支持 POST 等本端 bug：判死并原样带上对方的话")
    void protocolMismatchIsFatal() {
        respond(400, "{\"success\":false,\"message\":\"只支持 POST 调用\",\"result\":\"\"}");

        PushDeliverer.DeliverResult r = deliverer.deliver(row());

        assertThat(r.outcome()).isEqualTo(PushDeliverer.DeliverResult.Outcome.FATAL);
        assertThat(r.message()).contains("只支持 POST 调用");
    }

    @Test
    @DisplayName("未归类的 400：判死，但要带对方的原话，让人能拿着去找对方")
    void unknown4xxIsFatalWithOriginalMessage() {
        respond(400, "{\"success\":false,\"message\":\"某个我们没见过的错\",\"result\":\"\"}");

        PushDeliverer.DeliverResult r = deliverer.deliver(row());

        assertThat(r.outcome()).isEqualTo(PushDeliverer.DeliverResult.Outcome.FATAL);
        assertThat(r.message()).contains("某个我们没见过的错").contains("报给易捷宝");
    }

    @Test
    @DisplayName("地址配错拿到一整页 HTML：判死并提示应指向 DingMessageHandler.ashx")
    void htmlResponseIsFatal() {
        respond(200, "<html><head><title>登录</title></head><body>请先登录</body></html>");

        PushDeliverer.DeliverResult r = deliverer.deliver(row());

        assertThat(r.outcome()).isEqualTo(PushDeliverer.DeliverResult.Outcome.FATAL);
        assertThat(r.message()).contains("不是 JSON").contains("DingMessageHandler.ashx");
    }

    @Test
    @DisplayName("200 但 success=false：同样按失败处理（不能只看状态码）")
    void successFalseOn200IsFailure() {
        respond(200, "{\"success\":false,\"message\":\"密钥校验失败\",\"result\":\"\"}");

        PushDeliverer.DeliverResult r = deliverer.deliver(row());

        assertThat(r.outcome()).isEqualTo(PushDeliverer.DeliverResult.Outcome.FATAL);
    }

    // ==================== 可重试 ====================

    @Test
    @DisplayName("5xx：可重试（对方或中间网关抖动，过一会儿可能就好）")
    void serverErrorIsRetryable() {
        respond(502, "<html>Bad Gateway</html>");

        PushDeliverer.DeliverResult r = deliverer.deliver(row());

        assertThat(r.outcome()).isEqualTo(PushDeliverer.DeliverResult.Outcome.RETRY);
        assertThat(r.message()).contains("502");
    }

    @Test
    @DisplayName("连不上：可重试，且不抛异常")
    void connectionRefusedIsRetryable() {
        // 起一个立刻停掉的端口，模拟对方停机
        int deadPort;
        try {
            HttpServer tmp = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            deadPort = tmp.getAddress().getPort();
            tmp.stop(0);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        YijiebaoDingDeliverer offline = newDeliverer(properties(deadPort));

        PushDeliverer.DeliverResult r = offline.deliver(row());

        assertThat(r.outcome()).isEqualTo(PushDeliverer.DeliverResult.Outcome.RETRY);
    }

    // ==================== 目标 / 人员 ====================

    @Test
    @DisplayName("目标名在部署配置里不存在：判死并点名，让人去补配置")
    void missingTargetIsFatal() {
        PushDeliverer.DeliverResult r = deliverer.deliver(
                new PushDeliverer.QueueRow(1L, 2505L, "t", "c", null, null, "gone", null, 0));

        assertThat(r.outcome()).isEqualTo(PushDeliverer.DeliverResult.Outcome.FATAL);
        assertThat(r.message()).contains("gone");
    }

    @Test
    @DisplayName("发送前查不到工号（入队后离职）：判死，不发")
    void workcodeGoneBeforeSendIsFatal() {
        when(jdbc.queryForObject(anyString(), eq(String.class), eq(2505L))).thenReturn(null);
        respond(200, "{\"success\":true}");

        PushDeliverer.DeliverResult r = deliverer.deliver(row());

        assertThat(r.outcome()).isEqualTo(PushDeliverer.DeliverResult.Outcome.FATAL);
        assertThat(r.message()).contains("没有工号");
    }

    @Test
    @DisplayName("push_extra_json 覆盖卡片按钮文字；写错 JSON 时退回默认，不因此不发")
    void singleTitleOverride() {
        respond(200, "{\"success\":true,\"result\":\"u1\"}");

        deliverer.deliver(new PushDeliverer.QueueRow(1L, 2505L, "t", "c", null, null,
                "yijiebao-ding", "{\"singleTitle\":\"去评价\"}", 0));

        // 表单是 URL 编码的，中文要解一遍才比得出来
        assertThat(java.net.URLDecoder.decode(lastBody.get(), StandardCharsets.UTF_8))
                .contains("singleTitle=去评价");
    }

    @Test
    @DisplayName("push_extra_json 是坏 JSON：用默认按钮文字继续发，不因为一个高级项写错整条不发")
    void brokenExtraJsonFallsBack() {
        respond(200, "{\"success\":true,\"result\":\"u1\"}");

        PushDeliverer.DeliverResult r = deliverer.deliver(new PushDeliverer.QueueRow(
                1L, 2505L, "t", "c", null, null, "yijiebao-ding", "{not json", 0));

        assertThat(r.outcome()).isEqualTo(PushDeliverer.DeliverResult.Outcome.SENT);
        assertThat(java.net.URLDecoder.decode(lastBody.get(), StandardCharsets.UTF_8))
                .contains("singleTitle=立即测评");
    }

    // ==================== 辅助 ====================

    private PushDeliverer.QueueRow row() {
        return new PushDeliverer.QueueRow(1L, 2505L, "能力测评 · 请完成您的自评",
                "2026 年度能力测评已发起，共 12 个能力项，请完成您本人的能力测评自评。",
                "https://ca.zhongda.cn/pa/assess-fill/tok?p=8",
                "https://ca.zhongda.cn/m/pa/assess-fill/tok?p=8",
                "yijiebao-ding", null, 0);
    }

    private YijiebaoPushProperties properties(int port) {
        YijiebaoPushProperties p = new YijiebaoPushProperties();
        p.setDefaultTarget("yijiebao-ding");
        p.setConnectTimeoutMs(2000);
        p.setReadTimeoutMs(3000);
        YijiebaoPushProperties.Target t = new YijiebaoPushProperties.Target();
        t.setUrl("http://127.0.0.1:" + port + "/ashx/DingMessageHandler.ashx");
        t.setKey("k".repeat(32));
        t.setAction("sendassess");
        t.setSingleTitle("立即测评");
        p.getTargets().put("yijiebao-ding", t);
        return p;
    }

    private YijiebaoDingDeliverer newDeliverer(YijiebaoPushProperties p) {
        return new YijiebaoDingDeliverer(p, new ObjectMapper(), jdbc);
    }

    /** 让假服务端对下一次请求返回固定状态码与响应体，并抓下请求体 */
    private void respond(int status, String body) {
        server.createContext("/ashx/DingMessageHandler.ashx", exchange -> {
            lastContentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(status, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        });
    }
}
