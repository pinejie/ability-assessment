package com.company.ability.idp.job;

import com.company.ability.idp.entity.IdpLog;
import com.company.ability.idp.entity.IdpPlan;
import com.company.ability.idp.mapper.IdpLogMapper;
import com.company.ability.idp.mapper.IdpPlanMapper;
import com.company.ability.service.AssessPushService;
import com.company.ability.service.PersonStatusPolicy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * IDP 定时任务（02 文档 §7：补偿扫描模式，单类多扫描段，全部幂等，重启自动补齐）。
 *
 * <p>与 {@code PushDispatchJob} 同款异常纪律：单个扫描段 try/catch，日志 ERROR，下轮重来。
 * IDP 只写 {@code uf_push_msg}，投递复用现有 PushDispatchJob（30 秒扫描）。</p>
 *
 * <p>各扫描段：</p>
 * <ul>
 *   <li><b>S1 复盘提醒</b>：执行中计划的当前区间（status=1，本人尚未提交）到提醒日
 *       （区间 25 日，可配置）→ 提醒本人 + 各责任人；幂等靠 plan.remind_period_no 记号。</li>
 *   <li><b>S2 复盘截止置逾期</b>：区间 review_deadline 已过且仍进行中（status=1）→
 *       置 3 已逾期 + 给本人催办一条；幂等由 1→3 的 WHERE 条件天然保证（置 3 后不再重扫）。</li>
 *   <li><b>S3 任务逾期判定</b>：批次任务 status=0 且 plan_due_date &lt; 今天 → 置 2 已逾期；
 *       WHERE 条件即幂等（§3.3 逾期扫描口径）。</li>
 *   <li><b>S4 周期到收口</b>：执行中计划末区间（MAX(period_end)）的复盘已提交
 *       （status=2）→ 计划置 4、end_type=1（兜底：正常路径复盘提交时已闭环）。</li>
 *   <li><b>S5 组织变动</b>：离职终止（T6：本人离职 → 计划 3→4 end_type=4）+
 *       调岗/上级离职/责任人离职挂告警（T7：只发提醒不流转）。
 *       判定数据源为泛微 HrmResource 现值 vs 计划快照列；每次判定结果均写 log 留痕。
 *       标记不落库——F9 看板的「调岗待处理」等按现值实时判定，推送只在状态首次变化时发
 *       （幂等靠 log 里同 action 同 plan 的计数）。</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class IdpScheduleJob {

    private final JdbcTemplate jdbc;
    private final IdpPlanMapper planMapper;
    private final IdpLogMapper logMapper;
    private final AssessPushService pushService;

    /** S1 提醒日：区间开始后第 N 日（Q3：默认 25，application.yml 可调） */
    @Value("${idp.remind-day:25}")
    private int remindDay;

    // ================================================================ 入口

    @Scheduled(initialDelay = 30_000L, fixedDelay = 60_000L)
    public void run() {
        safeScan("S1-复盘提醒", this::scanReviewRemind);
        safeScan("S2-复盘逾期", this::scanReviewOverdue);
        safeScan("S3-任务逾期", this::scanTaskOverdue);
        safeScan("S4-周期到收口", this::scanPeriodEnd);
        safeScan("S5-组织变动", this::scanOrgChanges);
    }

    private void safeScan(String name, Runnable scan) {
        try {
            scan.run();
        } catch (Exception e) {
            log.error("IDP 定时任务 {} 执行出错", name, e);
        }
    }

    // ================================================================ S1 复盘提醒

    void scanReviewRemind() {
        LocalDate today = LocalDate.now();
        // 执行中计划的当前区间：区间行 status=1（本人尚未提交）
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT p.id AS plan_id, p.resource_id, p.remind_period_no, p.plan_name,"
                        + " rp.id AS period_id, rp.period_no, rp.period_start, rp.period_end"
                        + " FROM uf_idp_plan p"
                        + " JOIN uf_idp_review_period rp ON rp.plan_id = p.id AND rp.status = 1"
                        + " WHERE p.status = 3 AND rp.period_start <= ?",
                today);
        for (Map<String, Object> row : rows) {
            try {
                remindOne(row, today);
            } catch (Exception e) {
                log.error("S1 提醒单计划失败 planId={}", row.get("plan_id"), e);
            }
        }
    }

    private void remindOne(Map<String, Object> row, LocalDate today) {
        long planId = ((Number) row.get("plan_id")).longValue();
        int periodNo = ((Number) row.get("period_no")).intValue();
        // 幂等：本区间已提醒过就不再发
        Number reminded = (Number) row.get("remind_period_no");
        if (reminded != null && reminded.intValue() >= periodNo) {
            return;
        }
        // 提醒日：区间开始后第 N 日（含当天才发；区间刚开始前 N-1 天不打扰）
        LocalDate periodStart = row.get("period_start") == null
                ? null : (java.sql.Date.valueOf(String.valueOf(row.get("period_start")))).toLocalDate();
        if (periodStart == null || today.isBefore(periodStart.plusDays(remindDay - 1L))) {
            return;
        }
        long resourceId = ((Number) row.get("resource_id")).longValue();
        String planName = String.valueOf(row.get("plan_name"));
        String periodEnd = String.valueOf(row.get("period_end"));
        String content = "「" + planName + "」区间 " + periodNo + " 的复盘请在 " + periodEnd
                + " 前完成填写。";

        // 本人 + 各责任人（去重）
        Set<Long> owners = ownerIdsOf(planId, ((Number) row.get("period_id")).longValue());
        pushService.writeSingle(resourceId, null, "IDP 复盘提醒", content, null,
                new AssessPushService.FillPaths("/idp/reviews/" + planId, "/m/idp/review/" + planId),
                AssessPushService.Hint.CLICK_AND_ENTRY);
        for (Long owner : owners) {
            try {
                pushService.writeSingle(owner, null, "IDP 复盘提醒",
                        "「" + planName + "」区间 " + periodNo + " 已开放复盘，请关注您负责任务的进展。",
                        null, new AssessPushService.FillPaths("/idp/responsible", "/m/idp/responsible"),
                        AssessPushService.Hint.CLICK_AND_ENTRY);
            } catch (Exception e) {
                log.error("S1 责任人提醒失败 planId={}, ownerId={}", planId, owner, e);
            }
        }

        // 幂等标记 + 留痕
        jdbc.update("UPDATE uf_idp_plan SET remind_period_no = ?, update_time = SYSDATETIME()"
                + " WHERE id = ?", periodNo, planId);
        writeLog(planId, "复盘提醒", null,
                "区间 " + periodNo + "（截止 " + periodEnd + "）复盘提醒已发送");
    }

    // ================================================================ S2 复盘逾期

    void scanReviewOverdue() {
        LocalDate today = LocalDate.now();
        // 截止已过且仍进行中 → 置 3；首次置 3 的计划给本人催办一条
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT rp.id, rp.plan_id, rp.period_no, rp.period_end, p.resource_id, p.plan_name"
                        + " FROM uf_idp_review_period rp"
                        + " JOIN uf_idp_plan p ON p.id = rp.plan_id"
                        + " WHERE rp.status = 1 AND rp.review_deadline < ?", today);
        for (Map<String, Object> row : rows) {
            long periodId = ((Number) row.get("id")).longValue();
            long planId = ((Number) row.get("plan_id")).longValue();
            try {
                int updated = jdbc.update(
                        "UPDATE uf_idp_review_period SET status = 3 WHERE id = ? AND status = 1",
                        periodId);
                if (updated == 0) {
                    continue; // 已被并发置 3（幂等）
                }
                pushService.writeSingle(((Number) row.get("resource_id")).longValue(), null,
                        "IDP 复盘催办",
                        "「" + row.get("plan_name") + "」区间 " + row.get("period_no")
                                + " 的复盘已过截止日（" + row.get("period_end")
                                + "），请尽快补填。",
                        null, new AssessPushService.FillPaths("/idp/reviews/" + planId,
                                "/m/idp/review/" + planId),
                        AssessPushService.Hint.CLICK_AND_ENTRY);
                writeLog(planId, "复盘逾期", null,
                        "区间 " + row.get("period_no") + " 复盘已过截止日，置已逾期并催办");
            } catch (Exception e) {
                log.error("S2 逾期单区间失败 periodId={}", periodId, e);
            }
        }
    }

    // ================================================================ S3 任务逾期

    void scanTaskOverdue() {
        LocalDate today = LocalDate.now();
        // §3.3：plan_due_date < 今天 AND status = 0 → 2 已逾期；WHERE 条件即幂等
        int updated = jdbc.update(
                "UPDATE uf_idp_task SET status = 2, status_time = SYSDATETIME()"
                        + " WHERE status = 0 AND plan_due_date < ?", today);
        if (updated > 0) {
            log.info("S3 任务逾期判定：{} 条置已逾期", updated);
        }
    }

    // ================================================================ S4 周期到收口

    void scanPeriodEnd() {
        LocalDate today = LocalDate.now();
        // 末区间 = MAX(period_end)（v0.2.2：跳选后周期截止日可能无区间）。
        // 末区间复盘已提交（status=2）但计划仍执行中 → 兜底收口（正常路径复盘提交时已闭环）
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT rp.plan_id, rp.period_no, rp.period_end"
                        + " FROM uf_idp_review_period rp"
                        + " JOIN uf_idp_plan p ON p.id = rp.plan_id"
                        + " WHERE p.status = 3"
                        + " AND rp.period_end = (SELECT MAX(rp2.period_end) FROM uf_idp_review_period rp2"
                        + "     WHERE rp2.plan_id = rp.plan_id)"
                        + " AND rp.status = 2"
                        + " AND rp.period_end <= ?", today);
        for (Map<String, Object> row : rows) {
            long planId = ((Number) row.get("plan_id")).longValue();
            try {
                int updated = jdbc.update(
                        "UPDATE uf_idp_plan SET status = 4, end_type = 1,"
                                + " finish_time = SYSDATETIME(), update_time = SYSDATETIME()"
                                + " WHERE id = ? AND status = 3", planId);
                if (updated > 0) {
                    writeLog(planId, "计划结束", null, "末区间验收完成，定时收口（周期到）");
                }
            } catch (Exception e) {
                log.error("S4 收口单计划失败 planId={}", planId, e);
            }
        }
    }

    // ================================================================ S5 组织变动

    void scanOrgChanges() {
        List<IdpPlan> plans = planMapper.selectList(null);
        for (IdpPlan plan : plans) {
            try {
                checkOrgChange(plan);
            } catch (Exception e) {
                log.error("S5 组织变动检查失败 planId={}", plan.getId(), e);
            }
        }
    }

    /** 单计划组织变动检查（§3.6：离职终止 T6 / 调岗·离职挂告警 T7，全部留痕） */
    private void checkOrgChange(IdpPlan plan) {
        Map<String, Object> person = jdbc.queryForList(
                "SELECT status, departmentid, jobtitle, subcompanyid1 FROM HrmResource WHERE id = ?",
                plan.getResourceId()).stream().findFirst().orElse(null);
        if (person == null) {
            return; // 泛微侧人员行被物理删（不太可能），不动计划
        }
        int status = ((Number) person.get("status")).intValue();

        // T6 离职终止：本人不在岗且计划未结束（0/1/2/3）→ 直接置 4 end_type=4（作废态不动）
        if (!PersonStatusPolicy.ACTIVE_STATUSES.contains(status)) {
            int updated = jdbc.update(
                    "UPDATE uf_idp_plan SET status = 4, end_type = 4,"
                            + " finish_time = SYSDATETIME(), update_time = SYSDATETIME()"
                            + " WHERE id = ? AND status IN (0, 1, 2, 3)", plan.getId());
            if (updated > 0) {
                writeLog(plan.getId(), "离职终止", null,
                        "培养对象已离职（泛微 status=" + status + "），计划自动终止并冻结归档");
                notifyHr(plan, "IDP 计划离职终止",
                        "「" + plan.getPlanName() + "」因培养对象已离职自动终止，请知悉。");
            }
            return; // 已离职不再做调岗判定（§3.6：仅在职期间的变化才告警）
        }

        // 在职：调岗判定（departmentid 与岗位字段任一变化即视为调岗；与发起时快照比对）
        if (plan.getStatus() != null && plan.getStatus() == 3) {
            Long nowDept = person.get("departmentid") == null
                    ? null : ((Number) person.get("departmentid")).longValue();
            Long nowPost = person.get("jobtitle") == null
                    ? null : ((Number) person.get("jobtitle")).longValue();
            boolean deptChanged = plan.getDepartmentId() != null && nowDept != null
                    && !plan.getDepartmentId().equals(nowDept);
            boolean postChanged = plan.getPostId() != null && nowPost != null
                    && !plan.getPostId().equals(nowPost);
            if (deptChanged || postChanged) {
                // 幂等：本次扫描发现的变化与上次留痕相同（同 plan 同 action 同 detail 前缀）就不再推
                String detail = "培养对象部门/岗位变化：快照 部门=" + plan.getDepartmentId()
                        + " 岗位=" + plan.getPostId()
                        + " → 现值 部门=" + nowDept + " 岗位=" + nowPost;
                if (alreadyLogged(plan.getId(), "调岗告警", detail)) {
                    return;
                }
                writeLog(plan.getId(), "调岗告警", null, detail);
                notifyHr(plan, "IDP 调岗待处理",
                        "「" + plan.getPlanName() + "」的培养对象已调岗，请拍板：继续（走调整流）或终止重发。");
            }
        }

        // T7 挂告警（不流转）：执行中计划的上级离职
        if (plan.getStatus() != null && plan.getStatus() == 3
                && plan.getLeaderResourceId() != null) {
            Integer leaderStatus = jdbc.queryForObject(
                    "SELECT status FROM HrmResource WHERE id = ?", Integer.class,
                    plan.getLeaderResourceId());
            if (leaderStatus != null
                    && !PersonStatusPolicy.ACTIVE_STATUSES.contains(leaderStatus)) {
                String detail = "直接上级已离职（resource_id=" + plan.getLeaderResourceId()
                        + "），计划待刷新上级";
                if (!alreadyLogged(plan.getId(), "上级离职待处理", detail)) {
                    writeLog(plan.getId(), "上级离职待处理", null, detail);
                    notifyHr(plan, "IDP 上级离职待处理",
                            "「" + plan.getPlanName() + "」的直接上级已离职，请点「刷新上级」改绑。");
                }
            }
        }
    }

    // ================================================================ 公共

    /** 计划在某区间的责任人集合（owner_ids 解析，跨区间去重） */
    private Set<Long> ownerIdsOf(long planId, long periodId) {
        Set<Long> owners = new HashSet<>();
        List<String> raws = jdbc.queryForList(
                "SELECT DISTINCT owner_ids FROM uf_idp_task WHERE plan_id = ? AND period_id = ?",
                String.class, planId, periodId);
        for (String raw : raws) {
            try {
                owners.addAll(com.company.ability.idp.service.impl.IdpOwnerIds.parse(raw));
            } catch (Exception e) {
                log.warn("owner_ids 解析失败 planId={}, 忽略: {}", planId, raw);
            }
        }
        return owners;
    }

    /**
     * 推送给本维度 HR（维度管理员名单 TYPE_RESOURCE；系统级管理员不在推送范围——
     * IDP 计划归属维度，超管按需在名单里）。
     */
    private void notifyHr(IdpPlan plan, String title, String content) {
        List<Long> admins = jdbc.queryForList(
                "SELECT auth_id FROM uf_assess_dimension_auth WHERE dimension_id = ? AND auth_type = 2",
                Long.class, plan.getDimensionId());
        for (Long adminId : admins) {
            try {
                pushService.writeSingle(adminId, null, title, content, null,
                        new AssessPushService.FillPaths("/idp/plans", "/m/idp/plans"),
                        AssessPushService.Hint.CLICK_AND_ENTRY);
            } catch (Exception e) {
                log.error("HR 通知失败 planId={}, adminId={}", plan.getId(), adminId, e);
            }
        }
    }

    /** log 里是否已有同 plan 同 action 同 detail 的记录（S5 幂等：变化未处理不重复推） */
    private boolean alreadyLogged(long planId, String action, String detail) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = ? AND action = ? AND detail = ?",
                Integer.class, planId, action, detail);
        return count != null && count > 0;
    }

    /**
     * 定时任务留痕：actorId 空（H2 的 ACTOR_ID NOT NULL 用 0 占位，SQL Server 侧 NULL 合法）。
     * dimension_id 必须显式赋值：定时任务线程没有请求维度上下文，租户拦截器不注入，
     * 裸插会撞 uf_idp_log.dimension_id NOT NULL（2026-12-10 链路实测踩中）。
     */
    private void writeLog(long planId, String action, Long actorId, String detail) {
        IdpLog logRow = new IdpLog();
        logRow.setDimensionId(planDimensionOf(planId));
        logRow.setPlanId(planId);
        logRow.setAction(action);
        logRow.setActorId(actorId == null ? 0L : actorId);
        logRow.setDetail(detail);
        logMapper.insert(logRow);
    }

    private Long planDimensionOf(long planId) {
        Long dim = jdbc.query(
                "SELECT dimension_id FROM uf_idp_plan WHERE id = ?",
                rs -> rs.next() ? rs.getLong(1) : null, planId);
        return dim != null && dim != 0 ? dim : null;
    }
}
