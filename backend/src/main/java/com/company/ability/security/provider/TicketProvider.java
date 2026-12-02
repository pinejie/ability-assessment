package com.company.ability.security.provider;

import com.company.ability.exception.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 票据模式适配器（对接《三方系统单点登录对接规范》v1.0 §4）。
 *
 * <p><b>与泛微那套的区别，一句话：没有 OAuth2 那一圈。</b>
 * 泛微是「ticket → access_token → profile」三步，票据模式只有两步：
 * authorize 出票、userinfo 拿票换工号。没有 response_type、没有 access_token、
 * 没有 refresh_token、没有 scope —— 这些都是 OAuth2 的东西，对方压根没做。</p>
 *
 * <p><b>为什么不能直接把 WeaverProvider 配一套参数用</b>：不是参数不同，是流程不同。
 * 泛微那边 exchange 要发两次请求，第二次要带上第一次换出来的 access_token；
 * 票据模式只发一次。硬塞进一个类，就会到处出现「本协议没有这一步」的 if。
 * 一个协议一个实现，各自把事实说清楚。</p>
 *
 * <p><b>成功判定看 HTTP 状态，不看响应体</b>：规范 §4.2 约定成功是 200 + 工号本体，
 * 失败是 400/401/404/500 + {@code {code,message}}。跟泛微那种「HTTP 200 里套
 * status/code 判成功」正好相反 —— 所以这里不共用泛微的 isSuccess。</p>
 *
 * <p><b>固定路径全是 null</b>：对方的 authorize / userinfo 地址是各自的应用注册页给的，
 * 没有「站点根 + 固定路径」这回事。所以配置页不会显示认证中心根地址框，
 * 两个完整地址必须填 —— 这是协议的事实，不是偷懒。</p>
 *
 * @see <a href="file:docs/20-三方系统单点登录对接规范.md">20-三方系统单点登录对接规范</a>
 */
@Slf4j
@Component
public class TicketProvider implements IdentityProvider {

    public static final String TYPE = "ticket";

    /** 连接/读取超时（毫秒）。与泛微适配器保持同一组值 */
    private static final int CONNECT_TIMEOUT = 5000;
    private static final int READ_TIMEOUT = 10000;

    /**
     * 对方 userinfo 的错误码 → 给人看的中文（规范附录 B）。
     *
     * <p>翻译成中文而不是原样带出：这些码会直接显示在登录失败页上，用户拿着
     * {@code TICKET_EXPIRED} 去找管理员，双方都不知道该改什么；翻成
     * 「票据已失效或已被使用」就自然指向「重新从入口登录」这个动作。</p>
     *
     * <p>不在表里的码用对方给的 {@code message}，再没有就显示原码 ——
     * 宁可显示一个看不懂的码，也不要吞掉对方想说的话。</p>
     */
    private static final Map<String, String> ERROR_MESSAGES = Map.ofEntries(
            Map.entry("TICKET_MISSING", "回调没有带回票据，请重新从入口登录"),
            // 过期与已使用刻意不区分（规范 §4.2）：区分了等于告诉攻击者「这张票刚刚还有效」
            Map.entry("TICKET_EXPIRED", "票据已失效或已被使用，请重新从入口登录"),
            Map.entry("INVALID_CLIENT", "client_id 未在对方系统注册，请联系管理员"),
            Map.entry("INVALID_SECRET", "client_secret 校验失败，请联系管理员检查密钥"),
            Map.entry("USER_NOT_FOUND", "该工号在对方系统中已不存在，请联系管理员"),
            Map.entry("INTERNAL_ERROR", "对方系统内部故障，请稍后重试")
    );

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    /**
     * 超时与泛微适配器同样：对方是另一套系统，但「连不上就尽快报错」这条没有区别。
     *
     * <p><b>不再用 RestTemplateBuilder 建</b>：这里必须把「跟随 3xx」关掉，
     * 而 Boot 默认挑的工厂（JDK 的 {@code SimpleClientHttpRequestFactory}）
     * 在 GET 时强制 {@code setInstanceFollowRedirects(true)}，没有开关可关。
     * 显式建一个自己关掉的工厂，比在 builder 上绕一圈再猜哪些设置生效更清楚。</p>
     */
    public TicketProvider(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        NoRedirectRequestFactory factory = new NoRedirectRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT);
        factory.setReadTimeout(READ_TIMEOUT);
        this.restTemplate = new RestTemplate(factory);
    }

    /**
     * 不跟随 3xx 的请求工厂。
     *
     * <p><b>为什么必须关</b>（2026-11-27 实测）：易捷宝 2.0 在「密钥不对」和
     * 「票据无效」两种情况下，都不是像文档写的那样回 401/400 + JSON 错误码，
     * 而是 <b>302 到自己的登录页</b>。跟随过去会拿到 200 + 一整页 HTML 登录页 ——
     * {@code tryParseJson} 解析失败，用户看到的是「对方返回的内容无法解析（HTTP 200）」，
     * 于是拿着一个「HTTP 200」却登不进去，不知道该改密钥还是该重新登录。</p>
     *
     * <p>关掉之后能拿到 302 本身，就能翻译成一句人能用的提示（见 {@link #explainRedirect}）。</p>
     */
    static class NoRedirectRequestFactory extends SimpleClientHttpRequestFactory {
        @Override
        protected void prepareConnection(java.net.HttpURLConnection connection, String httpMethod)
                throws java.io.IOException {
            super.prepareConnection(connection, httpMethod);
            connection.setInstanceFollowRedirects(false);
        }
    }

    @Override
    public String providerType() {
        return TYPE;
    }

    // ==================== 本协议的形态 ====================

    /**
     * 两个接口、都必须填完整地址、一次兑换就拿到身份。
     *
     * <p><b>为什么两个地址都标必填且不能推导</b>：对方给的是两个完整 URL，
     * 相互之间没有共同前缀可依赖（可能一个在 {@code /api/sso/}，另一个在
     * {@code /open/sso/}）。写「填根地址自动拼」等于教用户去猜一个不存在的规律。</p>
     */
    @Override
    public SsoShape shape() {
        return new SsoShape(
                List.of(
                        SsoField.required("authorizeUrl", "发起认证地址",
                                "浏览器 302 到这里，由对方判断登录态并出票。"),
                        SsoField.required("tokenUrl", "票据兑换地址",
                                "服务端直连，用票据换工号。")),
                // 没有 access_token 这一步：兑换即得工号
                false,
                // 没有固定路径，根地址推不出任何东西
                false);
    }

    // ==================== 两步 ====================

    /**
     * 拼发起认证地址：{@code authorize?client_id=&redirect_uri=&state=}。
     *
     * <p><b>不带 response_type</b>：那是 OAuth2 告诉授权服务器「我要 code」的参数。
     * 票据模式的 authorize 是普通出票接口，多传一个它没定义过的参数，好的实现会忽略，
     * 严格的实现会直接判参数错误 —— 没有好处，只有风险。</p>
     */
    @Override
    public String buildAuthorizeUrl(ProviderConfig config, String state) {
        return buildAuthorizeUrl(config, state, null);
    }

    /**
     * 带透传参数的发起地址（易捷宝 2.0 文档 §3.2 / §6.1）。
     *
     * <p><b>这个 token 是什么</b>：对方钉钉端在用户点菜单时生成的一个 60 秒凭证，
     * 只用来让 authorize 认出「当前是谁」。本端不解析、不存储、不理解 ——
     * 当作不透明字符串原样带过去就行。文档 §6.3 特别强调：<b>有或没有都不代表任何业务含义</b>，
     * 不要据此走不同分支。所以这里没有 if (token != null) 之外的处理逻辑。</p>
     *
     * <p><b>它不能省</b>：入口链接 {@code ?p=8&token=T} 上带了它、却没往 authorize 传，
     * 对方识别不出用户，会 302 到自己的登录页 —— 用户明明已经在易捷宝登录着，
     * 却要再登一次。不报错、只是体验差，所以最容易漏。</p>
     *
     * <p><b>不需要 URL 编码</b>（文档 §6.2：32 位十六进制）。但这里仍走 {@link #encode} ——
     * 万一对方哪天改了格式，编码过的不吃亏；十六进制编码前后是同一个字符串，成本为零。</p>
     */
    @Override
    public String buildAuthorizeUrl(ProviderConfig config, String state, String passthrough) {
        String base = requireUrl(config, config.authorizeUrl(), "发起认证地址（sso_authorize_url）");
        StringBuilder sb = new StringBuilder(base);
        char sep = base.indexOf('?') >= 0 ? '&' : '?';
        sb.append(sep).append("client_id=").append(encode(config.clientId()));
        sb.append('&').append("redirect_uri=").append(encode(config.redirectUri()));
        if (state != null && !state.isBlank()) {
            // state 对方会原样带回，本端靠它恢复回跳地址与维度号，不能省
            sb.append('&').append("state=").append(encode(state));
        }
        if (passthrough != null && !passthrough.isBlank()) {
            // 参数名固定叫 token（对方定的），不是本端随便挑的
            sb.append('&').append("token=").append(encode(passthrough.trim()));
        }
        return sb.toString();
    }

    /**
     * 用票据换工号：一次请求，成功看 HTTP 200。
     *
     * <p><b>请求方式必须配</b>（2026-11-25 起没有默认值）。规范 §4.2 规定的是 GET，
     * 但规范里也留了口子：「如果你们偏好 POST，接口 2 可以改 POST（JSON body），我们配合」。
     * 原来留空即 GET，于是配置页上那一栏永远是空的、看着像没配好；配到只收 POST 的
     * 对方时又要靠人去猜这一栏该怎么填。现在必须在页面上选一个。</p>
     *
     * <p><b>secret 放 query 是 GET 形态的必然</b>。OAuth2 那边尽量把密钥放 body 是因为
     * 它会进对方的访问日志；这里 GET 时无处可放，只能照办，本端日志用
     * {@link #maskUrl} 抹掉密钥和票据。</p>
     */
    @Override
    public String exchange(ProviderConfig config, String ticket) {
        if (ticket == null || ticket.isBlank()) {
            throw new BusinessException(401, "回调没有带回票据，请重新从入口登录");
        }
        String base = requireUrl(config, config.tokenUrl(), "票据兑换地址（sso_token_url）");

        Map<String, String> params = new LinkedHashMap<>();
        params.put("client_id", config.clientId());
        params.put("client_secret", config.clientSecret());
        params.put("ticket", ticket);

        String method = config.tokenMethod();
        if (method == null || method.isBlank()) {
            throw new BusinessException(500,
                    "维度 " + config.dimensionId() + " 的「兑换请求方式（sso_token_method）」未配置，"
                            + "请到「维度管理 → 集成配置」里选择 GET 或 POST");
        }
        JsonNode response = "POST".equalsIgnoreCase(method.trim())
                ? callAndParsePost(base, params, "兑换票据")
                : callAndParse(withQuery(base, params), "兑换票据");
        return identityOf(config, response);
    }

    // ==================== 内部 ====================

    /**
     * 从成功响应里取工号。
     *
     * <p>字段名必须配（2026-11-25 起不再回退 {@code workcode}）。取不到时报的错要指明字段名 ——
     * 对方把字段叫成 {@code employeeNo} 时，这一句能让人立刻知道该去改哪一栏，
     * 而不是以为对方没返回数据。</p>
     */
    private String identityOf(ProviderConfig config, JsonNode response) {
        String configured = config.userinfoField();
        if (configured == null || configured.isBlank()) {
            throw new BusinessException(500,
                    "维度 " + config.dimensionId() + " 的「用户标识字段（sso_userinfo_field）」未配置，"
                            + "请到「维度管理 → 集成配置」里填写对方返回工号的字段名");
        }
        String field = configured.trim();
        // 支持点号路径，与 weaver / oauth2 两个协议同一套行为
        String value = JsonFieldPath.text(response, field);
        if (value == null) {
            log.warn("票据兑换成功但响应里没有字段 {}（维度 {}），实际字段：{}",
                    field, config.dimensionId(), fieldNames(response));
            throw new BusinessException(401,
                    "对方返回的用户信息缺少字段 " + field + "，请检查「用户标识字段」配置");
        }
        // 前导零是工号的一部分（00123 与 123 是两个不同的人），只去前后空白
        return value;
    }

    /**
     * 真正发请求，并按 HTTP 状态判成败。
     *
     * <p>用 {@code getForEntity / postForEntity} 而不是 {@code getForObject}：后者非 2xx 会抛异常，
     * 而这里需要拿到对方的 {@code {code,message}} 把错误翻成人话。</p>
     */
    private JsonNode callAndParse(String url, String action) {
        return doCall(url, action, () -> restTemplate.getForEntity(URI.create(url), String.class));
    }

    /**
     * POST 表单提交（规范允许对方要求 POST 的变体）。
     *
     * <p>用表单而不是 JSON：规范给的这个口子原话是「POST（JSON body）」，
     * 但 {@code client_id/client_secret/ticket} 是标准的表单三元组，
     * 绝大多数框架两种都能收。选表单是因为万一对方框架只认其中一种，
     * 表单那侧的兼容性更宽 —— 真遇到只收 JSON 的，改这里一处即可。</p>
     */
    private JsonNode callAndParsePost(String url, Map<String, String> params, String action) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        params.forEach(form::add);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        HttpEntity<MultiValueMap<String, String>> entity = new HttpEntity<>(form, headers);
        return doCall(url, action,
                () -> restTemplate.postForEntity(URI.create(url), entity, String.class));
    }

    private JsonNode doCall(String url, String action, Supplier<ResponseEntity<String>> call) {
        try {
            ResponseEntity<String> resp = call.get();
            // 3xx：对方把「密钥不对」「票据无效」「client_id 不认」全部处理成了
            // 「跳去我的登录页」。RestTemplate 已经不再跟随，这里能拿到 302 本身
            if (resp.getStatusCode().is3xxRedirection()) {
                throw explainRedirect(resp, action);
            }
            JsonNode node = tryParseJson(resp.getBody());
            if (node == null) {
                throw nonJsonError(resp.getStatusCode().value(), resp.getBody(), action);
            }
            return node;
        } catch (HttpStatusCodeException e) {
            // 4xx/5xx：文档说响应体是 {code,message}，实测是一句纯文本（见 nonJsonError）
            throw translateError(e.getResponseBodyAsString(),
                    e.getStatusCode().value(), action);
        } catch (ResourceAccessException e) {
            log.error("{}：无法连接对方系统 url={}", action, maskUrl(url), e);
            throw new BusinessException(502, action + "失败：无法连接对方系统");
        } catch (RestClientException e) {
            log.error("{}：调用对方接口异常 url={}", action, maskUrl(url), e);
            throw new BusinessException(502, action + "失败：调用对方接口异常");
        }
    }

    /**
     * 3xx 的处理：对方让浏览器/客户端去登录页 = 它没认出这次请求是谁。
     *
     * <p><b>这不是「未知错误」</b>，而是三种很具体的情况之一，而它们是同一句话：
     * 凭证不对。实测（2026-11-27）易捷宝 2.0 对「client_secret 错」「client_id 未注册」
     * 「ticket 无效」统统 302 到 {@code /loginV.htm}，HTTP 层完全不给区分。</p>
     *
     * <p>给用户的提示按<b>最可能的原因</b>排序，并把对方的跳转目标写出来 ——
     * 运维看到 {@code /loginV.htm} 能立刻确认「是对方把请求当成了未登录的浏览器」，
     * 而不是以为我方请求发错了地方。</p>
     */
    private BusinessException explainRedirect(ResponseEntity<String> resp, String action) {
        String location = resp.getHeaders().getFirst("Location");
        log.warn("票据模式{}返回重定向（对方未认可本次请求）：status={} location={}",
                action, resp.getStatusCode().value(), location == null ? "(无)" : maskUrl(location));
        return new BusinessException(401, action + "失败：对方未认可以此次调用"
                + "（应用密钥、client_id 或票据有误，或对方要求先登录）。"
                + "对方跳转到了：" + (location == null ? "（未给出地址）" : maskUrl(location)));
    }

    /**
     * 非 JSON 错误体：把正文原文（截断）带出来。
     *
     * <p><b>为什么不写字面量「无法解析」</b>：实测对方参数错误时返回的是
     * 15 字节的 {@code 错误的请求}，正文本身就是全部线索。原来那句
     * 「对方返回的内容无法解析（HTTP 400）」把唯一的线索扔了，
     * 排查时只能抓包。这里把正文交出去，让人一眼看到对方到底说了什么。</p>
     */
    private BusinessException nonJsonError(int httpStatus, String body, String action) {
        String text = body == null ? "" : body.strip();
        // HTML 页面（比如登录页）整段带出来没用，只报长度与类型
        boolean looksHtml = text.startsWith("<!DOCTYPE") || text.startsWith("<html")
                || text.startsWith("<HTML");
        String detail;
        if (text.isEmpty()) {
            detail = "对方返回 HTTP " + httpStatus + "，响应体为空";
        } else if (looksHtml) {
            detail = "对方返回 HTTP " + httpStatus + " 和一个 HTML 页面（" + text.length()
                    + " 字节，多半是登录页或错误页），不是身份信息";
        } else {
            detail = "对方返回 HTTP " + httpStatus + "：" + truncate(text, 200);
        }
        log.error("{}：{}", action, detail);
        return new BusinessException(httpStatus >= 500 ? 502 : 401, action + "失败：" + detail);
    }

    private String truncate(String text, int max) {
        String oneLine = text.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= max ? oneLine : oneLine.substring(0, max) + "…";
    }

    /**
     * 把对方的错误翻译成能直接给人看的一句话。
     *
     * <p><b>先试 JSON，再退回纯文本</b>：文档 §4.4 说错误体是 {@code {code,message}}，
     * 但实测（2026-11-27）对方回的是纯文本 {@code 错误的请求}，两种都得接。
     * 纯文本时原文就是最好的信息，逐字带出来。</p>
     *
     * <p>优先级：认识的码 &gt; 对方给的 message &gt; 纯文本原文 &gt; 原样带出码 &gt; 只有 HTTP 状态。
     * 最后一档故意不写「未知错误」——那等于把排查线索丢干净了。</p>
     */
    private BusinessException translateError(String body, int httpStatus, String action) {
        JsonNode parsed = tryParseJson(body);
        if (parsed == null) {
            return nonJsonError(httpStatus, body, action);
        }
        String code = parsed.path("code").asText("");
        String message = parsed.path("message").asText("");
        String translated = ERROR_MESSAGES.get(code);
        String detail;
        if (translated != null) {
            detail = translated;
        } else if (!message.isBlank()) {
            detail = message;
        } else if (!code.isBlank()) {
            detail = "对方返回 " + code;
        } else {
            detail = "对方返回 HTTP " + httpStatus;
        }
        log.warn("票据模式{}失败 code={} message={} http={}", action, code, message, httpStatus);
        // 401：对方明确说「是谁不对」，这是登录失败；502：对方自己出问题，与我方配置无关
        return new BusinessException(httpStatus >= 500 ? 502 : 401, action + "失败：" + detail);
    }

    /** 取地址；没配就报可操作的错，而不是拿 null 拼出 "null?client_id=..." */
    private String requireUrl(ProviderConfig config, String explicitUrl, String what) {
        if (explicitUrl == null || explicitUrl.isBlank()) {
            throw new BusinessException(500,
                    "维度 " + config.dimensionId() + " 未填写" + what
                            + "。票据模式没有固定路径，无法由根地址推导，请到「集成配置」里填完整地址");
        }
        return explicitUrl.trim();
    }

    private String withQuery(String url, Map<String, String> params) {
        StringBuilder sb = new StringBuilder(url);
        char sep = url.indexOf('?') >= 0 ? '&' : '?';
        for (Map.Entry<String, String> e : params.entrySet()) {
            sb.append(sep).append(e.getKey()).append('=').append(encode(e.getValue()));
            sep = '&';
        }
        return sb.toString();
    }

    private JsonNode tryParseJson(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(body);
        } catch (Exception e) {
            return null;
        }
    }

    private String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    /** 日志脱敏：密钥与票据绝不能进日志（规范附录 C 第 6 条） */
    private String maskUrl(String url) {
        return url.replaceAll("client_secret=[^&]*", "client_secret=***")
                  .replaceAll("ticket=[^&]*", "ticket=***");
    }

    /** 取不到字段时把响应的字段名列出来，方便一眼看出对方用的是别的名字 */
    private String fieldNames(JsonNode node) {
        if (node == null || !node.isObject()) {
            return "（非 JSON 对象）";
        }
        StringBuilder sb = new StringBuilder();
        node.fieldNames().forEachRemaining(n -> sb.append(sb.length() == 0 ? "" : ", ").append(n));
        return sb.toString();
    }
}
