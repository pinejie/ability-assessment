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

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 泛微渠道的写库细节。
 *
 * <p>这个类要钉住的是<b>两套泛微并存时最容易出错的三件事</b>：
 * <ol>
 *   <li>消息类型码取目标自己的，不是全局常量 596 —— 新库里 596 可能是别的分类；</li>
 *   <li>跨库目标必须按工号把人员 id 换过来，找不到人时宁可不发也不能拿原 id 硬写；</li>
 *   <li>目标没配全时不入队，且必须记日志 —— 静默返回 0 会让人以为推送正常。</li>
 * </ol>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WeaverPushChannelTest {

    @Mock
    private JdbcTemplate primaryJdbc;

    private WeaverPushProperties properties;
    private WeaverPushChannel channel;

    @BeforeEach
    void setUp() {
        properties = new WeaverPushProperties();
        properties.setDefaultTarget("oa-8080");

        WeaverPushProperties.Target old = new WeaverPushProperties.Target();
        old.setPrimary(true);
        old.setDefaultMsgType(596);
        old.setResolveBy("none");

        WeaverPushProperties.Target fresh = new WeaverPushProperties.Target();
        fresh.setPrimary(true);          // 测试里不建真连接池，借 primary 走应用数据源
        fresh.setDefaultMsgType(601);
        fresh.setResolveBy("workcode");

        properties.getTargets().put("oa-8080", old);
        properties.getTargets().put("oa-7080", fresh);

        channel = new WeaverPushChannel(properties, primaryJdbc);
        when(primaryJdbc.update(anyString(), any(Object[].class))).thenReturn(1);
    }

    @Test
    @DisplayName("primary 目标：id 直接写，类型码取目标配置的 596")
    void primaryTargetKeepsIdAndUsesTargetMsgType() {
        channel.enqueue(msg(2505L, "oa-8080", null));

        Object[] args = capturedInsert();
        assertThat(args[0]).as("同库部署不做 id 换算").isEqualTo(2505L);
        assertThat(args[1]).isEqualTo(596);
        assertThat(args[6]).as("channel 列固定 weaver，OA 侧任务按它捞").isEqualTo("weaver");
        // 同库部署不该去查人员表
        verify(primaryJdbc, never()).queryForObject(anyString(), eq(String.class), any());
    }

    @Test
    @DisplayName("目标没指定时用 default-target")
    void nullTargetFallsBackToDefault() {
        channel.enqueue(msg(2505L, null, null));

        assertThat(capturedInsert()[1]).isEqualTo(596);
    }

    @Test
    @DisplayName("维度用 push_extra_json 覆盖类型码：同一套泛微里分不同消息分类")
    void extraJsonOverridesMsgType() {
        channel.enqueue(msg(2505L, "oa-8080", "{\"msgType\":601}"));

        assertThat(capturedInsert()[1]).isEqualTo(601);
    }

    @Test
    @DisplayName("push_extra_json 不是合法 JSON：退回目标默认值，不整条不发")
    void brokenExtraJsonFallsBack() {
        channel.enqueue(msg(2505L, "oa-8080", "msgType=601"));

        assertThat(capturedInsert()[1]).isEqualTo(596);
    }

    @Test
    @DisplayName("跨库目标：按工号把人员 id 换成目标库的 id")
    void crossDbTargetResolvesIdByWorkcode() {
        when(primaryJdbc.queryForObject(contains("workcode"), eq(String.class), eq(4345L)))
                .thenReturn("2026725");
        when(primaryJdbc.queryForList(contains("workcode = ?"), eq(Long.class), eq("2026725")))
                .thenReturn(List.of(1414L));

        channel.enqueue(msg(4345L, "oa-7080", null));

        Object[] args = capturedInsert();
        assertThat(args[0])
                .as("两套泛微同一个人 id 不同（实测老 4345 / 新 1414），拿老 id 写会发给别人")
                .isEqualTo(1414L);
        assertThat(args[1]).isEqualTo(601);
    }

    @Test
    @DisplayName("跨库目标里查不到这个人：不入队（拿原 id 硬写等于发给另一个人）")
    void crossDbTargetSkipsWhenPersonMissing() {
        when(primaryJdbc.queryForObject(anyString(), eq(String.class), eq(4345L)))
                .thenReturn("2026725");
        when(primaryJdbc.queryForList(anyString(), eq(Long.class), eq("2026725")))
                .thenReturn(List.of());

        int written = channel.enqueue(msg(4345L, "oa-7080", null));

        assertThat(written).isZero();
        verify(primaryJdbc, never()).update(contains("INSERT INTO uf_push_msg"), any(Object[].class));
    }

    @Test
    @DisplayName("跨库换算：取工号查业务库、换 id 查目标库 —— 两次打同一个库会静默发错人")
    void crossDbResolveQueriesBothDatabases() {
        // 真连接池不好造，这里用反射把目标库的 JdbcTemplate 换成一个 mock，
        // 才能分别断言「哪次查询打到了哪个库」
        JdbcTemplate targetDb = org.mockito.Mockito.mock(JdbcTemplate.class);
        when(primaryJdbc.queryForObject(contains("workcode"), eq(String.class), eq(4345L)))
                .thenReturn("2026725");
        when(targetDb.queryForList(anyString(), eq(Long.class), eq("2026725")))
                .thenReturn(List.of(1414L));
        when(targetDb.update(anyString(), any(Object[].class))).thenReturn(1);

        WeaverPushProperties.Target fresh = properties.getTargets().get("oa-7080");
        fresh.setPrimary(false);
        fresh.setUrl("jdbc:sqlserver://target");
        fresh.setUsername("u");
        fresh.setPassword("p");
        channel = new WeaverPushChannel(properties, primaryJdbc);
        org.springframework.test.util.ReflectionTestUtils.setField(
                channel, "targetJdbc", new java.util.HashMap<>(java.util.Map.of("oa-7080", targetDb)));

        int written = channel.enqueue(msg(4345L, "oa-7080", null));

        assertThat(written).isEqualTo(1);
        // 认人打业务库
        verify(primaryJdbc).queryForObject(contains("workcode"), eq(String.class), eq(4345L));
        verify(primaryJdbc, never()).queryForList(anyString(), eq(Long.class), eq("2026725"));
        // 换号打目标库
        verify(targetDb).queryForList(anyString(), eq(Long.class), eq("2026725"));
        ArgumentCaptor<Object[]> cap = ArgumentCaptor.forClass(Object[].class);
        verify(targetDb).update(contains("INSERT INTO uf_push_msg"), cap.capture());
        assertThat(cap.getValue()[0]).isEqualTo(1414L);
    }

    @Test
    @DisplayName("业务库里这个人没有工号：不入队")
    void crossDbTargetSkipsWhenNoWorkcode() {
        when(primaryJdbc.queryForObject(anyString(), eq(String.class), eq(4345L))).thenReturn("");

        int written = channel.enqueue(msg(4345L, "oa-7080", null));

        assertThat(written).isZero();
        verify(primaryJdbc, never()).update(contains("INSERT INTO uf_push_msg"), any(Object[].class));
    }

    @Test
    @DisplayName("目标没登记消息类型码（0）时不入队：拿 596 硬写会落到别的分类")
    void targetWithoutMsgTypeIsNotReady() {
        properties.getTargets().get("oa-7080").setDefaultMsgType(0);

        assertThat(properties.getTargets().get("oa-7080").ready()).isFalse();

        // 重新建一个渠道，让就绪列表在构造时重算
        channel = new WeaverPushChannel(properties, primaryJdbc);
        int written = channel.enqueue(msg(4345L, "oa-7080", null));

        assertThat(written).isZero();
        verify(primaryJdbc, never()).update(contains("INSERT INTO uf_push_msg"), any(Object[].class));
    }

    @Test
    @DisplayName("目标名根本不存在：不入队，不抛")
    void unknownTargetSkips() {
        int written = channel.enqueue(msg(2505L, "oa-9999", null));

        assertThat(written).isZero();
    }

    @Test
    @DisplayName("shape：只在就绪目标里给出下拉选项；一个都没有时 ready=false 并说明原因")
    void shapeReportsReadyTargets() {
        PushShape shape = channel.shape();

        assertThat(shape.targets()).containsExactly("oa-8080", "oa-7080");
        assertThat(shape.ready()).isTrue();
        assertThat(shape.readyHint()).isNull();
        assertThat(shape.field("pushTarget").required()).isTrue();
        // 扩展 JSON 是高级项，不能挡保存
        assertThat(shape.field("pushExtraJson").required()).isFalse();
        assertThat(shape.field("pushExtraJson").kind()).isEqualTo(PushField.Kind.TEXT);
    }

    @Test
    @DisplayName("一个目标都没配好：shape 说清楚原因，页面据此提示运维补配置")
    void shapeExplainsWhenNoTargetReady() {
        properties.getTargets().values().forEach(t -> t.setDefaultMsgType(0));
        channel = new WeaverPushChannel(properties, primaryJdbc);

        PushShape shape = channel.shape();

        assertThat(shape.ready()).isFalse();
        assertThat(shape.targets()).isEmpty();
        assertThat(shape.readyHint()).contains("push.weaver.targets");
    }

    @Test
    @DisplayName("正文超 500 字由渠道再截一次（上层已截，这里是双保险）")
    void contentIsTruncated() {
        channel.enqueue(new PushMessage(2505L, "标题", "原".repeat(800), null, null, "oa-8080", null));

        assertThat((String) capturedInsert()[3]).hasSize(500);
    }

    // ==================== 辅助 ====================

    private static PushMessage msg(long receiverId, String target, String extraJson) {
        return new PushMessage(receiverId, "能力测评 · 请完成您的自评", "正文", "http://a/pc", "http://a/m",
                target, extraJson);
    }

    private Object[] capturedInsert() {
        ArgumentCaptor<Object[]> cap = ArgumentCaptor.forClass(Object[].class);
        verify(primaryJdbc).update(contains("INSERT INTO uf_push_msg"), cap.capture());
        return cap.getValue();
    }
}
