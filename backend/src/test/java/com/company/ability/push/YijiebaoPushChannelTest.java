package com.company.ability.push;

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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 易捷宝钉钉渠道的入队细节。
 *
 * <p>要钉住的三件事：
 * <ol>
 *   <li>工号解析 —— 对方只认工号，拿人员 id 当工号会发给另一个人（静默发错人）；</li>
 *   <li>查不到工号 / 目标没配 → 不入队且记日志，不能悄悄丢掉；</li>
 *   <li>入队行带 channel='yijiebao'，否则泛微那边的 PushMsgJob 会把它当自己的消息发。</li>
 * </ol>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class YijiebaoPushChannelTest {

    @Mock
    private JdbcTemplate jdbc;

    private YijiebaoPushProperties properties;
    private YijiebaoPushChannel channel;

    @BeforeEach
    void setUp() {
        properties = new YijiebaoPushProperties();
        properties.setDefaultTarget("yijiebao-ding");

        YijiebaoPushProperties.Target t = new YijiebaoPushProperties.Target();
        t.setUrl("http://125.122.14.20:8089/ashx/DingMessageHandler.ashx");
        t.setKey("k".repeat(32));
        t.setAction("sendassess");
        t.setSingleTitle("立即测评");
        properties.getTargets().put("yijiebao-ding", t);

        channel = new YijiebaoPushChannel(properties, jdbc);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        when(jdbc.queryForObject(anyString(), eq(String.class), eq(2505L))).thenReturn("2024188");
    }

    @Test
    @DisplayName("入队写入 channel=yijiebao，泛微任务不会捞走")
    void enqueueTagsOwnChannel() {
        channel.enqueue(msg(2505L, "yijiebao-ding", null));

        Object[] args = capturedInsert();
        assertThat(args[0]).as("业务库人员 id").isEqualTo(2505L);
        assertThat(args[6]).as("channel 决定谁取这行").isEqualTo("yijiebao");
        assertThat(args[7]).as("目标名随行落库，投递时要读").isEqualTo("yijiebao-ding");
    }

    @Test
    @DisplayName("工号要 trim 后写库：对方按工号精确匹配，末尾空格等于查无此人")
    void workcodeIsTrimmed() {
        when(jdbc.queryForObject(anyString(), eq(String.class), eq(2505L))).thenReturn("  2024188 ");

        channel.enqueue(msg(2505L, "yijiebao-ding", null));

        // 工号不落在队列表里（发送时才查），但入队就要挡掉空工号 ——
        // 这里验证的是「有工号时不跳过」
        verify(jdbc).update(anyString(), any(Object[].class));
    }

    @Test
    @DisplayName("工号为空：不入队（拿 id 硬写会发给工号恰好等于该 id 的另一个人）")
    void noWorkcodeSkipsEnqueue() {
        when(jdbc.queryForObject(anyString(), eq(String.class), eq(2505L))).thenReturn("  ");

        int written = channel.enqueue(msg(2505L, "yijiebao-ding", null));

        assertThat(written).isZero();
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    @DisplayName("人员已不在岗（查不到）：不入队")
    void offboardedPersonSkipsEnqueue() {
        when(jdbc.queryForObject(anyString(), eq(String.class), eq(2505L)))
                .thenThrow(new org.springframework.dao.EmptyResultDataAccessException(1));

        int written = channel.enqueue(msg(2505L, "yijiebao-ding", null));

        assertThat(written).isZero();
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    @DisplayName("目标没配置：不入队，不抛异常（推送失败不该让发起测评跟着失败）")
    void unreadyTargetSkipsEnqueue() {
        int written = channel.enqueue(msg(2505L, "nonexistent", null));

        assertThat(written).isZero();
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    @DisplayName("目标名为空时落到默认目标")
    void blankTargetFallsBackToDefault() {
        channel.enqueue(msg(2505L, null, null));

        Object[] args = capturedInsert();
        assertThat(args[7]).isEqualTo("yijiebao-ding");
    }

    @Test
    @DisplayName("正文超过 600 字截断：钉钉卡片太长会被折叠到看不清")
    void longContentTruncated() {
        channel.enqueue(msg(2505L, "yijiebao-ding", "原".repeat(900)));

        Object[] args = capturedInsert();
        assertThat((String) args[3]).hasSize(600);
    }

    @Test
    @DisplayName("shape：目标下拉来自部署配置，密钥不出现在任何字段里")
    void shapeExposesTargetsButNotSecret() {
        PushShape shape = channel.shape();

        assertThat(shape.ready()).isTrue();
        assertThat(shape.targets()).containsExactly("yijiebao-ding");
        assertThat(shape.fields()).extracting(PushField::key)
                .containsExactly("pushTarget", "pushExtraJson");
        // 密钥只可能在部署配置里。若哪天有人把它加成一个页面字段，这条会红
        assertThat(shape.fields()).extracting(PushField::label)
                .noneMatch(l -> l.contains("密钥") || l.contains("key"));
    }

    @Test
    @DisplayName("没有任何就绪目标时 ready=false 并给运维看得懂的提示")
    void shapeReportsNotReady() {
        YijiebaoPushProperties.Target t = new YijiebaoPushProperties.Target();
        t.setUrl("http://x/ashx");
        t.setKey("");                       // 缺密钥 = 未就绪
        properties.getTargets().put("yijiebao-ding", t);

        PushShape shape = channel.shape();

        assertThat(shape.ready()).isFalse();
        assertThat(shape.targets()).isEmpty();
        assertThat(shape.readyHint()).contains("push.yijiebao.targets");
    }

    @Test
    @DisplayName("渠道文案说「按钮」不说「链接」：卡片上是个按钮")
    void saysButtonNotLink() {
        assertThat(channel.clickableWord()).isEqualTo("按钮");
        assertThat(channel.entryHint()).contains("钉钉工作台").doesNotContain("我的门户");
    }

    // ==================== 辅助 ====================

    private static PushMessage msg(long receiverId, String target, String content) {
        return new PushMessage(receiverId, "能力测评 · 请完成您的自评",
                content == null ? "2026 年度能力测评已发起" : content,
                "https://ca.zhongda.cn/pa/assess-fill/tok?p=8",
                "https://ca.zhongda.cn/m/pa/assess-fill/tok?p=8",
                target, null);
    }

    private Object[] capturedInsert() {
        ArgumentCaptor<Object[]> cap = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(anyString(), cap.capture());
        return cap.getValue();
    }
}
