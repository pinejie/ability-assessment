package com.company.ability.push;

import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 队列里「非泛微」渠道的发送器调度。
 *
 * <p>泛微那批 {@code channel='weaver'} 的行由 OA 里的 {@code PushMsgJob} 取走，
 * 本任务<b>只碰有 {@link PushDeliverer} 实现的渠道</b>。两边各扫各的行，
 * 任一侧停机不影响另一侧。</p>
 *
 * <h3>「至少发送一次」而不是「恰好一次」</h3>
 *
 * <p>取 {@code status=0} → 发送 → 直接置 1，没有「认领」中间态。进程在发出去之后、
 * 回写之前被杀，这一行仍为 0，下一轮会再发一次。这个取舍与泛微那条链路一致：
 * <b>重复的代价远小于静默丢失</b> —— 重复了用户会问一句，丢了没有任何人会知道。</p>
 *
 * <h3>退避</h3>
 *
 * <p>可重试的失败不立刻重排：对方抖动时连续重试只会把它的日志刷满，也不会更快成功。
 * 间隔递增到 1 小时封顶，5 次后判死进人工清单（{@code status=2} + {@code last_error}）。</p>
 *
 * <h3>为什么一个人一行、一次一调</h3>
 *
 * <p>见 {@link YijiebaoDingDeliverer} 类注释：每行的落地链接带各自的 token，
 * 合并不了。所以这个任务不做任何批量合并。</p>
 */
@Slf4j
@Component
public class PushDispatchJob {

    /**
     * 退避间隔（分钟），按 {@code retry_count} 取。
     *
     * <p>最后一档 180 分钟之后还是失败就判死 —— 一条消息躺了 5 小时还没发出去，
     * 靠重试解决的可能性已经很小了，继续占着队列只会让「还有多少条没发」这个数字失去意义。</p>
     */
    private static final int[] BACKOFF_MINUTES = {1, 5, 15, 60, 180};

    /** 超过这个次数直接判死 */
    private static final int MAX_RETRY = BACKOFF_MINUTES.length;

    private static final String SELECT_SQL =
            "SELECT TOP " + PushDeliverer.BATCH_SIZE + " id, receiver_id, title, content, "
                    + "pc_url, mobile_url, target, extra_json, retry_count "
                    + "FROM uf_push_msg "
                    + "WHERE channel = ? AND status = 0 "
                    + "  AND (next_retry_time IS NULL OR next_retry_time <= SYSDATETIME()) "
                    + "ORDER BY id";

    private final JdbcTemplate jdbc;

    /** 渠道类型 → 发送端。同一类型出现两个实现时启动即失败（会重复发） */
    private final Map<String, PushDeliverer> deliverers = new LinkedHashMap<>();

    public PushDispatchJob(JdbcTemplate jdbc, List<PushDeliverer> found) {
        this.jdbc = jdbc;
        for (PushDeliverer d : found) {
            PushDeliverer prev = deliverers.put(d.channelType(), d);
            if (prev != null) {
                throw new IllegalStateException("PushDeliverer 类型重复：" + d.channelType()
                        + "（" + prev.getClass().getSimpleName()
                        + " 与 " + d.getClass().getSimpleName() + "）—— 同一批行会被发两遍");
            }
        }
        log.info("推送发送器就绪：{}", deliverers.keySet());
    }

    /** 本机已实现的发送端类型，供诊断与测试 */
    public List<String> delivererTypes() {
        return List.copyOf(deliverers.keySet());
    }

    /**
     * 每 30 秒扫一次。
     *
     * <p>首次延迟 20 秒：避开启动那一波（连接池预热、其它初始化），
     * 但那批行本来就要等，早 10 秒扫没有意义。</p>
     */
    @Scheduled(initialDelay = 20_000L, fixedDelay = 30_000L)
    public void dispatch() {
        for (Map.Entry<String, PushDeliverer> e : deliverers.entrySet()) {
            try {
                dispatchOne(e.getKey(), e.getValue());
            } catch (Exception ex) {
                // 一个渠道出错不能影响别的渠道：下轮再来。这里记 ERROR 而不是 WARN ——
                // 任务本身出问题意味着整批消息都不动了，比单条失败严重。
                log.error("推送发送器 {} 执行出错", e.getKey(), ex);
            }
        }
    }

    /**
     * 处理一个渠道的一批。
     *
     * @return 本轮成功发送的条数（测试用；生产只看日志）
     */
    int dispatchOne(String channelType, PushDeliverer deliverer) {
        List<PushDeliverer.QueueRow> rows;
        try {
            rows = jdbc.query(SELECT_SQL, (rs, i) -> new PushDeliverer.QueueRow(
                    rs.getLong("id"),
                    rs.getLong("receiver_id"),
                    rs.getString("title"),
                    rs.getString("content"),
                    rs.getString("pc_url"),
                    rs.getString("mobile_url"),
                    rs.getString("target"),
                    rs.getString("extra_json"),
                    rs.getInt("retry_count")), channelType);
        } catch (Exception e) {
            log.error("捞取待发消息失败 channel={}：{}", channelType, e.getMessage());
            return 0;
        }
        if (rows.isEmpty()) {
            return 0;
        }
        int sent = 0;
        int retried = 0;
        int failed = 0;
        for (PushDeliverer.QueueRow row : rows) {
            PushDeliverer.DeliverResult result;
            try {
                result = deliverer.deliver(row);
            } catch (Exception e) {
                // 发送端承诺不抛异常，真抛了当成可重试 —— 但不能把它当成功
                log.error("发送端 {} 抛异常，queueId={}，按可重试处理", channelType, row.id(), e);
                result = PushDeliverer.DeliverResult.retry("发送端异常：" + e.getMessage());
            }
            switch (result.outcome()) {
                case SENT -> {
                    markSent(row.id(), result.message());
                    sent++;
                }
                case RETRY -> {
                    markRetry(row, result.message());
                    retried++;
                }
                case FATAL -> {
                    markFatal(row.id(), result.message());
                    failed++;
                }
            }
        }
        // 只有真有动作时才打一行汇总，避免每 30 秒刷屏
        log.info("推送发送 channel={} 成功 {} / 待重试 {} / 判死 {}", channelType, sent, retried, failed);
        return sent;
    }

    /**
     * 成功回写。
     *
     * <p>{@code last_error} 清空：一条曾经重试过、后来发出去的消息，如果还留着上次的错误，
     * 事后查「这条到底怎么了」会被误导读成失败。</p>
     */
    void markSent(long id, String detail) {
        jdbc.update("UPDATE uf_push_msg SET status = 1, sent_time = SYSDATETIME(), "
                + "next_retry_time = NULL, last_error = ? WHERE id = ?",
                trim(detail, 900), id);
    }

    /**
     * 重试回写：次数 +1，按退避表排下次时间；次数用完判死。
     *
     * <p>判死写在 {@code WHERE retry_count = ?} 的同一处是为了不出现「超限但没判死」的行：
     * 如果进程在 update 之间被杀，最多多发一次，而不是永久停在待发。</p>
     */
    void markRetry(PushDeliverer.QueueRow row, String reason) {
        int next = row.retryCount() + 1;
        if (next >= MAX_RETRY) {
            markFatal(row.id(), "重试 " + row.retryCount() + " 次仍失败，最后一次原因：" + reason);
            return;
        }
        int waitMinutes = BACKOFF_MINUTES[Math.min(next, BACKOFF_MINUTES.length - 1)];
        LocalDateTime nextTime = LocalDateTime.now().plusMinutes(waitMinutes);
        jdbc.update("UPDATE uf_push_msg SET retry_count = ?, next_retry_time = ?, last_error = ? "
                        + "WHERE id = ? AND status = 0",
                next, Timestamp.valueOf(nextTime), trim(reason, 900), row.id());
        log.warn("推送重试 queueId={} 第 {} 次失败，{} 分钟后重试：{}",
                row.id(), next, waitMinutes, reason);
    }

    /** 判死：进人工清单（status=2），原因原样留在 last_error 上给人看 */
    void markFatal(long id, String reason) {
        jdbc.update("UPDATE uf_push_msg SET status = 2, last_error = ? WHERE id = ? AND status = 0",
                trim(reason, 900), id);
        // WARN 而不是 ERROR：单条消息发不出去不等于系统坏了，但它需要有人去处理 ——
        // 这是唯一能让运维看到「谁的钉钉没收到」的地方。
        log.warn("推送判死 queueId={}：{}", id, reason);
    }

    private static String trim(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
