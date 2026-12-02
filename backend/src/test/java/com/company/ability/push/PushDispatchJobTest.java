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
import org.springframework.jdbc.core.RowMapper;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 发送器调度：状态转移与退避。
 *
 * <p>要钉住的是「一条消息最后到底怎么样了」这几条转移：成功 → status=1；
 * 可重试 → retry_count+1 + 排下次时间；次数用完 → status=2。
 * 这些状态就是运维回答「为什么我没收到」时唯一的依据，错一位就查不出来。</p>
 *
 * <p><b>断言方式是「捕获所有 update 再筛」而不是 {@code verify(sql, any(), any())}</b>：
 * {@code JdbcTemplate.update(String, Object...)} 是变长参数，Mockito 的 {@code any()}
 * 会被当成「匹配整个变长数组」（它实现了 VarargMatcher），于是三个 matcher 对两个实参
 * 永远不匹配 —— 那种失败信息看着像「方法没被调用」，很容易被误判成实现有 bug。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PushDispatchJobTest {

    @Mock
    private JdbcTemplate jdbc;

    @Mock
    private PushDeliverer deliverer;

    /** 本轮所有 UPDATE 的 SQL 与参数，按调用顺序 */
    private final List<String> sqls = new ArrayList<>();
    private final List<Object[]> args = new ArrayList<>();

    @BeforeEach
    void setUp() {
        when(deliverer.channelType()).thenReturn("yijiebao");
        when(deliverer.deliver(any())).thenReturn(PushDeliverer.DeliverResult.sent("userid=u1"));
    }

    @Test
    @DisplayName("发送成功：status=1 + sent_time，且把上次的错误清空")
    void sentMarksStatusOneAndClearsLastError() {
        PushDispatchJob job = newJobWithOneRow(0);

        assertThat(job.dispatchOne("yijiebao", deliverer)).isEqualTo(1);
        captureUpdates();

        assertThat(sqls).anySatisfy(s -> assertThat(s)
                .contains("status = 1")
                .contains("sent_time = SYSDATETIME()")
                // 曾经重试过、后来发出去的消息若留着上次的错误，事后查会被误读成失败
                .contains("last_error = ?"));
    }

    @Test
    @DisplayName("可重试：retry_count+1 并排下次时间，status 保持 0")
    void retrySchedulesNextAttempt() {
        when(deliverer.deliver(any())).thenReturn(PushDeliverer.DeliverResult.retry("超时"));
        PushDispatchJob job = newJobWithOneRow(0);

        job.dispatchOne("yijiebao", deliverer);
        captureUpdates();

        Object[] retryArgs = argsOf("retry_count = ?");
        assertThat(retryArgs[0]).as("第 1 次重试").isEqualTo(1);
        assertThat(retryArgs[1]).isInstanceOf(Timestamp.class);
        assertThat(((Timestamp) retryArgs[1]).toLocalDateTime())
                .as("第 1 次退避 1 分钟")
                .isAfter(LocalDateTime.now().plusSeconds(30));
        assertThat(retryArgs[3]).as("id").isEqualTo(1L);
        // status 不能动：动了这行就再也不会被捞起来
        assertThat(sqls).noneSatisfy(s -> assertThat(s).contains("status = 1"));
    }

    @Test
    @DisplayName("重试次数用尽：判死 status=2，原因里带最后一次失败")
    void exhaustedRetriesBecomeFatal() {
        when(deliverer.deliver(any())).thenReturn(PushDeliverer.DeliverResult.retry("还是超时"));
        PushDispatchJob job = newJobWithOneRow(4);      // 已重试 4 次，这次是第 5 次 → 判死

        job.dispatchOne("yijiebao", deliverer);
        captureUpdates();

        Object[] fatalArgs = argsOf("status = 2");
        assertThat((String) fatalArgs[0]).contains("重试 4 次仍失败").contains("还是超时");
        assertThat(sqls).noneSatisfy(s -> assertThat(s).contains("retry_count = ?"));
    }

    @Test
    @DisplayName("判死的行不再重试：只写 status=2，不排下一次")
    void fatalDoesNotScheduleRetry() {
        when(deliverer.deliver(any())).thenReturn(PushDeliverer.DeliverResult.fatal("工号不存在"));
        PushDispatchJob job = newJobWithOneRow(0);

        job.dispatchOne("yijiebao", deliverer);
        captureUpdates();

        assertThat(sqls).anySatisfy(s -> assertThat(s).contains("status = 2"));
        assertThat(sqls).noneSatisfy(s -> assertThat(s).contains("retry_count = ?"));
        assertThat((String) argsOf("status = 2")[0]).contains("工号不存在");
    }

    @Test
    @DisplayName("发送端抛异常：按可重试处理，不当成功（乐观判定会静默丢消息）")
    void exceptionIsRetryable() {
        when(deliverer.deliver(any())).thenThrow(new RuntimeException("boom"));
        PushDispatchJob job = newJobWithOneRow(0);

        job.dispatchOne("yijiebao", deliverer);
        captureUpdates();

        assertThat(sqls).anySatisfy(s -> assertThat(s).contains("retry_count = ?"));
        assertThat(sqls).noneSatisfy(s -> assertThat(s).contains("status = 1"));
    }

    @Test
    @DisplayName("队列为空时什么都不做（不写库）")
    void emptyQueueDoesNothing() {
        when(jdbc.query(anyString(), any(RowMapper.class), any())).thenReturn(List.of());
        PushDispatchJob job = new PushDispatchJob(jdbc, List.of(deliverer));

        assertThat(job.dispatchOne("yijiebao", deliverer)).isZero();

        // 一次 UPDATE 都不该有：空队列写库说明状态机在乱动
        verify(jdbc, org.mockito.Mockito.never())
                .update(anyString(), org.mockito.ArgumentMatchers.<Object[]>any());
    }

    @Test
    @DisplayName("只捞本渠道的待发行：泛微那批由 OA 的任务发，抢过来会重复发")
    void selectsOnlyOwnChannel() {
        PushDispatchJob job = newJobWithOneRow(0);

        job.dispatchOne("yijiebao", deliverer);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> queryArgs = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), queryArgs.capture());
        assertThat(sql.getValue())
                .contains("channel = ?")
                .contains("status = 0")
                // 退避中的行本轮不能被捞：捞了就等于把 1 分钟退避执行成 30 秒
                .contains("next_retry_time IS NULL OR next_retry_time <= SYSDATETIME()");
        assertThat(queryArgs.getValue()).containsExactly("yijiebao");
    }

    @Test
    @DisplayName("同一渠道出现两个发送端：启动即失败（否则同一批行会被发两遍）")
    void duplicateDelivererFailsFast() {
        PushDeliverer other = mock(PushDeliverer.class);
        when(other.channelType()).thenReturn("yijiebao");

        assertThatThrownBy(() -> new PushDispatchJob(jdbc, List.of(deliverer, other)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("重复");
    }

    @Test
    @DisplayName("一个渠道出错不影响另一个渠道")
    void oneChannelFailureDoesNotBlockOthers() {
        PushDeliverer second = mock(PushDeliverer.class);
        when(second.channelType()).thenReturn("other");
        when(second.deliver(any())).thenReturn(PushDeliverer.DeliverResult.sent("ok"));
        when(deliverer.deliver(any())).thenThrow(new RuntimeException("boom"));
        when(jdbc.query(anyString(), any(RowMapper.class), any())).thenReturn(List.of(row(0)));
        PushDispatchJob job = new PushDispatchJob(jdbc, List.of(deliverer, second));

        job.dispatch();

        verify(second).deliver(any());
    }

    // ==================== 辅助 ====================

    /**
     * 抓本轮所有 UPDATE。
     *
     * <p>第二个 matcher 必须是 {@code Object[].class} 的 captor：{@code JdbcTemplate.update}
     * 的第二个形参是变长参数，Mockito 把「数组类型的 captor / any()」当作 VarargMatcher，
     * 由它一次吃掉后面所有实参。写成 {@code sql.capture(), any(), any()} 会变成
     * 「3 个 matcher 抢 2 个位置」，永远匹配不上。</p>
     */
    private void captureUpdates() {
        ArgumentCaptor<String> sqlCap = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> argsCap = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc, atLeastOnce()).update(sqlCap.capture(), argsCap.capture());
        sqls.addAll(sqlCap.getAllValues());
        args.addAll(argsCap.getAllValues());
    }

    /** 按 SQL 内容找到对应那次 update 的参数 */
    private Object[] argsOf(String sqlFragment) {
        for (int i = 0; i < sqls.size(); i++) {
            if (sqls.get(i).contains(sqlFragment)) {
                return args.get(i);
            }
        }
        throw new AssertionError("没有找到含「" + sqlFragment + "」的 UPDATE，实际执行了：" + sqls);
    }

    private static PushDeliverer.QueueRow row(int retryCount) {
        return new PushDeliverer.QueueRow(1L, 2505L, "标题", "正文", null, null,
                "yijiebao-ding", null, retryCount);
    }

    private PushDispatchJob newJobWithOneRow(int retryCount) {
        when(jdbc.query(anyString(), any(RowMapper.class), any())).thenReturn(List.of(row(retryCount)));
        return new PushDispatchJob(jdbc, List.of(deliverer));
    }
}
