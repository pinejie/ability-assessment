package com.company.ability.service;

import com.company.ability.push.PushChannel;
import com.company.ability.push.PushChannelRegistry;
import com.company.ability.push.PushMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 消息入队的<b>业务语义</b>单测。
 *
 * <p>2026-11-27 起本类只钉「该不该发、发给谁、发什么」——写库细节（SQL、消息类型码、
 * 目标库人员 id 换算）搬到了 {@code WeaverPushChannelTest}。这条边界让本类的用例
 * 一条都不用跟着渠道实现变，将来加企微也不用改这里。</p>
 *
 * 仍然锁定的事：
 * ① token 只能在 pcUrl/mobileUrl，绝不能进 content（泛微会过滤+截断正文）；
 * ② 一人一行，同人多角色必须拆成多行（合并会导致链接只有第一个能用）；
 * ③ 撤回通知只发已提交者，待评者不推。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AssessPushServiceTest {

    private static final long TASK_ID = 88L;
    private static final String BASE = "http://assess.example.com";

    @Mock
    private JdbcTemplate jdbc;

    @Mock
    private DimensionIntegrationService integrationService;

    @Mock
    private PushChannelRegistry channelRegistry;

    @Mock
    private PushChannel channel;

    private AssessPushService service;

    @BeforeEach
    void setUp() {
        service = new AssessPushService(jdbc, integrationService, channelRegistry);
        ReflectionTestUtils.setField(service, "fillBaseUrl", BASE);
        when(channel.enqueue(any())).thenReturn(1);
        when(channelRegistry.find(any())).thenReturn(channel);
        // 引导语现在由渠道给（2026-11-27），Mockito 的 mock 不会执行接口的 default 方法，
        // 所以必须在这里还原泛微渠道的真实返回 —— 否则测的是「null 拼进去」这种不存在的行为。
        // 真实值见 WeaverPushChannel#clickableWord / #entryHint，两处必须一致。
        when(channel.clickableWord()).thenReturn("链接");
        when(channel.entryHint()).thenReturn(
                "也可从系统入口进入：PC 端「我的门户 → 能力测评」，移动端「工作台 → 其它应用 → 能力测评」。");
        // 默认：每个人都能反查到维度 3「中达集团」，该维度配的是泛微 → 老泛微。
        // 个别用例覆写这两行来验证「按人分流」「算不出维度就不推」。
        when(integrationService.resolveDimension(anyLong())).thenReturn(3L);
        when(integrationService.dimensionName(anyLong())).thenReturn("中达集团");
        when(integrationService.pushTarget(any())).thenReturn(
                new DimensionIntegrationService.PushTarget("weaver", "oa-8080", null));
    }

    @Test
    @DisplayName("writeInvites：token 只出现在链接里，正文里不能有")
    void inviteKeepsTokenOutOfContent() {
        service.writeInvites(TASK_ID, 2026, 20, "张晓明",
                List.of(link("SELF", 2505L, "tok-self")));

        PushMessage msg = capturedMessage();
        // 链接末尾带收件人所属维度号（默认桩是维度 3）：登录时前端靠它选对 SSO 配置。
        // 不带号会落到后端默认维度（老泛微 8080），新泛微的人点开会跳到老泛微登录页。
        assertThat(msg.pcUrl()).isEqualTo(BASE + "/pa/assess-fill/tok-self?p=3");
        // 移动端单独一条路径：泛微 e9 按终端分别取 pc_url / mobile_url，
        // 同一个地址在手机上排版不可用（2026-11-14）。
        assertThat(msg.mobileUrl()).isEqualTo(BASE + "/m/pa/assess-fill/tok-self?p=3");
        assertThat(msg.content()).doesNotContain("tok-self");
        assertThat(msg.content()).contains("2026");
        // 项数不进正文（2026-12-02）：评价人关心评谁、什么时候评完，项数在填写页有进度条
        assertThat(msg.content()).doesNotContain("能力项");
        // 入口说明：链接会过期、也可能在消息列表里翻不到，用户得知道自己能去哪儿进
        assertThat(msg.content()).contains("我的门户").contains("工作台");
    }

    @Test
    @DisplayName("writeInvites：三种角色文案不同，接收人一人一条")
    void inviteUsesRoleSpecificCopy() {
        service.writeInvites(TASK_ID, 2026, 20, "张晓明", List.of(
                link("SELF", 2505L, "t1"),
                link("LEADER", 2144L, "t2"),
                link("RATER360", 3785L, "t3")));

        List<PushMessage> all = capturedMessages(3);

        assertThat(all.get(0).title()).contains("自评");
        assertThat(all.get(1).title()).contains("上级评价");
        assertThat(all.get(2).title()).contains("360 评价");

        // receiverId 每人独立一条，不拼逗号串
        assertThat(all.get(0).receiverId()).isEqualTo(2505L);
        assertThat(all.get(1).receiverId()).isEqualTo(2144L);
        assertThat(all.get(2).receiverId()).isEqualTo(3785L);
    }

    @Test
    @DisplayName("同一人在同一任务有多个角色时，拆成多条各自独立的链接")
    void sameRaterWithTwoRolesGetsTwoRows() {
        service.writeInvites(TASK_ID, 2026, 20, "张晓明", List.of(
                link("LEADER", 2505L, "tok-leader"),
                link("RATER360", 2505L, "tok-rater360")));

        List<PushMessage> all = capturedMessages(2);

        // 同一个人，两条；链接不同，各自能打开
        assertThat(all.get(0).receiverId()).isEqualTo(2505L);
        assertThat(all.get(1).receiverId()).isEqualTo(2505L);
        assertThat(all.get(0).pcUrl()).endsWith("/tok-leader?p=3");
        assertThat(all.get(1).pcUrl()).endsWith("/tok-rater360?p=3");
    }

    @Test
    @DisplayName("链接里的维度号取收件人维度，不是发起人/任务维度（否则登录跳到别的泛微）")
    void linkCarriesReceiverDimensionNotTaskDimension() {
        // 真实故障：任务 30 建在维度 3（中达集团），但评价人陆嘉民分部属于维度 7（新材料）。
        // 消息按收件人维度进了新泛微，链接却不带维度号 → 登录落到默认维度（老泛微 8080），
        // 人明明在新泛微里点消息，跳出来的却是老泛微登录页。
        when(integrationService.resolveDimension(4345L)).thenReturn(7L);
        when(integrationService.dimensionName(7L)).thenReturn("新材料");
        when(integrationService.pushTarget(7L)).thenReturn(
                new DimensionIntegrationService.PushTarget("weaver", "oa-7080", null));

        service.insert(4345L, "陆嘉民", "标题", "正文", "tok",
                AssessPushService.FillPaths.PA, new java.util.ArrayList<>());

        PushMessage msg = capturedMessage();
        assertThat(msg.pcUrl()).isEqualTo(BASE + "/pa/assess-fill/tok?p=7");
        assertThat(msg.mobileUrl()).isEqualTo(BASE + "/m/pa/assess-fill/tok?p=7");
        assertThat(msg.pcUrl()).as("不能带成任务维度 3").doesNotContain("p=3");
    }

    @Test
    @DisplayName("一次发起里两人维度不同时，各自链接带各自的维度号")
    void eachReceiverGetsOwnDimensionInLink() {
        when(integrationService.resolveDimension(2505L)).thenReturn(3L);
        when(integrationService.resolveDimension(4345L)).thenReturn(7L);
        when(integrationService.dimensionName(3L)).thenReturn("中达集团");
        when(integrationService.dimensionName(7L)).thenReturn("新材料");
        when(integrationService.pushTarget(3L)).thenReturn(
                new DimensionIntegrationService.PushTarget("weaver", "oa-8080", null));
        when(integrationService.pushTarget(7L)).thenReturn(
                new DimensionIntegrationService.PushTarget("weaver", "oa-7080", null));

        service.writeInvites(TASK_ID, 2026, 20, "张晓明", List.of(
                link("LEADER", 2505L, "t1"),
                link("RATER360", 4345L, "t2")));

        List<PushMessage> all = capturedMessages(2);
        assertThat(all.get(0).pcUrl()).endsWith("t1?p=3");
        assertThat(all.get(1).pcUrl()).endsWith("t2?p=7");
    }

    @Test
    @DisplayName("算不出维度时不编造维度号，链接保持原样（宁可用后端默认，也不带个错数字）")
    void linkHasNoDimensionWhenUnresolvable() {
        // 算不出维度的人根本不会入队（B 方案直接跳过），所以这里直接验 link 的兜底行为：
        // 传 null 时不能生成 "?p=null" 这种打不开的地址。
        String built = ReflectionTestUtils.invokeMethod(service, "link", "tok",
                AssessPushService.FillPaths.PA.pc(), null);
        assertThat(built).isEqualTo(BASE + "/pa/assess-fill/tok");
        assertThat(built).doesNotContain("p=");
    }

    @Test
    @DisplayName("token 为 null 也照常拼链接（IDP 通知无 token，落地页走登录态）")
    void linkBuiltWithoutToken() {
        String built = ReflectionTestUtils.invokeMethod(service, "link", null,
                "/idp/plans/12/part1", 7L);
        assertThat(built).isEqualTo(BASE + "/idp/plans/12/part1?p=7");
    }

    @Test
    @DisplayName("推送目标取收件人本人所属维度的配置，不是发起人维度的配置")
    void targetComesFromReceiverDimension() {
        // 收件人 4345 属于维度 7「新材料」，该维度配的是新泛微 oa-7080
        when(integrationService.resolveDimension(4345L)).thenReturn(7L);
        when(integrationService.dimensionName(7L)).thenReturn("新材料");
        when(integrationService.pushTarget(7L)).thenReturn(
                new DimensionIntegrationService.PushTarget("weaver", "oa-7080", "{\"msgType\":1256}"));
        when(channelRegistry.find("weaver")).thenReturn(channel);

        service.insert(4345L, "陆嘉民", "标题", "正文", "tok",
                AssessPushService.FillPaths.PA, new java.util.ArrayList<>());

        verify(integrationService).pushTarget(7L);
        PushMessage msg = capturedMessage();
        assertThat(msg.target()).isEqualTo("oa-7080");
        assertThat(msg.extraJson()).isEqualTo("{\"msgType\":1256}");
    }

    @Test
    @DisplayName("同一次发起里两个人分属不同维度时，各走各的平台")
    void receiversInDifferentDimensionsGetDifferentTargets() {
        // 2505 王国栋 → 维度 3 中达集团 → 老泛微；4345 陆嘉民 → 维度 7 新材料 → 新泛微
        when(integrationService.resolveDimension(2505L)).thenReturn(3L);
        when(integrationService.resolveDimension(4345L)).thenReturn(7L);
        when(integrationService.dimensionName(3L)).thenReturn("中达集团");
        when(integrationService.dimensionName(7L)).thenReturn("新材料");
        when(integrationService.pushTarget(3L)).thenReturn(
                new DimensionIntegrationService.PushTarget("weaver", "oa-8080", null));
        when(integrationService.pushTarget(7L)).thenReturn(
                new DimensionIntegrationService.PushTarget("weaver", "oa-7080", null));

        service.writeInvites(TASK_ID, 2026, 20, "张晓明", List.of(
                link("LEADER", 2505L, "t1"),
                link("RATER360", 4345L, "t2")));

        List<PushMessage> all = capturedMessages(2);
        assertThat(all.get(0).target()).as("中达的人走老泛微").isEqualTo("oa-8080");
        assertThat(all.get(1).target()).as("新材的人走新泛微").isEqualTo("oa-7080");
    }

    @Test
    @DisplayName("算不出所属维度就不推，并把人和原因带回给操作人（B 方案，不兜底猜）")
    void unresolvableDimensionIsSkippedWithReason() {
        when(integrationService.resolveDimension(4345L)).thenReturn(null);

        AssessPushService.PushOutcome outcome = service.writeInvites(TASK_ID, 2026, 20, "张晓明",
                List.of(link("RATER360", 4345L, "t2")));

        assertThat(outcome.written()).isZero();
        verify(channel, never()).enqueue(any());
        assertThat(outcome.skipped()).hasSize(1);
        assertThat(outcome.skipped().get(0).receiverId()).isEqualTo(4345L);
        // 原因要能直接给 HR 看：说清是「分部没授权给任何维度」，并告诉他去哪儿配
        assertThat(outcome.skipped().get(0).reason())
                .contains("算不出他属于哪个维度")
                .contains("维度管理");
        assertThat(outcome.warningText())
                .contains("未收到消息")
                .contains("张三")
                .contains("手工转达");
    }

    @Test
    @DisplayName("人属于某维度但该维度没配推送：也不推，原因点名是哪个维度没配")
    void dimensionWithoutPushConfigIsSkipped() {
        when(integrationService.resolveDimension(4345L)).thenReturn(6L);
        when(integrationService.dimensionName(6L)).thenReturn("美克斯");
        when(integrationService.pushTarget(6L)).thenReturn(null);

        AssessPushService.PushOutcome outcome = service.writeInvites(TASK_ID, 2026, 20, "张晓明",
                List.of(link("RATER360", 4345L, "t2")));

        assertThat(outcome.written()).isZero();
        verify(channel, never()).enqueue(any());
        assertThat(outcome.skipped().get(0).reason())
                .contains("美克斯")
                .contains("没有启用推送渠道");
    }

    @Test
    @DisplayName("渠道没有实现时返回 0 且不抛：库里可能留着老页面配的 dingtalk")
    void unimplementedChannelDoesNotThrow() {
        when(integrationService.pushTarget(any())).thenReturn(
                new DimensionIntegrationService.PushTarget("dingtalk", null, null));
        when(channelRegistry.find("dingtalk")).thenReturn(null);

        AssessPushService.PushOutcome outcome = service.writeInvites(TASK_ID, 2026, 20, "张晓明",
                List.of(link("SELF", 2505L, "tok")));

        assertThat(outcome.written())
                .as("发消息失败不该让发起任务/撤回这些主流程跟着失败")
                .isZero();
        // 渠道没实现也是「这个人没收到」，同样要说出来
        assertThat(outcome.skipped()).hasSize(1);
        assertThat(outcome.skipped().get(0).reason()).contains("没有实现");
    }

    @Test
    @DisplayName("writeVoids：正文携带真实撤回原因（Q12），链接仍用旧 token")
    void voidCarriesReason() {
        service.writeVoids(TASK_ID, "张晓明", 2026, "客户评价人漏选财务部王强",
                List.of(row("rater_resource_id", 2144L, "access_token", "tok-old")));

        PushMessage msg = capturedMessage();
        assertThat(msg.content()).contains("已被管理员撤回")
                .contains("客户评价人漏选财务部王强")
                .contains("作废清除");
        assertThat(msg.pcUrl()).isEqualTo(BASE + "/pa/assess-fill/tok-old?p=3");
        assertThat(msg.receiverId()).isEqualTo(2144L);
    }

    @Test
    @DisplayName("writeReminds：催办只推未提交的人，链接用自己的 token")
    void remindGoesToPendingOnly() {
        service.writeReminds(TASK_ID, 2, 2026, "张晓明",
                List.of(row("rater_resource_id", 3785L, "access_token", "tok-r", "rater_type", "RATER360")));

        PushMessage msg = capturedMessage();
        assertThat(msg.receiverId()).isEqualTo(3785L);
        assertThat(msg.content()).contains("尽快完成").contains("我的门户").contains("工作台");
        assertThat(msg.pcUrl()).endsWith("/tok-r?p=3");
    }

    @Test
    @DisplayName("催办文案的年度取任务年度，不写死 2026（跨年还在催时不会写错年）")
    void remindUsesTaskYear() {
        service.writeReminds(TASK_ID, 1, 2027, "张晓明",
                List.of(row("rater_resource_id", 3785L, "access_token", "tok-r", "rater_type", "RATER360")));

        assertThat(capturedMessage().content()).contains("2027 年度").doesNotContain("2026");
    }

    @Test
    @DisplayName("撤回文案不带入口说明：那条消息是「已作废」，不该指路让人去补做什么")
    void voidHasNoEntryHint() {
        service.writeVoids(TASK_ID, "张晓明", 2026, "客户评价人漏选财务部王强",
                List.of(row("rater_resource_id", 2144L, "access_token", "tok-old")));

        assertThat(capturedMessage().content()).doesNotContain("我的门户").doesNotContain("工作台");
    }

    @Test
    @DisplayName("insert：正文超过 500 字时截断（防御性，正常路径 reason≤200 到不了）")
    void longContentTruncated() {
        service.insert(1L, null, "标题", "原".repeat(800), "tok", AssessPushService.FillPaths.PA, new java.util.ArrayList<>());

        assertThat(capturedMessage().content()).hasSize(500);
    }

    @Test
    @DisplayName("未配置评分域名时不编造链接")
    void noBaseUrlMeansNoLink() {
        ReflectionTestUtils.setField(service, "fillBaseUrl", "");

        service.writeInvites(TASK_ID, 2026, 20, "张晓明", List.of(link("SELF", 2505L, "tok")));

        PushMessage msg = capturedMessage();
        assertThat(msg.pcUrl()).isNull();
        assertThat(msg.mobileUrl()).isNull();
    }

    @Test
    @DisplayName("remindRound：从 remind_count 取最大值，不能数行数（一次催 3 人会算成 3 轮）")
    void remindRoundUsesMaxRemindCount() {
        when(jdbc.queryForObject(contains("MAX(remind_count)"), eq(Integer.class), eq(TASK_ID)))
                .thenReturn(2);

        assertThat(service.remindRound(TASK_ID)).isEqualTo(2);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForObject(sql.capture(), eq(Integer.class), eq(TASK_ID));
        assertThat(sql.getValue())
                .contains("uf_assess_task_rater")
                .doesNotContain("uf_push_msg")
                .doesNotContain("biz_key");
    }

    @Test
    @DisplayName("submittedRaters：按 submit_time 判定，不能按 status=1（撤回后已被置 3）")
    void submittedRatersUsesSubmitTimeNotStatus() {
        when(jdbc.queryForList(anyString(), eq(TASK_ID))).thenReturn(List.of());

        service.submittedRaters(TASK_ID);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForList(sql.capture(), eq(TASK_ID));
        assertThat(sql.getValue())
                .contains("submit_time IS NOT NULL")
                .doesNotContain("status = 1");
    }

    @Test
    @DisplayName("正文里「点链接」还是「点按钮」由收件人所在渠道决定（泛微/钉钉不同）")
    void actionWordComesFromChannel() {
        // 钉钉：卡片上是个按钮，且他们的人没有泛微账号 —— 不能说「点链接」更别说「从我的门户进」
        when(channel.clickableWord()).thenReturn("按钮");
        when(channel.entryHint()).thenReturn("也可从钉钉工作台进入「能力测评」。");

        service.writeInvites(TASK_ID, 2026, 20, "张晓明", List.of(link("SELF", 2505L, "tok")));

        String content = capturedMessage().content();
        assertThat(content).contains("请点击下方按钮进入");
        assertThat(content).contains("钉钉工作台");
        // 这是这次改动要修的核心：货架的人被指去泛微就是死路
        assertThat(content).doesNotContain("我的门户");
        assertThat(content).doesNotContain("点链接").doesNotContain("点击下方链接");
    }

    @Test
    @DisplayName("催办只补入口说明、不说「请点击下方链接」：人已经知道要点消息")
    void remindHasEntryHintOnly() {
        when(channel.entryHint()).thenReturn("也可从钉钉工作台进入「能力测评」。");

        service.writeReminds(TASK_ID, 1, 2026, "张晓明",
                List.of(row("rater_resource_id", 3785L, "access_token", "tok-r", "rater_type", "SELF")));

        String content = capturedMessage().content();
        assertThat(content).contains("钉钉工作台");
        assertThat(content).doesNotContain("请点击下方");
    }

    // ==================== 辅助 ====================

    private PushMessage capturedMessage() {
        ArgumentCaptor<PushMessage> cap = ArgumentCaptor.forClass(PushMessage.class);
        verify(channel).enqueue(cap.capture());
        return cap.getValue();
    }

    private List<PushMessage> capturedMessages(int expected) {
        ArgumentCaptor<PushMessage> cap = ArgumentCaptor.forClass(PushMessage.class);
        verify(channel, times(expected)).enqueue(cap.capture());
        return cap.getAllValues();
    }

    private static com.company.ability.vo.PaTaskVO.RaterLink link(String type, long resourceId, String token) {
        com.company.ability.vo.PaTaskVO.RaterLink l = new com.company.ability.vo.PaTaskVO.RaterLink();
        l.setRaterType(type);
        l.setRaterResourceId(resourceId);
        l.setAccessToken(token);
        l.setRaterName("张三");
        return l;
    }

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new java.util.HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }
}
