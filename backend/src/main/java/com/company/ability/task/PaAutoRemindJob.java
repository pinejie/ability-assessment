package com.company.ability.task;

import com.company.ability.service.AssessPushService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 年度自动催办定时任务（sql/88，2026-12-29）。
 *
 * <p>需求背景：催办原本只能 HR 在任务列表逐个手动点，任务一多就顾不过来。
 * 年度上加 {@code auto_remind} 开关（年度设置页），打开后本任务每天把该年度下
 * 所有未提交的评价人统一催一遍 —— HR 只管开开关，不用再盯人。</p>
 *
 * <h3>扫描口径</h3>
 * <ul>
 *   <li>只扫 {@code auto_remind = 1} 且「进行中」的年度 —— 年度关闭 = 数据定稿，
 *       与评价页「年度已关闭不能再提交」同一道闸，关闭后即使开关还开着也不催；</li>
 *   <li>任务取「进行中(0) + 已完成(2)」两种：进行中的催全部未提交者；
 *       已完成的待评人必然只剩自评（口径 #13：自评不阻断出分、收口后可补交），
 *       消息正文由 {@link AssessPushService#writeReminds} 按身份自动切补交语境；</li>
 *   <li>已撤回(4)/已取消(3)的任务跳过 —— 撤回任务的评价人行虽是待评态，
 *       但链接已作废，催了也进不去；</li>
 *   <li><b>24 小时防重</b>：{@code last_remind_time} 距今不足 24 小时的人不再催。
 *       手动催办与自动催共用这一列，两边叠加也不会一天轰炸同一人两次；</li>
 *   <li>催办轮次（remind_round）与计数（remind_count）沿用现有列，
 *       「已催 N 次」在详情页继续可见，自动催和手动催不区分。</li>
 * </ul>
 *
 * <p>与 {@code IdpScheduleJob} / {@code PushDispatchJob} 同款异常纪律：
 * 单个年度 try/catch，一个年度出错不影响其他年度，日志 ERROR，明天再来。</p>
 *
 * <p>维度上下文：本任务线程没有请求维度，也不需要 —— 推送路由
 * {@code route()} 按收件人分部现算维度，全部 SQL 都不带 dimension_id 条件
 * （MyBatis 拦截器只对 mapper 生效，这里走 JdbcTemplate 裸 SQL）。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaAutoRemindJob {

    private final JdbcTemplate jdbc;
    private final AssessPushService pushService;

    /** 防重窗口：距今不足 N 小时催过的人跳过（手动催与自动催共用 last_remind_time） */
    private static final int DEDUP_HOURS = 24;

    /** 每天一次。cron 放工作日早晨（09:05 避开整点高峰）；开关关着的年度扫描本身零成本 */
    @Scheduled(cron = "${assess.auto-remind-cron:0 5 9 * * *}")
    public void run() {
        List<Map<String, Object>> periods = jdbc.queryForList(
                "SELECT id, year, dimension_id FROM uf_assess_period WHERE auto_remind = 1 AND status = 0");
        if (periods.isEmpty()) {
            return;
        }
        log.info("自动催办开始：{} 个年度开着开关", periods.size());
        for (Map<String, Object> period : periods) {
            long periodId = ((Number) period.get("id")).longValue();
            try {
                remindPeriod(periodId, ((Number) period.get("year")).intValue());
            } catch (Exception e) {
                log.error("自动催办年度失败 periodId={}", periodId, e);
            }
        }
    }

    /** 单年度：找出所有有待评人的任务，逐任务催（跳过 24h 内催过的） */
    private void remindPeriod(long periodId, int year) {
        List<Map<String, Object>> tasks = jdbc.queryForList(
                "SELECT t.id AS task_id, s.post_name, h.lastname AS target_name" +
                " FROM uf_assess_task t" +
                " LEFT JOIN uf_pa_sheet s ON s.id = t.sheet_id" +
                " LEFT JOIN HrmResource h ON h.id = t.resource_id" +
                " WHERE t.period_id = ? AND t.status IN (0, 2)", periodId);

        int totalPushed = 0;
        int totalSkippedFresh = 0;
        for (Map<String, Object> task : tasks) {
            long taskId = ((Number) task.get("task_id")).longValue();
            try {
                int[] r = remindTask(taskId, year, String.valueOf(task.get("target_name")));
                totalPushed += r[0];
                totalSkippedFresh += r[1];
            } catch (Exception e) {
                log.error("自动催办单任务失败 taskId={}", taskId, e);
            }
        }
        if (totalPushed > 0 || totalSkippedFresh > 0) {
            log.info("自动催办完成 {} 年度 periodId={}：推送 {} 人，24h 内催过跳过 {} 人",
                    year, periodId, totalPushed, totalSkippedFresh);
        }
    }

    /**
     * 单任务催办。返回 [推送数, 防重跳过数]。
     * 待评人筛出后按 last_remind_time 防重，再走 {@link AssessPushService#writeReminds}
     * —— 与手动催办同一条消息写入链路（轮次、计数、跳过告警都在那里）。
     */
    private int[] remindTask(long taskId, int year, String targetName) {
        List<Map<String, Object>> pendingAll = pushService.pendingRaters(taskId, null);
        if (pendingAll.isEmpty()) {
            return new int[]{0, 0};
        }
        // 24h 内催过的不重发。一个人一天被任务催+自动催各来一次，等于骚扰。
        List<Long> freshIds = jdbc.queryForList(
                "SELECT rater_resource_id FROM uf_assess_task_rater" +
                " WHERE task_id = ? AND status = 0" +
                "   AND (last_remind_time IS NULL" +
                "        OR last_remind_time < DATEADD(HOUR, -" + DEDUP_HOURS + ", SYSDATETIME()))",
                Long.class, taskId);
        Set<Long> fresh = new java.util.HashSet<>(pendingAll.stream()
                .map(r -> ((Number) r.get("rater_resource_id")).longValue())
                .filter(freshIds::contains)
                .toList());
        int skippedFresh = pendingAll.size() - fresh.size();
        if (fresh.isEmpty()) {
            return new int[]{0, skippedFresh};
        }

        List<Map<String, Object>> toRemind = pendingAll.stream()
                .filter(r -> fresh.contains(((Number) r.get("rater_resource_id")).longValue()))
                .toList();
        int round = pushService.remindRound(taskId) + 1;
        AssessPushService.PushOutcome outcome = pushService.writeReminds(taskId, round,
                year, targetName, toRemind);

        // 只给真正推出去的人记一轮（与手动催办同一口径：算不出维度没推成的不计）
        Set<Long> pushedIds = outcome.skipped().stream()
                .map(AssessPushService.Skipped::receiverId)
                .collect(java.util.stream.Collectors.toSet());
        List<Long> counted = toRemind.stream()
                .map(r -> ((Number) r.get("rater_resource_id")).longValue())
                .filter(id -> !pushedIds.contains(id))
                .toList();
        if (!counted.isEmpty()) {
            String in = String.join(",", java.util.Collections.nCopies(counted.size(), "?"));
            Object[] args = new Object[counted.size() + 1];
            args[0] = taskId;
            for (int i = 0; i < counted.size(); i++) {
                args[i + 1] = counted.get(i);
            }
            jdbc.update("UPDATE uf_assess_task_rater SET remind_count = remind_count + 1, "
                    + "last_remind_time = SYSDATETIME() WHERE task_id = ? AND rater_resource_id IN (" + in + ")",
                    args);
        }
        return new int[]{outcome.written(), skippedFresh};
    }
}
