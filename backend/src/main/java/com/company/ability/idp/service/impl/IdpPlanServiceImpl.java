package com.company.ability.idp.service.impl;

import com.company.ability.context.DimensionContext;
import com.company.ability.dto.PageResult;
import com.company.ability.entity.PaSheet;
import com.company.ability.exception.BusinessException;
import com.company.ability.idp.entity.IdpGoal;
import com.company.ability.idp.entity.IdpLog;
import com.company.ability.idp.entity.IdpPlan;
import com.company.ability.idp.entity.IdpPlanItem;
import com.company.ability.idp.entity.IdpReviewPeriod;
import com.company.ability.idp.mapper.IdpDraftMapper;
import com.company.ability.idp.mapper.IdpGoalMapper;
import com.company.ability.idp.mapper.IdpLogMapper;
import com.company.ability.idp.mapper.IdpPlanItemMapper;
import com.company.ability.idp.mapper.IdpPlanMapper;
import com.company.ability.idp.mapper.IdpReviewPeriodMapper;
import com.company.ability.idp.service.IdpPlanService;
import com.company.ability.idp.service.dto.IdpFillDTO;
import com.company.ability.idp.service.dto.IdpPlanDTO;
import com.company.ability.idp.service.vo.IdpPlanVO;
import com.company.ability.idp.service.vo.IdpTodoVO;
import com.company.ability.security.LoginUser;
import com.company.ability.security.UserContext;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * IDP 计划主链路实现（接口 1/2/3/9/10）。
 *
 * <p>权限口径（§5.2，服务层逐接口校验）：HR 身份 = 系统管理员 ∪ 本维度维度管理员
 * （{@code uf_assess_dimension_auth.TYPE_RESOURCE}，合并后即维度权限唯一真相源）；
 * 培养对象限本维度（Q6：发起时按人员分部授权校验）；上级/本人可见性按主表列判定。</p>
 *
 * <p>留痕：所有写操作同事务写 {@code uf_idp_log}（T10 原则）。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IdpPlanServiceImpl implements IdpPlanService {

    static final int ERR_DUPLICATE = 40901;
    static final int ERR_STATE_ILLEGAL = 40902;
    static final int ERR_FORBIDDEN = 40903;
    static final int ERR_NOT_FOUND = 40904;
    static final int ERR_INTERVAL = 40905;

    /** uf_idp_plan.status */
    static final int ST_DRAFT_HR = 0;          // 待上级填写
    static final int ST_BOTH_FILLING = 1;      // 双方填写中
    static final int ST_MERGING = 2;           // 待合并
    static final int ST_EXECUTING = 3;         // 执行中
    static final int ST_FINISHED = 4;          // 已结束
    static final int ST_CANCELLED = 5;         // 已作废

    /** 复盘策略 */
    static final int STRATEGY_MONTH = 1;
    static final int STRATEGY_WEEK = 2;
    static final int STRATEGY_CUSTOM = 3;

    /** 责任人评价方式（sql/84）：1 每次复盘 / 2 复盘结束后评价 */
    static final int EVAL_MODE_PER_REVIEW = 1;
    static final int EVAL_MODE_AFTER_REVIEW = 2;

    private final IdpPlanMapper planMapper;
    private final IdpGoalMapper goalMapper;
    private final IdpPlanItemMapper planItemMapper;
    private final IdpReviewPeriodMapper periodMapper;
    private final IdpLogMapper logMapper;
    private final com.company.ability.idp.mapper.IdpEvalTriggerMapper evalTriggerMapper;
    private final IdpDraftMapper draftMapper;
    private final ObjectMapper objectMapper;
    private final IdpPeriodGenerator periodGenerator;
    private final JdbcTemplate jdbc;
    private final com.company.ability.service.AssessDimensionService dimensionService;
    private final com.company.ability.idp.mapper.IdpDetailMapper idpDetailMapper;
    private final com.company.ability.service.AdminService adminService;
    private final com.company.ability.service.AssessPushService pushService;

    // ================================================================ 接口 1：发起

    @Override
    @Transactional(rollbackFor = Exception.class)
    public IdpPlanVO.Detail create(IdpPlanDTO.CreateRequest req) {
        LoginUser user = requireLogin();
        requireHr(DimensionContext.getOrDefault());

        // 1. 培养对象：本维度人员（Q6），泛微在岗
        IdpPerson person = loadPerson(req.getResourceId());
        if (!isPersonInDimension(req.getResourceId(), person.subcompanyId)) {
            throw new BusinessException(ERR_FORBIDDEN,
                    "「" + person.name + "」不属于当前维度授权的人员范围，培养对象只能选本维度人员");
        }

        // 2. 直接上级：显式传入或按泛微 managerid 快照
        Long leaderId = req.getLeaderResourceId() != null ? req.getLeaderResourceId() : person.managerId;
        if (leaderId == null || leaderId <= 0) {
            throw new BusinessException(400, "「" + person.name + "」在泛微中未维护直接上级，请先在泛微补齐组织关系");
        }
        IdpPerson leader = loadPerson(leaderId);

        // 3. 周期起止
        LocalDate periodStart;
        LocalDate periodEnd;
        Integer periodYear = req.getPeriodYear();
        Integer periodNo = req.getPeriodNo();
        if (req.getPeriodType() == 1) {
            if (periodYear == null) {
                throw new BusinessException(400, "年度计划必须指定年度");
            }
            periodStart = LocalDate.of(periodYear, 1, 1);
            periodEnd = LocalDate.of(periodYear, 12, 31);
        } else if (req.getPeriodType() == 2) {
            if (periodYear == null || periodNo == null || periodNo < 1 || periodNo > 4) {
                throw new BusinessException(400, "季度计划必须指定年度与季度（1-4）");
            }
            periodStart = LocalDate.of(periodYear, (periodNo - 1) * 3 + 1, 1);
            periodEnd = periodStart.plusMonths(3).minusDays(1);
        } else if (req.getPeriodType() == 3) {
            if (req.getPeriodStart() == null || req.getPeriodEnd() == null) {
                throw new BusinessException(400, "自定义计划必须指定周期起止日期");
            }
            if (req.getPeriodStart().isAfter(req.getPeriodEnd())) {
                throw new BusinessException(400, "周期起始日期不能晚于截止日期");
            }
            periodStart = req.getPeriodStart();
            periodEnd = req.getPeriodEnd();
            periodYear = null;
            periodNo = null;
        } else {
            throw new BusinessException(400, "周期类型非法（1 年度 / 2 季度 / 3 自定义）");
        }

        // 4. 复盘区间生成（三种策略，允许跳选留空窗）
        List<IdpPeriodGenerator.Interval> intervals = generateIntervals(req, periodStart, periodEnd);

        // 4.5 责任人评价方式（sql/84）：1/2 之外直接拦
        if (req.getEvalMode() != null
                && req.getEvalMode() != EVAL_MODE_PER_REVIEW
                && req.getEvalMode() != EVAL_MODE_AFTER_REVIEW) {
            throw new BusinessException(400, "责任人评价方式非法（1 每次复盘 / 2 复盘结束后评价）");
        }

        // 5. 查重：同人同期重叠（§4.2 T1 唯一性）。
        //    回收站中的计划视为无效，不占名额（2026-12-16：deleted=0 才算有效计划）；
        //    已结束的计划不挡发起（历史计划允许同周期翻新，业务方 2026-12-16 定稿）
        Integer dup = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_plan"
                        + " WHERE resource_id = ? AND status IN (0,1,2,3) AND deleted = 0"
                        + " AND period_start <= ? AND period_end >= ?",
                Integer.class, req.getResourceId(), periodEnd, periodStart);
        if (dup != null && dup > 0) {
            throw new BusinessException(ERR_DUPLICATE,
                    "「" + person.name + "」在该时间段已有进行中的发展计划，同一人同期不能重叠");
        }

        // 6. 建计划（plan_name 三模板 Q7）
        IdpPlan plan = new IdpPlan();
        plan.setResourceId(req.getResourceId());
        plan.setLeaderResourceId(leaderId);
        plan.setDepartmentId(person.departmentId);
        plan.setDepartmentName(person.departmentName);
        plan.setPostId(person.postId);
        plan.setPostName(person.postName);
        plan.setPlanName(buildPlanName(req.getPeriodType(), periodYear, periodNo,
                periodStart, periodEnd, person.name));
        plan.setPeriodType(req.getPeriodType());
        plan.setPeriodYear(periodYear);
        plan.setPeriodNo(periodNo);
        plan.setPeriodStart(periodStart);
        plan.setPeriodEnd(periodEnd);
        plan.setReviewStrategy(req.getReviewStrategy());
        plan.setEvalMode(req.getEvalMode() != null ? req.getEvalMode() : EVAL_MODE_PER_REVIEW);
        plan.setStatus(ST_DRAFT_HR);
        plan.setTotalPeriodCount(intervals.size());
        plan.setDonePeriodCount(0);
        plan.setTotalProgress(BigDecimal.ZERO);
        plan.setCreateBy(user.resourceId());
        planMapper.insert(plan);

        // 7. 区间行
        for (IdpPeriodGenerator.Interval interval : intervals) {
            IdpReviewPeriod rp = new IdpReviewPeriod();
            rp.setPlanId(plan.getId());
            rp.setPeriodNo(interval.periodNo());
            rp.setPeriodStart(interval.start());
            rp.setPeriodEnd(interval.end());
            rp.setReviewDeadline(interval.deadline());
            rp.setStatus(0);
            periodMapper.insert(rp);
        }

        // 8. 留痕 + 推送上级
        writeLog(plan.getId(), "发起", user.resourceId(),
                "发起「" + plan.getPlanName() + "」，复盘策略=" + strategyName(req.getReviewStrategy())
                        + "，区间数=" + intervals.size()
                        + "，评价方式=" + (plan.getEvalMode() == EVAL_MODE_AFTER_REVIEW ? "复盘结束后" : "每次复盘")
                        + (req.getRemark() == null ? "" : "，说明=" + req.getRemark()));
        notifyLeader(plan, leaderId, person.name, req.getRemark());

        return detail(plan.getId());
    }

    private List<IdpPeriodGenerator.Interval> generateIntervals(
            IdpPlanDTO.CreateRequest req, LocalDate periodStart, LocalDate periodEnd) {
        try {
            if (req.getReviewStrategy() == STRATEGY_MONTH) {
                return periodGenerator.byMonth(periodStart, periodEnd, req.getMonthNos());
            }
            if (req.getReviewStrategy() == STRATEGY_WEEK) {
                return periodGenerator.byWeek(periodStart, periodEnd, req.getWeekNos());
            }
            if (req.getReviewStrategy() == STRATEGY_CUSTOM) {
                List<LocalDate[]> raw = req.getIntervals() == null ? List.of()
                        : req.getIntervals().stream()
                        .map(i -> new LocalDate[]{i.getStart(), i.getEnd()}).toList();
                return periodGenerator.custom(periodStart, periodEnd, raw);
            }
            throw new BusinessException(400, "复盘策略非法（1 按月 / 2 按周 / 3 自定义）");
        } catch (IdpPeriodGenerator.IntervalValidationException e) {
            throw new BusinessException(ERR_INTERVAL, e.getMessage());
        }
    }

    /** plan_name 三模板（Q7）：不带岗位名，系统生成，HR 无输入框 */
    static String buildPlanName(int periodType, Integer year, Integer no,
                                LocalDate start, LocalDate end, String name) {
        return switch (periodType) {
            case 1 -> year + name + "个人发展计划";
            case 2 -> year + "Q" + no + name + "个人发展计划";
            default -> fmtYM(start) + "-" + fmtYM(end) + name + "个人发展计划";
        };
    }

    private static String fmtYM(LocalDate d) {
        return d.getYear() + "." + String.format("%02d", d.getMonthValue());
    }

    private static String strategyName(int strategy) {
        return switch (strategy) {
            case STRATEGY_MONTH -> "按月";
            case STRATEGY_WEEK -> "按周";
            case STRATEGY_CUSTOM -> "自定义";
            default -> String.valueOf(strategy);
        };
    }

    /** 推送上级（复用测评推送通道；落地页在核心开发第二批补路由后接入） */
    private void notifyLeader(IdpPlan plan, Long leaderId, String targetName, String remark) {
        try {
            String content = "您的人才发展计划「" + targetName + " · " + plan.getPlanName()
                    + "」已发起，请填写第一部分（绩效目标与优先发展能力项）。"
                    + (remark == null ? "" : "发起说明：" + remark);
            pushService.writeSingle(leaderId, null, "IDP 计划待填写",
                    content, null,
                    new com.company.ability.service.AssessPushService.FillPaths(
                            "/idp/plans/" + plan.getId() + "/part1", "/m/idp/plan/" + plan.getId() + "/part1"),
                    com.company.ability.service.AssessPushService.Hint.CLICK_AND_ENTRY);
        } catch (Exception e) {
            // 推送失败不回滚发起（Q14 §8.6.4 同款口径）
            log.error("IDP 发起推送上级失败 planId={}", plan.getId(), e);
        }
    }

    // ================================================================ 接口 2：列表

    @Override
    public PageResult<IdpPlanVO.Row> list(IdpPlanDTO.ListQuery query) {
        LoginUser user = requireLogin();
        long dimensionId = DimensionContext.getOrDefault();

        String scope = query.getScope() == null ? "mine" : query.getScope();
        // trash 视图由 scope 推导（2026-12-16）：scope=trash 即回收站
        query.setTrash("trash".equals(scope));
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        switch (scope) {
            case "mine" -> {
                where.append(" AND p.resource_id = ?");
                args.add(user.resourceId());
            }
            case "subordinate" -> {
                where.append(" AND p.leader_resource_id = ?");
                args.add(user.resourceId());
            }
            case "all" -> {
                requireHr(dimensionId);
            }
            case "trash" -> {
                // 回收站（2026-12-16）：仅 HR，只看软删计划
                requireHr(dimensionId);
                where.append(" AND p.deleted = 1");
            }
            default -> throw new BusinessException(400, "scope 非法（mine / subordinate / all / trash）");
        }
        // 回收站之外的一切读法都排除已删计划；回收站只看已删
        where.append(Boolean.TRUE.equals(query.getTrash())
                ? " AND p.deleted = 1" : " AND p.deleted = 0");
        // 维度隔离（2026-12-17 修）：手写 SQL 不走租户拦截器，必须显式按当前维度过滤——
        // 否则管理员切到别的维度仍能看到原维度的计划（mapper 查询有隔离，仅列表漏）。
        // 2026-12-19 改：个人链路（mine 我的计划 / subordinate 下属的计划）只跟人有关，
        // 不再按当前维度过滤（浏览器存着别的维度也能看到自己的计划）；HR 管理视图
        // （all / trash）维持按当前维度隔离。
        if ("all".equals(scope) || "trash".equals(scope)) {
            where.append(" AND p.dimension_id = ?");
            args.add(dimensionId);
        }
        if (query.getStatus() != null) {
            where.append(" AND p.status = ?");
            args.add(query.getStatus());
        }
        if (query.getPeriodYear() != null) {
            where.append(" AND p.period_year = ?");
            args.add(query.getPeriodYear());
        }
        // 培养对象姓名模糊过滤（2026-12-19 移动端人才发展列表加）：计划表只有人 ID 快照，
        // 姓名在 HrmResource，EXISTS 连表；LIKE 通配符是用户输入原样拼进参数值（非 SQL 串拼接），安全
        if (query.getResourceName() != null && !query.getResourceName().isBlank()) {
            where.append(" AND EXISTS (SELECT 1 FROM HrmResource hr"
                    + " WHERE hr.id = p.resource_id AND hr.lastname LIKE ?)");
            args.add("%" + query.getResourceName().trim() + "%");
        }
        // 按培养对象 ID 精确过滤（2026-12-19 PC 筛选改选人组件，同发起计划培养对象）
        if (query.getResourceId() != null) {
            where.append(" AND p.resource_id = ?");
            args.add(query.getResourceId());
        }
        if (query.getDepartmentId() != null) {
            where.append(" AND p.department_id = ?");
            args.add(query.getDepartmentId());
        }

        int pageNum = query.getPageNum() == null ? 1 : Math.max(1, query.getPageNum());
        int pageSize = query.getPageSize() == null ? 10 : Math.min(100, Math.max(1, query.getPageSize()));

        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM uf_idp_plan p" + where,
                Long.class, args.toArray());

        // WHERE 参数在前，OFFSET/FETCH 两个分页参数追加在后
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add((long) (pageNum - 1) * pageSize);
        pageArgs.add((long) pageSize);
        // 排序（2026-12-23 用户定）：先按年度倒序（自定义周期无 period_year 时取周期起始年），
        // 再按培养对象姓名（拼音库 collation 升序），最后 id 兜底保证分页稳定
        List<IdpPlan> rows = jdbc.query(
                "SELECT p.* FROM uf_idp_plan p LEFT JOIN HrmResource hrm ON hrm.id = p.resource_id"
                        + where
                        + " ORDER BY COALESCE(p.period_year, YEAR(p.period_start)) DESC,"
                        + " hrm.lastname ASC, p.id DESC"
                        + " OFFSET ? ROWS FETCH NEXT ? ROWS ONLY",
                (rs, i) -> {
                    IdpPlan plan = new IdpPlan();
                    plan.setId(rs.getLong("id"));
                    plan.setPlanName(rs.getString("plan_name"));
                    plan.setResourceId(rs.getLong("resource_id"));
                    plan.setLeaderResourceId(rs.getLong("leader_resource_id"));
                    plan.setDepartmentName(rs.getString("department_name"));
                    plan.setPostName(rs.getString("post_name"));
                    plan.setPeriodType(rs.getInt("period_type"));
                    plan.setPeriodYear(rs.getObject("period_year") == null ? null : rs.getInt("period_year"));
                    plan.setPeriodNo(rs.getObject("period_no") == null ? null : rs.getInt("period_no"));
                    plan.setPeriodStart(rs.getObject("period_start", LocalDate.class));
                    plan.setPeriodEnd(rs.getObject("period_end", LocalDate.class));
                    plan.setReviewStrategy(rs.getInt("review_strategy"));
                    plan.setStatus(rs.getInt("status"));
                    plan.setTotalPeriodCount(rs.getInt("total_period_count"));
                    plan.setDonePeriodCount(rs.getInt("done_period_count"));
                    plan.setTotalProgress(rs.getBigDecimal("total_progress"));
                    plan.setEndType(rs.getObject("end_type") == null ? null : rs.getInt("end_type"));
                    plan.setCreateTime(rs.getObject("create_time", java.time.LocalDateTime.class));
                    return plan;
                }, pageArgs.toArray());

        // currentPeriodId → 区间截止日；姓名批量补
        List<IdpPlanVO.Row> voList = rows.stream().map(p -> {
            IdpPlanVO.Row row = new IdpPlanVO.Row();
            row.setId(p.getId());
            row.setPlanName(p.getPlanName());
            row.setResourceId(p.getResourceId());
            row.setLeaderResourceId(p.getLeaderResourceId());
            row.setDepartmentName(p.getDepartmentName());
            row.setPostName(p.getPostName());
            row.setPeriodType(p.getPeriodType());
            row.setPeriodYear(p.getPeriodYear());
            row.setPeriodNo(p.getPeriodNo());
            row.setPeriodStart(p.getPeriodStart());
            row.setPeriodEnd(p.getPeriodEnd());
            row.setReviewStrategy(p.getReviewStrategy());
            row.setStatus(p.getStatus());
            row.setTotalPeriodCount(p.getTotalPeriodCount());
            row.setDonePeriodCount(p.getDonePeriodCount());
            row.setTotalProgress(p.getTotalProgress());
            row.setEndType(p.getEndType());
            row.setCreateTime(p.getCreateTime());
            return row;
        }).collect(Collectors.toList());

        fillNames(voList);
        fillCurrentPeriodEnd(voList);

        PageResult<IdpPlanVO.Row> page = new PageResult<>(voList, total == null ? 0 : total, pageNum, pageSize);
        return page;
    }

    private void fillNames(List<IdpPlanVO.Row> rows) {
        List<Long> ids = new ArrayList<>();
        for (IdpPlanVO.Row r : rows) {
            ids.add(r.getResourceId());
            ids.add(r.getLeaderResourceId());
        }
        Map<Long, String> names = namesOf(ids);
        for (IdpPlanVO.Row r : rows) {
            r.setResourceName(names.get(r.getResourceId()));
            r.setLeaderName(names.get(r.getLeaderResourceId()));
        }
    }

    /**
     * 列表行的 currentPeriodEnd = 当前复盘节点的区间截止日。
     * 当前节点由「日期+状态」实时算（两态模型，sql/82），与复盘视图 {@code currentPeriodOf} 同一算法：
     * 只有执行中的计划有当前节点；全部已复盘 → 无（currentPeriodEnd 为 null）。
     */
    private void fillCurrentPeriodEnd(List<IdpPlanVO.Row> rows) {
        List<Long> planIds = rows.stream()
                .filter(r -> r.getCurrentPeriodEnd() == null)
                .map(IdpPlanVO.Row::getId).toList();
        if (planIds.isEmpty()) {
            return;
        }
        String in = planIds.stream().map(String::valueOf).collect(Collectors.joining(","));
        LocalDate today = LocalDate.now();

        // 一次取齐：计划状态 + 区间（两态），按 plan 分组后逐个算当前节点
        Map<Long, Integer> planStatus = new HashMap<>();
        jdbc.query("SELECT id, status FROM uf_idp_plan WHERE id IN (" + in + ")", rs -> {
            planStatus.put(rs.getLong("id"), rs.getInt("status"));
        });
        Map<Long, List<IdpReviewPeriod>> periodsByPlan = new HashMap<>();
        org.springframework.jdbc.core.BeanPropertyRowMapper<IdpReviewPeriod> periodRowMapper =
                new org.springframework.jdbc.core.BeanPropertyRowMapper<>(IdpReviewPeriod.class);
        jdbc.query("SELECT * FROM uf_idp_review_period WHERE plan_id IN (" + in + ") ORDER BY plan_id, period_no",
                (rs, i) -> {
                    IdpReviewPeriod rp = periodRowMapper.mapRow(rs, i);
                    periodsByPlan.computeIfAbsent(rs.getLong("plan_id"), k -> new ArrayList<>()).add(rp);
                    return rp;
                });

        for (IdpPlanVO.Row r : rows) {
            Integer status = planStatus.get(r.getId());
            List<IdpReviewPeriod> periods = periodsByPlan.getOrDefault(r.getId(), List.of());
            Long currentId = currentPeriodIdOf(status, periods, today);
            if (currentId == null) {
                continue;
            }
            periods.stream().filter(p -> p.getId().equals(currentId)).findFirst()
                    .ifPresent(p -> r.setCurrentPeriodEnd(p.getPeriodEnd()));
        }
    }

    /** Map 行 → IdpReviewPeriod（只取 currentPeriodIdOf 用到的字段） */
    private List<IdpReviewPeriod> mapPeriods(List<Map<String, Object>> rows) {
        List<IdpReviewPeriod> list = new ArrayList<>(rows.size());
        for (Map<String, Object> r : rows) {
            IdpReviewPeriod rp = new IdpReviewPeriod();
            rp.setId(((Number) r.get("id")).longValue());
            rp.setPeriodNo(((Number) r.get("period_no")).intValue());
            rp.setPeriodStart(asLocalDate(r.get("period_start")));
            rp.setPeriodEnd(asLocalDate(r.get("period_end")));
            rp.setReviewDeadline(asLocalDate(r.get("review_deadline")));
            Object st = r.get("status");
            if (st instanceof Number n) {
                rp.setStatus(n.intValue());
            }
            list.add(rp);
        }
        return list;
    }

    /**
     * 逾期标记（详情/列表侧）：库里有值直接用；未提交的拿今天 vs 截止实时算 0/1。
     * 已复盘但 overdue 为空（sql/82 前的存量）走提交时间兜底，与复盘接口同口径——
     * 本查询每计划至多几条区间，逐条查提交时间可接受。
     */
    private Integer periodOverdue(IdpReviewPeriod rp, LocalDate today) {
        if (rp.getOverdue() != null) {
            return rp.getOverdue();
        }
        if (rp.getStatus() != null && rp.getStatus() == 1 && rp.getReviewDeadline() != null) {
            LocalDateTime submitTime = jdbc.query(
                    "SELECT MIN(submit_time) FROM uf_idp_review WHERE period_id = ? AND reviewer_role = 1",
                    rs -> rs.next() ? rs.getObject(1, LocalDateTime.class) : null,
                    rp.getId());
            if (submitTime != null) {
                return submitTime.toLocalDate().isAfter(rp.getReviewDeadline()) ? 1 : 0;
            }
        }
        return rp.getReviewDeadline() != null && today.isAfter(rp.getReviewDeadline()) ? 1 : 0;
    }

    /** 与 IdpReviewServiceImpl.currentPeriodOf 同一算法的静态版（批量列表用；入参已展开） */
    private static Long currentPeriodIdOf(Integer planStatus, List<IdpReviewPeriod> periods, LocalDate today) {
        if (planStatus == null || planStatus != ST_EXECUTING) {
            return null;
        }
        IdpReviewPeriod hit = null;
        for (IdpReviewPeriod rp : periods) {
            if (!today.isBefore(rp.getPeriodStart()) && !today.isAfter(rp.getPeriodEnd())) {
                hit = rp;
                break;
            }
        }
        if (hit != null) {
            if (hit.getStatus() != null && hit.getStatus() == 0) {
                return hit.getId();
            }
            for (IdpReviewPeriod rp : periods) {
                if (rp.getPeriodNo() > hit.getPeriodNo() && rp.getStatus() != null && rp.getStatus() == 0) {
                    return rp.getId();
                }
            }
            return null;
        }
        for (IdpReviewPeriod rp : periods) {
            if (rp.getStatus() != null && rp.getStatus() == 0) {
                return rp.getId();
            }
        }
        return null;
    }

    private Map<Long, String> namesOf(List<Long> ids) {
        List<Long> distinct = ids.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        String in = distinct.stream().map(String::valueOf).collect(Collectors.joining(","));
        return jdbc.queryForList("SELECT id, lastname FROM HrmResource WHERE id IN (" + in + ")")
                .stream().collect(Collectors.toMap(
                        m -> ((Number) m.get("id")).longValue(),
                        m -> (String) m.get("lastname"), (a, b) -> a));
    }

    // ================================================================ 接口 3：详情

    @Override
    public IdpPlanVO.Detail detail(Long planId) {
        LoginUser user = requireLogin();
        IdpPlan plan = requirePlan(planId);
        requireReadable(plan, user);

        IdpPlanVO.Detail d = new IdpPlanVO.Detail();
        d.setId(plan.getId());
        d.setPlanName(plan.getPlanName());
        d.setDimensionId(plan.getDimensionId());
        d.setResourceId(plan.getResourceId());
        d.setLeaderResourceId(plan.getLeaderResourceId());
        d.setDepartmentId(plan.getDepartmentId());
        d.setDepartmentName(plan.getDepartmentName());
        d.setPostId(plan.getPostId());
        d.setPostName(plan.getPostName());
        d.setPeriodType(plan.getPeriodType());
        d.setPeriodYear(plan.getPeriodYear());
        d.setPeriodNo(plan.getPeriodNo());
        d.setPeriodStart(plan.getPeriodStart());
        d.setPeriodEnd(plan.getPeriodEnd());
        d.setReviewStrategy(plan.getReviewStrategy());
        d.setStatus(plan.getStatus());
        d.setTotalPeriodCount(plan.getTotalPeriodCount());
        d.setDonePeriodCount(plan.getDonePeriodCount());
        d.setTotalProgress(plan.getTotalProgress());
        d.setEndType(plan.getEndType());
        d.setEndReason(plan.getEndReason());
        d.setMergedTime(plan.getMergedTime());
        d.setFinishTime(plan.getFinishTime());
        d.setCreateTime(plan.getCreateTime());

        Map<Long, String> names = namesOf(List.of(plan.getResourceId(), plan.getLeaderResourceId(),
                plan.getCreateBy()));
        d.setResourceName(names.get(plan.getResourceId()));
        d.setLeaderName(names.get(plan.getLeaderResourceId()));
        d.setCreateByName(names.get(plan.getCreateBy()));

        d.setGoals(goalMapper.selectList(new LambdaQueryWrapper<IdpGoal>()
                        .eq(IdpGoal::getPlanId, planId).orderByAsc(IdpGoal::getSort))
                .stream().map(g -> {
                    IdpPlanVO.GoalRow row = new IdpPlanVO.GoalRow();
                    row.setSort(g.getSort());
                    row.setContent(g.getContent());
                    return row;
                }).toList());

        d.setPlanItems(planItemMapper.selectList(new LambdaQueryWrapper<IdpPlanItem>()
                        .eq(IdpPlanItem::getPlanId, planId).orderByAsc(IdpPlanItem::getSort))
                .stream().map(i -> {
                    IdpPlanVO.PlanItemRow row = new IdpPlanVO.PlanItemRow();
                    row.setId(i.getId());
                    row.setSort(i.getSort());
                    row.setItemId(i.getItemId());
                    row.setItemName(i.getItemName());
                    row.setItemSource(i.getItemSource());
                    row.setCurrentLevelName(i.getCurrentLevelName());
                    row.setTargetLevelName(i.getTargetLevelName());
                    return row;
                }).toList());

        // 明细档案：合并后（状态 3/4）才有
        if (plan.getStatus() >= ST_EXECUTING && plan.getStatus() != ST_CANCELLED) {
            d.setDetails(loadDetails(planId));
        }

        // 双方草稿快照：状态 ≥1（双方填写中起）才有；合并不删行，历史可回放
        if (plan.getStatus() >= ST_BOTH_FILLING && plan.getStatus() != ST_CANCELLED) {
            d.setDrafts(loadDrafts(planId, plan));
        }

        d.setLogs(logMapper.selectList(new LambdaQueryWrapper<IdpLog>()
                        .eq(IdpLog::getPlanId, planId).orderByDesc(IdpLog::getCreateTime).orderByDesc(IdpLog::getId))
                .stream().map(l -> {
                    IdpPlanVO.LogRow row = new IdpPlanVO.LogRow();
                    row.setId(l.getId());
                    row.setAction(l.getAction());
                    row.setActorId(l.getActorId());
                    row.setActorName(namesOf(List.of(l.getActorId())).get(l.getActorId()));
                    row.setDetail(l.getDetail());
                    row.setCreateTime(l.getCreateTime());
                    return row;
                }).toList());

        // 区间列表（发起时已生成）+ 当前节点/逾期标记（与复盘接口同一算法，前端执行跟踪小点用）
        List<IdpReviewPeriod> periods = periodMapper.selectList(new LambdaQueryWrapper<IdpReviewPeriod>()
                .eq(IdpReviewPeriod::getPlanId, planId).orderByAsc(IdpReviewPeriod::getPeriodNo));
        LocalDate today = LocalDate.now();
        Long currentPeriodId = currentPeriodIdOf(plan.getStatus(), periods, today);
        d.setPeriods(periods.stream().map(rp -> {
            IdpPlanVO.PeriodRow row = new IdpPlanVO.PeriodRow();
            row.setId(rp.getId());
            row.setPeriodNo(rp.getPeriodNo());
            row.setPeriodStart(rp.getPeriodStart());
            row.setPeriodEnd(rp.getPeriodEnd());
            row.setReviewDeadline(rp.getReviewDeadline());
            row.setStatus(rp.getStatus());
            row.setOverdue(periodOverdue(rp, today));
            row.setIsCurrent(rp.getId().equals(currentPeriodId));
            return row;
        }).toList());

        // 执行后补批次任务统计（区间行 → 批次完成情况）
        if (plan.getStatus() >= ST_EXECUTING && plan.getStatus() != ST_CANCELLED) {
            String planIdStr = String.valueOf(planId);
            Map<Long, int[]> stats = new HashMap<>();
            jdbc.query("SELECT period_id, COUNT(*) AS total,"
                            + " SUM(CASE WHEN status IN (1,3) THEN 1 ELSE 0 END) AS done"
                            + " FROM uf_idp_task WHERE plan_id = " + planIdStr + " GROUP BY period_id", rs -> {
                        stats.put(rs.getLong("period_id"), new int[]{
                                rs.getInt("total"), rs.getInt("done")});
                    });
            for (IdpPlanVO.PeriodRow row : d.getPeriods()) {
                int[] s = stats.get(row.getId());
                if (s != null) {
                    row.setTaskTotal(s[0]);
                    row.setTaskDone(s[1]);
                }
            }
        }

        d.setRemark(lastRemark(planId));
        return d;
    }

    /** 时间线里的最新一条「发起」留痕，取出 remark 给详情回显 */
    private String lastRemark(Long planId) {
        List<IdpLog> logs = logMapper.selectList(new LambdaQueryWrapper<IdpLog>()
                .eq(IdpLog::getPlanId, planId).eq(IdpLog::getAction, "发起")
                .orderByDesc(IdpLog::getId));
        return logs.isEmpty() ? null : logs.get(0).getDetail();
    }

    /** 从「发起」留痕里截回发起说明：detail 尾部「说明=xxx」，没有则 null */
    private String remarkFromLog(Long planId) {
        List<IdpLog> logs = logMapper.selectList(new LambdaQueryWrapper<IdpLog>()
                .eq(IdpLog::getPlanId, planId).eq(IdpLog::getAction, "发起")
                .orderByDesc(IdpLog::getId));
        if (logs.isEmpty()) {
            return null;
        }
        String detail = logs.get(0).getDetail();
        if (detail == null) {
            return null;
        }
        int idx = detail.indexOf("说明=");
        return idx < 0 ? null : detail.substring(idx + "说明=".length());
    }

    private List<IdpPlanVO.DetailRow> loadDetails(Long planId) {
        // 本批只用 BaseMapper，明细行转 VO（含责任人姓名解析）
        List<com.company.ability.idp.entity.IdpDetail> details =
                detailRows(planId);
        // 展示状态取批次任务侧的真实状态（2026-12-21）：明细表 status 合并时落 0 后从不再更新，
        // 复盘标完成的状态只在 uf_idp_task 上。同明细多副本取 id 最大（与归档总览/提前完成同口径）
        Map<Long, Integer> taskStatusByDetail = new HashMap<>();
        Map<Long, LocalDate> taskFinishByDetail = new HashMap<>();
        jdbc.query("SELECT detail_id, status, finish_date FROM uf_idp_task WHERE plan_id = ? ORDER BY id",
                rs -> {
                    long detailId = rs.getLong("detail_id");
                    int st = rs.getInt("status");
                    taskStatusByDetail.put(detailId, st); // 按 id 升序覆盖 → 留最大 id 的状态
                    taskFinishByDetail.put(detailId, asLocalDate(rs.getObject("finish_date")));
                }, planId);
        Map<Long, String> nameCache = new HashMap<>();
        List<IdpPlanVO.DetailRow> rows = new ArrayList<>(details.size());
        for (com.company.ability.idp.entity.IdpDetail det : details) {
            IdpPlanVO.DetailRow row = new IdpPlanVO.DetailRow();
            row.setId(det.getId());
            row.setItemId(det.getItemId());
            row.setItemName(det.getItemName());
            row.setTargetLevelName(det.getTargetLevelName());
            row.setCategory(det.getCategory());
            row.setContent(det.getContent());
            row.setMeasure(det.getMeasure());
            row.setDueDate(det.getDueDate());
            row.setOwnerIds(det.getOwnerIds());
            row.setBarriers(det.getBarriers());
            row.setSupportNeeded(det.getSupportNeeded());
            row.setAchieveWay(det.getAchieveWay());
            row.setReviewNode(det.getReviewNode());
            Integer taskStatus = taskStatusByDetail.get(det.getId());
            row.setStatus(taskStatus != null ? taskStatus : det.getStatus());
            row.setFinishDate(taskFinishByDetail.get(det.getId()));
            row.setAdopted(det.getAdopted() == null ? 1 : det.getAdopted());
            row.setSort(det.getSort());
            List<IdpPlanVO.OwnerRef> owners = new ArrayList<>();
            for (Long rid : IdpOwnerIds.parse(detailMapper(), det.getOwnerIds())) {
                String name = nameCache.computeIfAbsent(rid, id ->
                        namesOf(List.of(id)).get(id));
                IdpPlanVO.OwnerRef ref = new IdpPlanVO.OwnerRef();
                ref.setResourceId(rid);
                ref.setName(name);
                owners.add(ref);
            }
            row.setOwners(owners);
            rows.add(row);
        }
        return rows;
    }

    private List<com.company.ability.idp.entity.IdpDetail> detailRows(Long planId) {
        return detailMapper().selectList(new LambdaQueryWrapper<com.company.ability.idp.entity.IdpDetail>()
                .eq(com.company.ability.idp.entity.IdpDetail::getPlanId, planId)
                .orderByAsc(com.company.ability.idp.entity.IdpDetail::getSort)
                .orderByAsc(com.company.ability.idp.entity.IdpDetail::getId));
    }

    private com.company.ability.idp.mapper.IdpDetailMapper detailMapper() {
        return idpDetailMapper;
    }

    /**
     * 双方草稿快照（进度监控「双方填写」节点用）：uf_idp_draft 按 author_role 各取
     * 最新一份（合并/驳回不删行，历史可回放；UNIQUE(plan_id, author_role) 重复提交
     * 是覆盖更新，最多两行）。明细行转 VO 复用 loadDetails 的责任人姓名解析。
     */
    private List<IdpPlanVO.DraftSnapshot> loadDrafts(Long planId, IdpPlan plan) {
        List<com.company.ability.idp.entity.IdpDraft> drafts = draftMapper.selectList(
                new LambdaQueryWrapper<com.company.ability.idp.entity.IdpDraft>()
                        .eq(com.company.ability.idp.entity.IdpDraft::getPlanId, planId)
                        .orderByAsc(com.company.ability.idp.entity.IdpDraft::getAuthorRole));
        if (drafts.isEmpty()) {
            return List.of();
        }
        Map<Long, String> names = namesOf(drafts.stream()
                .map(com.company.ability.idp.entity.IdpDraft::getAuthorResourceId).toList());
        List<IdpPlanVO.DraftSnapshot> rows = new ArrayList<>(drafts.size());
        for (com.company.ability.idp.entity.IdpDraft draft : drafts) {
            IdpPlanVO.DraftSnapshot row = new IdpPlanVO.DraftSnapshot();
            row.setAuthorRole(draft.getAuthorRole());
            row.setAuthorResourceId(draft.getAuthorResourceId());
            row.setAuthorName(names.getOrDefault(draft.getAuthorResourceId(), ""));
            row.setSubmitTime(draft.getSubmitTime());
            row.setItems(draftItemRows(draft.getDetailJson()));
            rows.add(row);
        }
        return rows;
    }

    /** detail_json ⇄ 明细行（草稿快照 JSON 里带 ownerIds 字符串，读侧解析成姓名引用） */
    private List<IdpPlanVO.DetailRow> draftItemRows(String json) {
        List<IdpFillDTO.DraftItem> items;
        try {
            items = objectMapper.readValue(json,
                    objectMapper.getTypeFactory().constructCollectionType(List.class, IdpFillDTO.DraftItem.class));
        } catch (Exception e) {
            log.error("草稿快照反序列化失败，按空处理：{}", e.getMessage());
            return List.of();
        }
        Map<Long, String> nameCache = new HashMap<>();
        List<IdpPlanVO.DetailRow> rows = new ArrayList<>(items.size());
        for (IdpFillDTO.DraftItem item : items) {
            IdpPlanVO.DetailRow row = new IdpPlanVO.DetailRow();
            row.setItemId(item.getItemId());
            row.setItemName(item.getItemName());
            row.setTargetLevelName(item.getTargetLevelName());
            row.setCategory(item.getCategory());
            row.setContent(item.getContent());
            row.setMeasure(item.getMeasure());
            row.setDueDate(item.getDueDate());
            row.setBarriers(item.getBarriers());
            row.setSupportNeeded(item.getSupportNeeded());
            row.setAchieveWay(item.getAchieveWay());
            row.setReviewNode(item.getReviewNode());
            String ownerIds;
            try {
                ownerIds = IdpOwnerIds.format(item.getOwnerIds());
            } catch (IdpOwnerIds.OwnerIdsFormatException e) {
                // 历史快照脏数据按原样透出，不再拦（读侧宽容）
                ownerIds = "[]";
            }
            row.setOwnerIds(ownerIds);
            List<IdpPlanVO.OwnerRef> owners = new ArrayList<>();
            for (Long rid : IdpOwnerIds.parse(ownerIds)) {
                String name = nameCache.computeIfAbsent(rid, id ->
                        namesOf(List.of(id)).get(id));
                IdpPlanVO.OwnerRef ref = new IdpPlanVO.OwnerRef();
                ref.setResourceId(rid);
                ref.setName(name);
                owners.add(ref);
            }
            row.setOwners(owners);
            rows.add(row);
        }
        return rows;
    }

    // ================================================================ 接口 9/10

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void finish(Long planId, IdpPlanDTO.FinishRequest req) {
        LoginUser user = requireLogin();
        requireHr(DimensionContext.getOrDefault());
        // 状态判断不看 selectById：同一事务里 MyBatis 一级缓存会回放旧快照
        // （AssessDimensionServiceImpl.isDimensionAdmin 注释里踩过同一个坑），
        // 这里用 JdbcTemplate 现查 + 条件更新双保险。
        Integer status = jdbc.queryForObject(
                "SELECT status FROM uf_idp_plan WHERE id = ?", Integer.class, planId);
        if (status == null) {
            throw new BusinessException(ERR_NOT_FOUND, "计划不存在");
        }
        if (status != ST_EXECUTING) {
            throw new BusinessException(ERR_STATE_ILLEGAL, "只有执行中的计划可以手动提前结束");
        }
        // F11：只改状态，不重算进度（进度停在实际值）
        int updated = jdbc.update(
                "UPDATE uf_idp_plan SET status = 4, end_type = 3, end_reason = ?,"
                        + " finish_time = SYSDATETIME(), update_time = SYSDATETIME()"
                        + " WHERE id = ? AND status = 3", req.getReason(), planId);
        if (updated == 0) {
            throw new BusinessException(ERR_STATE_ILLEGAL, "计划状态已变化，请刷新后重试");
        }
        writeLog(planId, "手动提前结束", user.resourceId(), req.getReason());
        // 模式 2「复盘结束后评价」：手动强制结束也开一轮评价批次（2026-12-17 用户定稿）
        IdpPlan plan = planMapper.selectById(planId);
        if (plan != null && plan.getEvalMode() != null
                && plan.getEvalMode() == EVAL_MODE_AFTER_REVIEW) {
            triggerEvalOnFinish(plan);
        }
    }

    /**
     * 模式 2 手动结束的收尾：开一轮评价批次（period_id=末区间）+ 推送责任人。
     * 撞唯一索引按已开处理（重复强制结束同一计划不会重复开批次）。
     */
    private void triggerEvalOnFinish(IdpPlan plan) {
        Long lastPeriodId = jdbc.query(
                "SELECT TOP 1 id FROM uf_idp_review_period WHERE plan_id = ?"
                        + " ORDER BY period_no DESC",
                rs -> rs.next() ? rs.getLong(1) : null, plan.getId());
        if (lastPeriodId == null) {
            return;
        }
        com.company.ability.idp.entity.IdpEvalTrigger trigger =
                new com.company.ability.idp.entity.IdpEvalTrigger();
        trigger.setDimensionId(plan.getDimensionId());
        trigger.setPlanId(plan.getId());
        trigger.setMode(EVAL_MODE_AFTER_REVIEW);
        trigger.setPeriodId(lastPeriodId);
        trigger.setTriggerTime(java.time.LocalDateTime.now());
        try {
            evalTriggerMapper.insert(trigger);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            return; // 已开过这轮批次，不重复推
        }
        // 推送责任人（owner 去重；推送失败不回滚结束）。链接直达该批次评价页
        List<Long> ownerIds = jdbc.queryForList(
                "SELECT DISTINCT owner_ids FROM uf_idp_task WHERE plan_id = ?",
                String.class, plan.getId()).stream()
                .flatMap(raw -> {
                    try {
                        return IdpOwnerIds.parse(raw).stream();
                    } catch (Exception e) {
                        return java.util.stream.Stream.empty();
                    }
                })
                .distinct().toList();
        String content = "「" + plan.getPlanName() + "」计划已结束，您负责的任务待复盘确认。";
        String pcPath = "/idp/responsible/" + plan.getId() + "/" + trigger.getId();
        String mobilePath = "/m/idp/responsible/" + plan.getId() + "/" + trigger.getId();
        for (Long ownerId : ownerIds) {
            try {
                pushService.writeSingle(ownerId, null, "IDP 责任人待复盘确认",
                        content, null,
                        new com.company.ability.service.AssessPushService.FillPaths(
                                pcPath, mobilePath),
                        com.company.ability.service.AssessPushService.Hint.CLICK_AND_ENTRY);
            } catch (Exception e) {
                log.error("IDP 评价批次推送失败 planId={}, ownerId={}", plan.getId(), ownerId, e);
            }
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void voidPlan(Long planId, IdpPlanDTO.VoidRequest req) {
        LoginUser user = requireLogin();
        requireHr(DimensionContext.getOrDefault());
        Integer status = jdbc.queryForObject(
                "SELECT status FROM uf_idp_plan WHERE id = ?", Integer.class, planId);
        if (status == null) {
            throw new BusinessException(ERR_NOT_FOUND, "计划不存在");
        }
        if (status == ST_FINISHED) {
            throw new BusinessException(ERR_STATE_ILLEGAL, "已结束的计划不可作废");
        }
        if (status == ST_CANCELLED) {
            throw new BusinessException(ERR_STATE_ILLEGAL, "计划已作废，请勿重复操作");
        }
        int updated = jdbc.update("UPDATE uf_idp_plan SET status = 5, update_time = SYSDATETIME()"
                + " WHERE id = ? AND status IN (0,1,2,3)", planId);
        if (updated == 0) {
            throw new BusinessException(ERR_STATE_ILLEGAL, "计划状态已变化，请刷新后重试");
        }
        writeLog(planId, "作废", user.resourceId(), req.getReason());
        notifyVoid(planId, req.getReason());
    }

    /**
     * 作废通知本人 + 上级（2026-12-10 撤回功能，对齐测评任务撤回口径）。
     *
     * <p>以前作废是悄悄发生的：当事人下一次点进计划才发现页面只读了。对齐测评撤回后
     * 原因随通知外发——它会被当事人看到，操作时就要按「给别人看的话」来写。</p>
     *
     * <p>推送失败不回滚作废（同发起 notifyLeader 口径）：通知丢了可以补发，
     * 状态错改回来成本更高。</p>
     */
    private void notifyVoid(long planId, String reason) {
        IdpPlan plan = planMapper.selectById(planId);
        if (plan == null) {
            return;
        }
        IdpPerson person;
        try {
            person = loadPerson(plan.getResourceId());
        } catch (Exception e) {
            // 人员已不在泛微（离职清理等）：本人通知发不了，上级照发
            log.warn("作废通知查培养对象失败 planId={}: {}", planId, e.getMessage());
            person = null;
        }
        String title = "IDP 计划已作废";
        String head = "您的人才发展计划「"
                + (person == null ? "本人" : person.name()) + " · " + plan.getPlanName()
                + "」已被作废，无需再填写或复盘。";
        String content = head + "作废原因：" + reason;
        for (Long receiverId : new Long[]{plan.getResourceId(), plan.getLeaderResourceId()}) {
            if (receiverId == null || receiverId <= 0) {
                continue;
            }
            try {
                pushService.writeSingle(receiverId, null, title, content, null,
                        new com.company.ability.service.AssessPushService.FillPaths(
                                "/idp/plans/" + planId, "/m/idp/plan/" + planId),
                        com.company.ability.service.AssessPushService.Hint.CLICK_AND_ENTRY);
            } catch (Exception e) {
                log.error("IDP 作废推送失败 planId={}, receiverId={}", planId, receiverId, e);
            }
        }
    }

    /**
     * 重新发起的预填数据（接口 11，对齐测评任务 relaunchDraft）。
     *
     * <p>只回「原计划当初是什么」，不判断「现在还能不能原样发起」：人员是否还在维度授权内、
     * 同期是否已建了新计划，这些都由 {@code warnings} 用中文说出来，由 create 时的
     * 既有校验最终把关 —— 预填只是省掉重填，不放松任何发起规则。</p>
     */
    @Override
    public IdpPlanDTO.RelaunchDraft relaunchDraft(Long planId) {
        LoginUser user = requireLogin();
        requireHr(DimensionContext.getOrDefault());
        IdpPlan plan = planMapper.selectById(planId);
        if (plan == null) {
            throw new BusinessException(ERR_NOT_FOUND, "计划不存在");
        }
        if (plan.getStatus() != ST_CANCELLED) {
            throw new BusinessException(ERR_STATE_ILLEGAL, "仅已作废的计划可重新发起");
        }

        IdpPlanDTO.RelaunchDraft draft = new IdpPlanDTO.RelaunchDraft();
        draft.setPlanId(planId);
        draft.setPeriodType(plan.getPeriodType());
        draft.setPeriodYear(plan.getPeriodYear());
        draft.setPeriodNo(plan.getPeriodNo());
        draft.setPeriodStart(plan.getPeriodStart());
        draft.setPeriodEnd(plan.getPeriodEnd());
        draft.setReviewStrategy(plan.getReviewStrategy());
        draft.setEvalMode(plan.getEvalMode());
        draft.setRemark(remarkFromLog(planId));

        List<String> warnings = new ArrayList<>();

        // 培养对象：人员还在就原样带回（含部门快照）；不在泛微了就只提示
        try {
            IdpPerson person = loadPerson(plan.getResourceId());
            draft.setResourceId(person.id());
            draft.setResourceName(person.name());
            draft.setDepartmentId(person.departmentId());
            draft.setDepartmentName(person.departmentName());
        } catch (Exception e) {
            warnings.add("原计划的培养对象（id=" + plan.getResourceId() + "）已不在人员表中，请重新选择");
        }
        try {
            IdpPerson leader = loadPerson(plan.getLeaderResourceId());
            draft.setLeaderResourceId(leader.id());
            draft.setLeaderName(leader.name());
        } catch (Exception e) {
            warnings.add("原计划的直接上级（id=" + plan.getLeaderResourceId() + "）已不在人员表中，发起时将按泛微组织关系重新带出");
        }

        // 原复盘区间：区间行就是当初生成的那批，按策略还原成勾选号/区间起止。
        // 注意 period_no 是顺序号（1..N），不是当初勾选的月份/周次号（跳选时错位）：
        // 月份号从 period_start 的月份取；周次号 = 距周期起始日过了几个整 7 天 + 1
        // （与 IdpPeriodGenerator.byWeek 的编号口径一致）。
        List<Map<String, Object>> periods = jdbc.queryForList(
                "SELECT period_no, period_start, period_end FROM uf_idp_review_period"
                        + " WHERE plan_id = ? ORDER BY period_no", planId);
        if (plan.getReviewStrategy() == STRATEGY_MONTH) {
            draft.setMonthNos(periods.stream()
                    .map(r -> ((java.sql.Date) r.get("period_start")).toLocalDate().getMonthValue())
                    .toList());
        } else if (plan.getReviewStrategy() == STRATEGY_WEEK) {
            LocalDate weekBase = plan.getPeriodStart();
            draft.setWeekNos(periods.stream()
                    .map(r -> {
                        LocalDate start = ((java.sql.Date) r.get("period_start")).toLocalDate();
                        return (int) (ChronoUnit.DAYS.between(weekBase, start) / 7) + 1;
                    })
                    .toList());
        } else {
            draft.setIntervals(periods.stream().map(r -> {
                IdpPlanDTO.IntervalDTO dto = new IdpPlanDTO.IntervalDTO();
                dto.setStart(((java.sql.Date) r.get("period_start")).toLocalDate());
                dto.setEnd(((java.sql.Date) r.get("period_end")).toLocalDate());
                return dto;
            }).toList());
        }
        if (periods.isEmpty()) {
            warnings.add("原计划没有复盘区间记录，请重新选择复盘策略");
        }

        // 同期是否已建了新计划：有就提示一句，不拦 —— 由 create 的查重最终拒绝
        Integer dup = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_plan WHERE resource_id = ? AND status IN (0,1,2,3) AND deleted = 0",
                Integer.class, plan.getResourceId());
        if (dup != null && dup > 0) {
            warnings.add("该人员当前已有进行中的发展计划，重新发起前需先处理在途计划");
        }

        draft.setWarnings(warnings);
        return draft;
    }

    /**
     * 删除（F15，仅已作废计划）：真删计划及全部关联数据，不可恢复。
     *
     * <p>删前计划必须先作废（status=5）或已结束（status=4，2026-12-16 用户定稿：
     * 已结束计划可物理删除；回收站中的计划也可从这里彻底清除）。撤回给了当事人
     * 「再想想」的缓冲，删除是缓冲之后 HR 的最终清理。同事务删完，计划本身也没了，
     * log 无处可写、不留痕（这条删除动作只存在于数据库日志和操作人自己的操作记录里）。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deletePlan(Long planId) {
        LoginUser user = requireLogin();
        requireHr(DimensionContext.getOrDefault());
        Integer status;
        Integer deleted;
        try {
            Map<String, Object> row = jdbc.queryForMap(
                    "SELECT status, deleted FROM uf_idp_plan WHERE id = ?", planId);
            // SQL Server 把 TINYINT 回成 Short（生产 40902→500 实测），统一走 Number
            status = row.get("status") == null ? null : ((Number) row.get("status")).intValue();
            deleted = row.get("deleted") == null ? null : ((Number) row.get("deleted")).intValue();
        } catch (org.springframework.dao.EmptyResultDataAccessException e) {
            status = null;
            deleted = null;
        }
        if (status == null) {
            throw new BusinessException(ERR_NOT_FOUND, "计划不存在");
        }
        boolean fromTrash = deleted != null && deleted == 1;
        if (status != ST_CANCELLED && status != ST_FINISHED) {
            throw new BusinessException(ERR_STATE_ILLEGAL, "仅已作废或已结束的计划可删除");
        }
        // uf_idp_review_item 挂在任务（task_id）下，先取任务号再删；
        // 其余各表都有 plan_id 列，直接按计划删。
        jdbc.update("DELETE FROM uf_idp_review_item WHERE task_id IN"
                + " (SELECT id FROM uf_idp_task WHERE plan_id = ?)", planId);
        for (String table : new String[]{"uf_idp_detail", "uf_idp_draft", "uf_idp_draft_cache",
                "uf_idp_goal", "uf_idp_log", "uf_idp_plan_item", "uf_idp_review",
                "uf_idp_review_period", "uf_idp_task"}) {
            jdbc.update("DELETE FROM " + table + " WHERE plan_id = ?", planId);
        }
        jdbc.update("DELETE FROM uf_idp_plan WHERE id = ?", planId);
        log.info("IDP 计划已物理删除 planId={}, fromTrash={}, actor={}",
                planId, fromTrash, user.resourceId());
    }

    /**
     * 软删除进回收站（2026-12-16，仅已结束计划）：只打 deleted=1 标记，数据原样保留。
     * 回收站中的计划视为无效——不占「同人同期唯一」名额，同周期可重新发起。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void trashPlan(Long planId) {
        LoginUser user = requireLogin();
        requireHr(DimensionContext.getOrDefault());
        Integer status;
        try {
            status = jdbc.queryForObject(
                    "SELECT status FROM uf_idp_plan WHERE id = ?", Integer.class, planId);
        } catch (org.springframework.dao.EmptyResultDataAccessException e) {
            status = null;
        }
        if (status == null) {
            throw new BusinessException(ERR_NOT_FOUND, "计划不存在");
        }
        if (status != ST_FINISHED) {
            throw new BusinessException(ERR_STATE_ILLEGAL, "仅已结束的计划可移入回收站");
        }
        int updated = jdbc.update(
                "UPDATE uf_idp_plan SET deleted = 1, deleted_time = SYSDATETIME(),"
                        + " update_time = SYSDATETIME() WHERE id = ? AND status = 4 AND deleted = 0",
                planId);
        if (updated == 0) {
            throw new BusinessException(ERR_STATE_ILLEGAL, "计划状态已变化，请刷新后重试");
        }
        writeLog(planId, "移入回收站", user.resourceId(), "计划移入回收站（可恢复）");
    }

    /**
     * 从回收站恢复（2026-12-16）：同人同期已建新计划（未删、在途 0~3）时阻断——
     * 恢复回去会与新计划撞车。已删标记清零回到已结束态。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void restorePlan(Long planId) {
        LoginUser user = requireLogin();
        requireHr(DimensionContext.getOrDefault());
        Map<String, Object> plan;
        try {
            plan = jdbc.queryForMap(
                    "SELECT status, resource_id FROM uf_idp_plan WHERE id = ? AND deleted = 1", planId);
        } catch (org.springframework.dao.EmptyResultDataAccessException e) {
            throw new BusinessException(ERR_NOT_FOUND, "计划不在回收站中");
        }
        int status = ((Number) plan.get("status")).intValue();
        if (status != ST_FINISHED) {
            throw new BusinessException(ERR_STATE_ILLEGAL, "仅已结束的计划可恢复");
        }
        long resourceId = ((Number) plan.get("resource_id")).longValue();
        // 撞车校验：同人同期存在未删的在途计划（0~3）即阻断（重叠判定与发起查重同式）
        Integer conflict = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_plan p"
                        + " WHERE p.resource_id = ? AND p.id <> ? AND p.deleted = 0"
                        + " AND p.status IN (0,1,2,3)"
                        + " AND p.period_start <= (SELECT period_end FROM uf_idp_plan WHERE id = ?)"
                        + " AND p.period_end >= (SELECT period_start FROM uf_idp_plan WHERE id = ?)",
                Integer.class, resourceId, planId, planId, planId);
        if (conflict != null && conflict > 0) {
            throw new BusinessException(ERR_DUPLICATE,
                    "该培养对象在该时间段已有新的发展计划，无法恢复；如需保留请先处理新计划");
        }
        jdbc.update("UPDATE uf_idp_plan SET deleted = 0, deleted_time = NULL,"
                        + " update_time = SYSDATETIME() WHERE id = ? AND deleted = 1", planId);
        writeLog(planId, "回收站恢复", user.resourceId(), "计划从回收站恢复为已结束");
    }

    /**
     * F9 催办：已结束/已作废的计划没有「该动而未动」的人，催办无意义，只对 0~3 开放。
     *
     * <p>幂等（04 文档 §五「按钮变已催办置灰 24h」）：1 小时内重复催办直接拒绝——
     * 24h 是前端按钮置灰的记忆时长，后端取更短的 1h 做兜底：正常节奏下前端挡住了，
     * 刷新页面绕开的人也会被拦；真有急事 1h 后可再催。</p>
     *
     * <p>收件人：本人 + 直接上级各一条（催办对象是「计划还没往前走」，双方都有责任），
     * 落点 = 计划详情页；log 留痕含留言内容。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void urge(Long planId, IdpPlanDTO.UrgeRequest req) {
        LoginUser user = requireLogin();
        // 催办属 HR 管理动作：仍按当前维度隔离（requirePlan 2026-12-19 起不看当前维度，
        // 这里显式校验计划必须属于当前维度，跨维度一律按「计划不存在」处理）
        long currentDim = DimensionContext.getOrDefault();
        requireHr(currentDim);
        IdpPlan plan = requirePlan(planId);
        if (plan.getDimensionId() == null || plan.getDimensionId() != currentDim) {
            throw new BusinessException(ERR_NOT_FOUND, "计划不存在");
        }
        Integer status = jdbc.queryForObject(
                "SELECT status FROM uf_idp_plan WHERE id = ?", Integer.class, planId);
        if (status == null || status >= ST_FINISHED) {
            throw new BusinessException(ERR_STATE_ILLEGAL, "已结束/已作废的计划无需催办");
        }
        // 幂等：1 小时内已催办过就拦（阈值在 Java 侧算，SQL 保持方言中立）
        Integer recent = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = ? AND action = '催办'"
                        + " AND create_time > ?",
                Integer.class, planId, LocalDateTime.now().minusHours(1));
        if (recent != null && recent > 0) {
            throw new BusinessException(ERR_STATE_ILLEGAL, "刚催办过，请 1 小时后再试");
        }
        String message = req == null || req.getMessage() == null || req.getMessage().isBlank()
                ? null : req.getMessage().trim();
        String detail = message == null ? "HR 催办（无留言）" : "HR 催办：" + message;
        writeLog(planId, "催办", user.resourceId(), detail);
        String content = "「" + plan.getPlanName() + "」计划有步骤待推进，HR 请您尽快处理。"
                + (message == null ? "" : "留言：" + message);
        // 本人落点=详情页；上级按状态分流：待上级填写进第一部分，其余进详情页
        try {
            pushService.writeSingle(plan.getResourceId(), null, "IDP 计划催办",
                    content, null,
                    new com.company.ability.service.AssessPushService.FillPaths(
                            "/idp/plans/" + planId, "/m/idp/plan/" + planId),
                    com.company.ability.service.AssessPushService.Hint.CLICK_AND_ENTRY);
        } catch (Exception e) {
            log.error("IDP 催办推送本人失败 planId={}", planId, e);
        }
        try {
            String leaderPath = status == ST_DRAFT_HR
                    ? "/idp/plans/" + planId + "/part1" : "/idp/plans/" + planId;
            String leaderMobilePath = status == ST_DRAFT_HR
                    ? "/m/idp/plan/" + planId + "/part1" : "/m/idp/plan/" + planId;
            pushService.writeSingle(plan.getLeaderResourceId(), null, "IDP 计划催办",
                    content, null,
                    new com.company.ability.service.AssessPushService.FillPaths(
                            leaderPath, leaderMobilePath),
                    com.company.ability.service.AssessPushService.Hint.CLICK_AND_ENTRY);
        } catch (Exception e) {
            log.error("IDP 催办推送上级失败 planId={}", planId, e);
        }
    }

    // ================================================================ 个人工作台（我的发展页）

    @Override
    public IdpTodoVO.MyView myWorkspace() {
        LoginUser user = requireLogin();
        long uid = user.resourceId();
        LocalDate today = LocalDate.now();

        IdpTodoVO.MyView view = new IdpTodoVO.MyView();
        view.setTodos(buildTodos(uid, today));
        view.setMyPlans(listForWorkspace("mine", user));
        view.setSubPlans(listForWorkspace("subordinate", user));
        return view;
    }

    /**
     * 待办 = 消息提醒的镜像。判据与发提醒的状态机一致：
     * <ul>
     *   <li>填第一部分：我当上级且计划状态 0（发起推送发给我）</li>
     *   <li>填行动计划：状态 1 且本轮（最近一次驳回后）我的草稿还没提交过
     *       （0→1 推送本人 / 驳回推送双方）——判据与 bothSubmittedThisRound 同源</li>
     *   <li>合并终稿：我当上级且状态 2（双方提交推送我）</li>
     *   <li>区间复盘：我是培养对象、执行中、当前区间未提交（0→3 推送/区间提醒/逾期催办发我）</li>
     *   <li>任务评价：owner_ids 含我、区间开放且未评（区间开放推送责任人）</li>
     * </ul>
     * 每类一条一行；同一个计划不会同时给我两类（状态互斥），评价与复盘天然分属不同身份。
     */
    private List<IdpTodoVO.TodoRow> buildTodos(long uid, LocalDate today) {
        List<IdpTodoVO.TodoRow> todos = new ArrayList<>();

        // ① 我当上级：状态 0（待填第一部分）/ 1（我的草稿没交）/ 2（待合并）
        List<Map<String, Object>> leaderPlans = jdbc.queryForList(
                "SELECT id, plan_name, status, create_time, merged_time"
                        + " FROM uf_idp_plan WHERE leader_resource_id = ?"
                        + " AND status IN (0, 1, 2) ORDER BY create_time DESC", uid);
        for (Map<String, Object> row : leaderPlans) {
            long planId = ((Number) row.get("id")).longValue();
            int status = ((Number) row.get("status")).intValue();
            String planName = String.valueOf(row.get("plan_name"));
            if (status == ST_DRAFT_HR) {
                todos.add(todoRow(IdpTodoVO.T_FILL_PART1, "填写", planId, planName,
                        "已发起，请填写第一部分（绩效目标与能力项）", null, null, null, null));
            } else if (status == ST_BOTH_FILLING && !draftSubmittedThisRound(planId, uid)) {
                todos.add(todoRow(IdpTodoVO.T_FILL_DRAFT, "填写", planId, planName,
                        "请填写您的行动方案（双方填写中）", null, null, null, null));
            } else if (status == ST_MERGING) {
                todos.add(todoRow(IdpTodoVO.T_MERGE, "合并", planId, planName,
                        "双方已提交，请合并生成终稿", null, null, null,
                        asLocalDate(row.get("merged_time"))));
            }
        }

        // ② 我是培养对象：状态 1（我的草稿没交）/ 3（当前复盘节点未提交，逾期未提交也保留）
        List<Map<String, Object>> selfPlans = jdbc.queryForList(
                "SELECT id, plan_name, status, update_time"
                        + " FROM uf_idp_plan WHERE resource_id = ?"
                        + " AND status IN (1, 3) ORDER BY create_time DESC", uid);
        for (Map<String, Object> row : selfPlans) {
            long planId = ((Number) row.get("id")).longValue();
            int status = ((Number) row.get("status")).intValue();
            String planName = String.valueOf(row.get("plan_name"));
            if (status == ST_BOTH_FILLING && !draftSubmittedThisRound(planId, uid)) {
                todos.add(todoRow(IdpTodoVO.T_FILL_DRAFT, "填写", planId, planName,
                        "请填写您的发展计划（双方填写中）", null, null, null, null));
            } else if (status == ST_EXECUTING) {
                // 当前复盘节点（日期+状态实时算，两态模型 sql/82；一次只出一条，
                // 逾期未提交的欠账区间算出的就是它，天然保留在待办里）
                List<Map<String, Object>> periods = jdbc.queryForList(
                        "SELECT id, period_no, period_start, period_end, review_deadline, status"
                                + " FROM uf_idp_review_period WHERE plan_id = ? ORDER BY period_no", planId);
                Long currentId = currentPeriodIdOf(status, mapPeriods(periods), today);
                periods.stream().filter(p -> currentId != null
                                && ((Number) p.get("id")).longValue() == currentId)
                        .findFirst().ifPresent(p -> {
                            LocalDate deadline = asLocalDate(p.get("review_deadline"));
                            boolean overdue = deadline != null && deadline.isBefore(today);
                            todos.add(todoRow(IdpTodoVO.T_REVIEW, "复盘", planId, planName,
                                    "区间 " + p.get("period_no") + " 的复盘待填写"
                                            + (overdue ? "（已过截止日，请尽快补填）" : ""),
                                    ((Number) p.get("period_no")).intValue(), null, null, deadline));
                        });
            }
        }

        // ③ 我是责任人：按评价触发批次（sql/84）——一次触发一条待办，一待办里
        // 把该批次负责的全部任务一次评完。已评完（批次内我负责的任务全部有评价行）
        // 或我点过忽略的批次不出待办；新触发照常出新待办。
        List<String> ownerLike = IdpOwnerIds.likePatterns(uid);
        String ownerExpr = IdpOwnerIds.stripBracketsExpr("t.owner_ids");
        record EvalCtx(long planId, String planName, long triggerId, int mode, long periodId,
                       int periodNo, LocalDate deadline, int taskCount) {
        }
        List<EvalCtx> evals = jdbc.query(
                "SELECT p.id AS plan_id, p.plan_name, g.id AS trigger_id, g.mode,"
                        + " g.period_id, r.period_no, r.review_deadline,"
                        + " COUNT(*) AS task_count"
                        + " FROM uf_idp_eval_trigger g"
                        + " JOIN uf_idp_plan p ON p.id = g.plan_id"
                        + " JOIN uf_idp_review_period r ON r.id = g.period_id"
                        + " JOIN uf_idp_task t ON t.plan_id = g.plan_id"
                        + " WHERE (" + ownerExpr + " LIKE ? OR " + ownerExpr + " LIKE ?"
                        + " OR " + ownerExpr + " LIKE ?)"
                        + " AND p.status IN (3, 4) AND p.deleted = 0"
                        + " GROUP BY p.id, p.plan_name, g.id, g.mode, g.period_id,"
                        + " r.period_no, r.review_deadline, g.trigger_time"
                        + " ORDER BY g.trigger_time",
                (rs, i) -> new EvalCtx(rs.getLong("plan_id"), rs.getString("plan_name"),
                        rs.getLong("trigger_id"), rs.getInt("mode"),
                        rs.getLong("period_id"), rs.getInt("period_no"),
                        rs.getObject("review_deadline", LocalDate.class), rs.getInt("task_count")),
                ownerLike.toArray());
        if (!evals.isEmpty()) {
            // 忽略的批次直接消失（按人按批次持久）
            List<Object> ignoreArgs = new ArrayList<>(List.of(uid));
            ignoreArgs.addAll(evals.stream().map(EvalCtx::triggerId).toList());
            Set<Long> ignored = new HashSet<>(jdbc.queryForList(
                    "SELECT trigger_id FROM uf_idp_eval_ignore WHERE user_id = ?"
                            + " AND trigger_id IN (" + joinPlaceholders(evals.size()) + ")",
                    Long.class, ignoreArgs.toArray()));
            // 已评判定（批次内我负责的任务是否全部有评价行）：先取各批次任务明细行的覆盖数，
            // 与该批次我负责的任务数比对——部分评过也要继续挂在待办里（一次触发一条待办）
            List<Long> planIds = evals.stream().map(EvalCtx::planId).distinct().toList();
            List<Object> args = new ArrayList<>(List.of(IdpReviewServiceImpl.ROLE_RESPONSIBLE, uid));
            args.addAll(planIds);
            Set<String> myEvalRows = new HashSet<>();
            jdbc.query("SELECT plan_id, period_id, task_id FROM uf_idp_review r"
                            + " JOIN uf_idp_review_item i ON i.review_id = r.id"
                            + " WHERE reviewer_role = ? AND reviewer_id = ? AND r.plan_id IN ("
                            + joinPlaceholders(planIds.size()) + ")",
                    (org.springframework.jdbc.core.RowCallbackHandler) rs ->
                            myEvalRows.add(rs.getLong("plan_id") + ":" + rs.getLong("period_id")
                                    + ":" + rs.getLong("task_id")),
                    args.toArray());
            for (EvalCtx ctx : evals) {
                if (ignored.contains(ctx.triggerId())) {
                    continue;
                }
                // 我在该批次负责的任务（owner 命中的全计划任务），逐条对评价行
                // 注意 varargs 坑：Object[] 跟在普通参数后面会被整体当一个元素嵌进参数表
                // （只绑 2 个参数、SQL 要 4 个），必须手工摊平成一个 Object[] 再传
                List<Object> ownedArgs = new ArrayList<>(List.of(ctx.planId()));
                ownedArgs.addAll(ownerLike);
                List<Long> ownedTaskIds = jdbc.queryForList(
                        "SELECT t.id FROM uf_idp_task t WHERE t.plan_id = ?"
                                + " AND (" + IdpOwnerIds.stripBracketsExpr("t.owner_ids")
                                + " LIKE ? OR " + IdpOwnerIds.stripBracketsExpr("t.owner_ids")
                                + " LIKE ? OR " + IdpOwnerIds.stripBracketsExpr("t.owner_ids")
                                + " LIKE ?)",
                        Long.class, ownedArgs.toArray());
                boolean allEvaluated = !ownedTaskIds.isEmpty() && ownedTaskIds.stream()
                        .allMatch(taskId -> myEvalRows.contains(
                                ctx.planId() + ":" + ctx.periodId() + ":" + taskId));
                if (allEvaluated) {
                    continue;
                }
                LocalDate deadline = ctx.deadline();
                boolean overdue = deadline != null && deadline.isBefore(today);
                String label = ctx.mode() == IdpReviewServiceImpl.EVAL_MODE_AFTER_REVIEW
                        ? "计划已结束" : "区间 " + ctx.periodNo();
                todos.add(todoRow(IdpTodoVO.T_EVALUATE, "复盘确认", ctx.planId(), ctx.planName(),
                        label + "，您负责的 " + ctx.taskCount() + " 项任务待复盘确认"
                                + (ctx.mode() == IdpReviewServiceImpl.EVAL_MODE_AFTER_REVIEW ? ""
                                : overdue ? "（已过截止日）" : ""),
                        ctx.periodNo(), ctx.taskCount(), ctx.triggerId(),
                        ctx.mode() == IdpReviewServiceImpl.EVAL_MODE_AFTER_REVIEW ? null : deadline));
            }
        }

        // 排序：合并 > 填第一部分 > 填行动计划 > 评价 > 复盘；同类型按截止/时间近的在前
        todos.sort(java.util.Comparator
                .comparingInt((IdpTodoVO.TodoRow t) -> orderOf(t.getType()))
                .thenComparing(IdpTodoVO.TodoRow::getDueDate,
                        java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())));
        return todos;
    }

    private static int orderOf(int type) {
        return switch (type) {
            case IdpTodoVO.T_MERGE -> 0;
            case IdpTodoVO.T_FILL_PART1 -> 1;
            case IdpTodoVO.T_FILL_DRAFT -> 2;
            case IdpTodoVO.T_EVALUATE -> 3;
            case IdpTodoVO.T_REVIEW -> 4;
            default -> 9;
        };
    }

    /**
     * 本轮（最近一次驳回之后，无驳回则全程）该人是否提交过草稿——
     * 与 IdpFillServiceImpl.bothSubmittedThisRound 同一判据（log 计数，不看快照行）。
     */
    private boolean draftSubmittedThisRound(long planId, long uid) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = ? AND action = '提交草稿'"
                        + " AND id > COALESCE((SELECT MAX(id) FROM uf_idp_log"
                        + " WHERE plan_id = ? AND action = '驳回'), 0)"
                        + " AND actor_id = ?",
                Integer.class, planId, planId, uid);
        return count != null && count > 0;
    }

    private IdpTodoVO.TodoRow todoRow(int type, String typeName, Long planId, String planName,
                                      String summary, Integer periodNo, Integer taskCount,
                                      Long triggerId, LocalDate dueDate) {
        IdpTodoVO.TodoRow row = new IdpTodoVO.TodoRow();
        row.setType(type);
        row.setTypeName(typeName);
        row.setPlanId(planId);
        row.setPlanName(planName);
        row.setSummary(summary);
        row.setPeriodNo(periodNo);
        row.setTaskCount(taskCount);
        row.setTriggerId(triggerId);
        row.setDueDate(dueDate);
        return row;
    }

    /** 工作台列表复用接口 2 的行装配（pageSize 顶满一次取回） */
    private List<IdpPlanVO.Row> listForWorkspace(String scope, LoginUser user) {
        IdpPlanDTO.ListQuery query = new IdpPlanDTO.ListQuery();
        query.setScope(scope);
        query.setPageNum(1);
        query.setPageSize(100);
        PageResult<IdpPlanVO.Row> page = list(query);
        List<IdpPlanVO.Row> rows = page.getList();
        // 每行补关系：培养对象=登录人 → "本人计划"；上级=登录人 → 不用补（tab 语义已说明）
        Map<Long, String> names = namesOf(rows.stream()
                .flatMap(r -> java.util.stream.Stream.of(r.getResourceId(), r.getLeaderResourceId()))
                .filter(java.util.Objects::nonNull).distinct().toList());
        for (IdpPlanVO.Row r : rows) {
            r.setResourceName(names.get(r.getResourceId()));
            r.setLeaderName(names.get(r.getLeaderResourceId()));
        }
        return rows;
    }

    private static String joinPlaceholders(int n) {
        return String.join(",", java.util.Collections.nCopies(n, "?"));
    }

    private static LocalDate asLocalDate(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof LocalDate d) {
            return d;
        }
        if (v instanceof java.sql.Date d) {
            return d.toLocalDate();
        }
        if (v instanceof LocalDateTime dt) {
            return dt.toLocalDate();
        }
        if (v instanceof java.sql.Timestamp ts) {
            return ts.toLocalDateTime().toLocalDate();
        }
        return null;
    }

    // ================================================================ 公共

    private record IdpPerson(long id, String name, Long departmentId, String departmentName,
                             Long postId, String postName, Long managerId, Long subcompanyId) {
    }

    private IdpPerson loadPerson(Long resourceId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT r.id, r.lastname, r.departmentid, r.jobtitle, r.managerid, r.subcompanyid1,"
                        + " d.departmentmark AS dept_name, t.jobtitlemark AS post_name"
                        + " FROM HrmResource r"
                        + " LEFT JOIN HrmDepartment d ON d.id = r.departmentid"
                        + " LEFT JOIN HrmJobTitles t ON t.id = r.jobtitle"
                        + " WHERE r.id = ?", resourceId);
        if (rows.isEmpty()) {
            throw new BusinessException(400, "人员 " + resourceId + " 不存在于泛微");
        }
        Map<String, Object> m = rows.get(0);
        Long deptId = numOrNull(m.get("departmentid"));
        return new IdpPerson(((Number) m.get("id")).longValue(),
                (String) m.get("lastname"),
                deptId, (String) m.get("dept_name"),
                numOrNull(m.get("jobtitle")), (String) m.get("post_name"),
                numOrNull(m.get("managerid")), numOrNull(m.get("subcompanyid1")));
    }

    private static Long numOrNull(Object o) {
        if (o == null) {
            return null;
        }
        long v = ((Number) o).longValue();
        return v <= 0 ? null : v;
    }

    /**
     * 培养对象是否属于当前维度（Q6）：按人员的分部授权链判定，
     * 与 DimensionContextFilter 同款口径（isAuthorizedForUser）。
     *
     * <p>注意必须传<b>培养对象本人</b>的 resourceId，不是登录人 ——
     * isAuthorizedForUser 对 null 返回 true（无登录身份的宽松口径），
     * 传 null 会让「本维度」校验永远通过。</p>
     */
    private boolean isPersonInDimension(Long targetResourceId, Long subcompanyId) {
        return dimensionService.isAuthorizedForUser(DimensionContext.getOrDefault(), targetResourceId)
                || personAuthorized(subcompanyId);
    }

    private boolean personAuthorized(Long subcompanyId) {
        if (subcompanyId == null) {
            return false;
        }
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_assess_dimension_auth"
                        + " WHERE dimension_id = ? AND auth_type = 1 AND auth_id = ?",
                Integer.class, DimensionContext.getOrDefault(), subcompanyId);
        return count != null && count > 0;
    }

    /** HR 身份：系统管理员 ∪ 本维度维度管理员（§5.2） */
    private void requireHr(long dimensionId) {
        LoginUser user = requireLogin();
        if (adminService.isAdmin(user.loginid())) {
            return;
        }
        if (dimensionService.isDimensionAdmin(dimensionId, user.resourceId())) {
            return;
        }
        throw new BusinessException(ERR_FORBIDDEN, "只有 HR/管理员可以执行该操作");
    }

    /** 详情可见性（§5.2）：本人 / 直接上级 / 责任人 / HR */
    private void requireReadable(IdpPlan plan, LoginUser user) {
        if (adminService.isAdmin(user.loginid())) {
            return;
        }
        long dimensionId = DimensionContext.getOrDefault();
        if (dimensionService.isDimensionAdmin(dimensionId, user.resourceId())) {
            return;
        }
        if (user.resourceId().equals(plan.getResourceId())
                || user.resourceId().equals(plan.getLeaderResourceId())) {
            return;
        }
        // 责任人：执行中任一批次任务的 owner_ids 含本人
        // （LIKE 三联模式见 IdpOwnerIds.likePatterns——'%,123,%' 匹配不到第一个责任人）
        String ownerExpr = IdpOwnerIds.stripBracketsExpr("owner_ids");
        Integer owner = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_task WHERE plan_id = ?"
                        + " AND (" + ownerExpr + " LIKE ? OR " + ownerExpr + " LIKE ?"
                        + " OR " + ownerExpr + " LIKE ?)",
                Integer.class,
                ownerArgs(plan.getId(), IdpOwnerIds.likePatterns(user.resourceId())).toArray());
        if (owner != null && owner > 0) {
            return;
        }
        throw new BusinessException(ERR_FORBIDDEN, "无权查看该计划");
    }

    /**
     * 按计划 ID 取计划（2026-12-19 改为「只跟人有关，不跟当前维度有关」）：
     * <ul>
     *   <li>个人链路（待办/详情/填写/复盘/评价）只按计划 ID + 人判定，不看浏览器当前维度——
     *       之前按 X-Dimension-Id 过滤，浏览器存着别的维度时待办点进去就报「计划不存在」；</li>
     *   <li>找到计划后把 {@code DimensionContext} 切到<b>计划自己的维度</b>，后续所有带租户
     *       过滤的读写与「该维度 HR」判定都以计划所属维度为准。</li>
     * </ul>
     * 权限仍由调用方校验（本人/上级/责任人/该计划所在维度的 HR/系统管理员）。
     */
    private IdpPlan requirePlan(Long planId) {
        IdpPlan plan = planMapper.selectByIdIgnoreTenant(planId);
        if (plan == null) {
            throw new BusinessException(ERR_NOT_FOUND, "计划不存在");
        }
        // 回收站中的计划对外不可见（2026-12-16）：详情/复盘记录/归档全被拦，
        // 恢复/物理删除走专用接口不经此（restore/trash 用 jdbc 现查）
        if (plan.getDeleted() != null && plan.getDeleted() == 1) {
            throw new BusinessException(ERR_NOT_FOUND, "计划不存在");
        }
        switchToPlanDimension(plan);
        return plan;
    }

    /** 后续带租户过滤的查询按计划自己的维度走（个人链路不再依赖浏览器当前维度） */
    static void switchToPlanDimension(IdpPlan plan) {
        if (plan != null && plan.getDimensionId() != null) {
            DimensionContext.set(plan.getDimensionId());
        }
    }

    /** owner 反查参数：planId + LIKE 三联 */
    private static List<Object> ownerArgs(Long planId, List<String> patterns) {
        List<Object> args = new ArrayList<>();
        args.add(planId);
        args.addAll(patterns);
        return args;
    }

    private LoginUser requireLogin() {
        LoginUser user = UserContext.currentOrNull();
        if (user == null) {
            throw new BusinessException(401, "未登录");
        }
        return user;
    }

    /**
     * 留痕走 INSERT，dimension_id 必须显式赋值：无维度授权的参与者（上级/培养对象）
     * 请求不带 X-Dimension-Id，DimensionContext 为空时租户拦截器不注入，
     * 裸插会撞 uf_idp_log.dimension_id NOT NULL（2026-12-10 链路实测踩中）。
     */
    private void writeLog(Long planId, String action, Long actorId, String detail) {
        IdpLog logRow = new IdpLog();
        logRow.setDimensionId(planDimensionOf(planId));
        logRow.setPlanId(planId);
        logRow.setAction(action);
        logRow.setActorId(actorId);
        logRow.setDetail(detail);
        logMapper.insert(logRow);
    }

    private Long planDimensionOf(Long planId) {
        Long dim = jdbc.query(
                "SELECT dimension_id FROM uf_idp_plan WHERE id = ?",
                rs -> rs.next() ? rs.getLong(1) : null, planId);
        return dim != null && dim != 0 ? dim : null;
    }
}
