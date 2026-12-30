package com.company.ability.idp.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.company.ability.context.DimensionContext;
import com.company.ability.exception.BusinessException;
import com.company.ability.idp.entity.IdpDetail;
import com.company.ability.idp.entity.IdpEvalIgnore;
import com.company.ability.idp.entity.IdpEvalTrigger;
import com.company.ability.idp.entity.IdpLog;
import com.company.ability.idp.entity.IdpPlan;
import com.company.ability.idp.entity.IdpReview;
import com.company.ability.idp.entity.IdpReviewItem;
import com.company.ability.idp.entity.IdpReviewPeriod;
import com.company.ability.idp.entity.IdpTask;
import com.company.ability.idp.mapper.IdpDetailMapper;
import com.company.ability.idp.mapper.IdpEvalIgnoreMapper;
import com.company.ability.idp.mapper.IdpEvalTriggerMapper;
import com.company.ability.idp.mapper.IdpLogMapper;
import com.company.ability.idp.mapper.IdpPlanMapper;
import com.company.ability.idp.mapper.IdpReviewItemMapper;
import com.company.ability.idp.mapper.IdpReviewMapper;
import com.company.ability.idp.mapper.IdpReviewPeriodMapper;
import com.company.ability.idp.mapper.IdpTaskMapper;
import com.company.ability.idp.service.IdpReviewService;
import com.company.ability.idp.service.dto.IdpReviewDTO;
import com.company.ability.idp.service.vo.IdpReviewVO;
import com.company.ability.security.LoginUser;
import com.company.ability.security.UserContext;
import com.company.ability.service.AdminService;
import com.company.ability.service.AssessDimensionService;
import com.company.ability.service.AssessPushService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * IDP 复盘/评价实现（接口 11/12/13/14）。
 *
 * <p>区间两态模型（2026-12-15 用户定稿，sql/82）：区间行 status 0 未复盘 / 1 已复盘，
 * 逾期是独立标记（overdue 列 + 读侧实时计算），不是状态。没有「进行中」概念，
 * 当前复盘节点由「日期+状态」实时算出（{@link #currentPeriodOf}）。</p>
 *
 * <p>当前节点算法：日期命中且未复盘 → 当前节点；已复盘 → 往后找第一个未复盘；
 * 日期未命中任何区间（未开始/已过末尾）→ 第一个未复盘（把最老的欠账先补）；
 * 全部已复盘 → 无当前节点。结果以 isCurrent 标记随区间列表下发，待办/去复盘按钮同源。</p>
 *
 * <p>任务不再按区间结转（2026-12-15）：全计划只一份任务集，未完成（0/2）即「当前任务」，
 * 任何区间填复盘看到的都是当前任务；标完成的任务状态固化，进行中的留在当前集里等下个区间。</p>
 *
 * <p>逾期口径：提交了 → overdue=提交时间>截止 落库固化（逾期已提交/按时提交）；
 * 未提交 → 库里 NULL，读侧拿今天 vs review_deadline 实时算（逾期未提交/未逾期）。</p>
 *
 * <p>接口 13 路由（Q-3）：owner_ids 尾逗号格式 {@code [123,456,]}，
 * {@code LIKE '%,123,%'} 精确匹配；只查 uf_idp_task（批次任务），不动明细。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IdpReviewServiceImpl implements IdpReviewService {

    /** reviewer_role */
    static final int ROLE_SELF_REVIEW = 1;
    static final int ROLE_RESPONSIBLE = 2;

    /** 查看者角色（viewerRole）：本人 / 上级 / 责任人 / HR 等管理角色 */
    static final int V_SELF = 1;
    static final int V_LEADER = 2;
    static final int V_OWNER = 3;
    static final int V_ADMIN = 4;

    /** uf_idp_review_period.status 两态（sql/82）：0 未复盘 / 1 已复盘 */
    static final int P_NOT_REVIEWED = 0;
    static final int P_REVIEWED = 1;

    /** uf_idp_task.status 四枚举（Q9） */
    static final int T_IN_PROGRESS = 0;
    static final int T_DONE = 1;
    static final int T_OVERDUE = 2;
    static final int T_DONE_LATE = 3;

    /** 责任人评价方式（sql/84）：1 每次复盘 / 2 复盘结束后评价 —— 与 IdpPlanServiceImpl 同值 */
    static final int EVAL_MODE_PER_REVIEW = 1;
    static final int EVAL_MODE_AFTER_REVIEW = 2;

    private final IdpPlanMapper planMapper;
    private final IdpReviewMapper reviewMapper;
    private final IdpReviewItemMapper reviewItemMapper;
    private final IdpReviewPeriodMapper periodMapper;
    private final IdpTaskMapper taskMapper;
    private final IdpDetailMapper detailMapper;
    private final IdpLogMapper logMapper;
    private final IdpEvalTriggerMapper evalTriggerMapper;
    private final IdpEvalIgnoreMapper evalIgnoreMapper;
    private final JdbcTemplate jdbc;
    private final AdminService adminService;
    private final AssessDimensionService dimensionService;
    private final AssessPushService pushService;
    private final com.company.ability.idp.mapper.IdpGoalMapper goalMapper;
    private final com.company.ability.idp.mapper.IdpPlanItemMapper planItemMapper;

    // ================================================================ 归档总览（2026-12-17）

    @Override
    public com.company.ability.idp.service.vo.IdpArchiveVO.View archive(Long planId) {
        LoginUser user = requireLogin();
        IdpPlan plan = requirePlan(planId);
        // 归档 = 已结束计划的档案视图；可见性沿用复盘记录口径（本人/上级/责任人/HR）
        Integer status = plan.getStatus();
        if (status == null || status != IdpPlanServiceImpl.ST_FINISHED) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_STATE_ILLEGAL,
                    "计划尚未结束，归档总览在计划结束后生成");
        }
        requireReadable(plan, user);

        com.company.ability.idp.service.vo.IdpArchiveVO.View vo =
                new com.company.ability.idp.service.vo.IdpArchiveVO.View();
        vo.setPlanId(planId);
        vo.setPlanName(plan.getPlanName());
        vo.setDepartmentName(plan.getDepartmentName());
        vo.setPostName(plan.getPostName());
        vo.setPeriodStart(plan.getPeriodStart());
        vo.setPeriodEnd(plan.getPeriodEnd());
        vo.setReviewStrategyName(strategyName(plan.getReviewStrategy()));
        // 收尾层
        vo.setEndType(plan.getEndType());
        vo.setEndReason(plan.getEndReason());
        vo.setFinishTime(plan.getFinishTime());
        // 承诺层
        vo.setGoals(goalMapper.selectList(new LambdaQueryWrapper<com.company.ability.idp.entity.IdpGoal>()
                        .eq(com.company.ability.idp.entity.IdpGoal::getPlanId, planId)
                        .orderByAsc(com.company.ability.idp.entity.IdpGoal::getSort))
                .stream().map(g -> {
                    com.company.ability.idp.service.vo.IdpArchiveVO.GoalRow row =
                            new com.company.ability.idp.service.vo.IdpArchiveVO.GoalRow();
                    row.setSort(g.getSort());
                    row.setContent(g.getContent());
                    return row;
                }).toList());
        vo.setItems(planItemMapper.selectList(new LambdaQueryWrapper<com.company.ability.idp.entity.IdpPlanItem>()
                        .eq(com.company.ability.idp.entity.IdpPlanItem::getPlanId, planId)
                        .orderByAsc(com.company.ability.idp.entity.IdpPlanItem::getSort))
                .stream().map(i -> {
                    com.company.ability.idp.service.vo.IdpArchiveVO.ItemRow row =
                            new com.company.ability.idp.service.vo.IdpArchiveVO.ItemRow();
                    row.setItemName(i.getItemName());
                    row.setCurrentLevelName(i.getCurrentLevelName());
                    row.setTargetLevelName(i.getTargetLevelName());
                    return row;
                }).toList());

        // 结果层：明细 → 最终任务状态。任务不结转 + 同明细去重（留最新副本），
        // 与提前完成判据同口径——同一 detail_id 只看 id 最大那条任务的状态。
        // 用 JdbcTemplate 现查：同事务里 MyBatis 一级缓存会回放提交前的旧状态（第一批结论）
        Map<Long, String> nameCache = new HashMap<>();
        List<IdpTask> tasks = jdbc.query(
                "SELECT * FROM uf_idp_task WHERE plan_id = ? ORDER BY id",
                new org.springframework.jdbc.core.BeanPropertyRowMapper<>(IdpTask.class), planId);
        Map<Long, IdpTask> finalTaskByDetail = new HashMap<>();
        for (IdpTask t : tasks) {
            if (t.getDetailId() != null) {
                finalTaskByDetail.merge(t.getDetailId(), t,
                        (a, b) -> a.getId() >= b.getId() ? a : b);
            }
        }
        int done = 0, doneLate = 0, overdue = 0, open = 0;
        for (IdpTask t : finalTaskByDetail.values()) {
            Integer s = t.getStatus();
            if (s == null) {
                open++;
            } else if (s == T_DONE) {
                done++;
            } else if (s == T_DONE_LATE) {
                doneLate++;
            } else if (s == T_OVERDUE) {
                overdue++;
            } else {
                open++;
            }
        }
        vo.setDoneCount(done);
        vo.setDoneLateCount(doneLate);
        vo.setOverdueCount(overdue);
        vo.setOpenCount(open);

        // 末次本人复盘（整体总结 + 逐任务备注）：一条复盘头可能跨多区间——这里取提交时间最晚的一条。
        // JdbcTemplate 现查，防 mapper 一级缓存回放旧快照
        IdpReview lastSelf = jdbc.query(
                "SELECT TOP 1 * FROM uf_idp_review WHERE plan_id = ? AND reviewer_role = ?"
                        + " ORDER BY submit_time DESC, id DESC",
                rs -> {
                    if (!rs.next()) {
                        return null;
                    }
                    IdpReview r = new IdpReview();
                    r.setId(rs.getLong("id"));
                    r.setPlanId(rs.getLong("plan_id"));
                    r.setReviewerId(rs.getLong("reviewer_id"));
                    r.setReviewerRole(rs.getInt("reviewer_role"));
                    r.setContent(rs.getString("content"));
                    java.sql.Timestamp st = rs.getTimestamp("submit_time");
                    r.setSubmitTime(st == null ? null : st.toLocalDateTime());
                    return r;
                }, planId, ROLE_SELF_REVIEW);
        // 逐任务备注按 taskId（→ 最新任务副本 → detailId）映射到明细行
        Map<Long, String> lastSelfCommentByDetail = new HashMap<>();
        Map<Long, Long> taskIdToDetail = new HashMap<>();
        for (IdpTask t : tasks) {
            if (t.getDetailId() != null) {
                taskIdToDetail.merge(t.getId(), t.getDetailId(),
                        (a, b) -> a); // 同任务 id 只出现一次，merge 只是防御
            }
        }
        if (lastSelf != null) {
            vo.setLastSelfSummary(lastSelf.getContent());
            // 逐任务行同样现查（防缓存回放）
            List<IdpReviewItem> lastItems = jdbc.query(
                    "SELECT * FROM uf_idp_review_item WHERE review_id = ?",
                    new org.springframework.jdbc.core.BeanPropertyRowMapper<>(IdpReviewItem.class),
                    lastSelf.getId());
            for (IdpReviewItem item : lastItems) {
                Long detailId = taskIdToDetail.get(item.getTaskId());
                if (detailId != null && item.getComment() != null && !item.getComment().isBlank()) {
                    lastSelfCommentByDetail.putIfAbsent(detailId, item.getComment());
                }
            }
        }

        // 明细行（承诺原样）+ 最终状态 + 末次备注（JdbcTemplate 现查，防缓存回放）
        List<IdpDetail> details = jdbc.query(
                "SELECT * FROM uf_idp_detail WHERE plan_id = ? ORDER BY sort",
                new org.springframework.jdbc.core.BeanPropertyRowMapper<>(IdpDetail.class), planId);
        List<com.company.ability.idp.service.vo.IdpArchiveVO.DetailRow> detailRows = new ArrayList<>(details.size());
        for (IdpDetail det : details) {
            com.company.ability.idp.service.vo.IdpArchiveVO.DetailRow row =
                    new com.company.ability.idp.service.vo.IdpArchiveVO.DetailRow();
            row.setDetailId(det.getId());
            row.setItemName(det.getItemName());
            row.setCategory(det.getCategory());
            row.setContent(det.getContent());
            row.setMeasure(det.getMeasure());
            row.setDueDate(det.getDueDate());
            row.setAdopted(det.getAdopted() == null ? 1 : det.getAdopted());
            row.setLastSelfComment(lastSelfCommentByDetail.get(det.getId()));
            if (row.getAdopted() == 1) {
                IdpTask t = finalTaskByDetail.get(det.getId());
                if (t != null) {
                    row.setFinalStatus(t.getStatus());
                    row.setFinishDate(t.getFinishDate());
                }
            }
            List<String> owners = new ArrayList<>();
            try {
                for (Long ownerId : IdpOwnerIds.parse(detailMapper, det.getOwnerIds())) {
                    owners.add(realName(ownerId, nameCache));
                }
            } catch (Exception e) {
                // 历史脏数据：责任人栏留空，与读侧宽容一致
            }
            row.setOwners(owners);
            detailRows.add(row);
        }
        vo.setDetails(detailRows);

        // 过程层：复盘区间统计（JdbcTemplate 现查，防缓存回放）
        List<IdpReviewPeriod> periods = jdbc.query(
                "SELECT * FROM uf_idp_review_period WHERE plan_id = ? ORDER BY period_no",
                new org.springframework.jdbc.core.BeanPropertyRowMapper<>(IdpReviewPeriod.class), planId);
        vo.setPeriodTotal(periods.size());
        vo.setPeriodReviewed((int) periods.stream()
                .filter(p -> p.getStatus() != null && p.getStatus() == P_REVIEWED).count());
        vo.setPeriodOverdue((int) periods.stream()
                .filter(p -> p.getOverdue() != null && p.getOverdue() == 1).count());

        // 责任人评价摘录：归档只从菜单/详情进入（无「我的发展」串联），
        // 本人与其他角色同口径看真名——与复盘记录的菜单入口一致
        List<IdpReview> respHeads = jdbc.query(
                "SELECT * FROM uf_idp_review WHERE plan_id = ? AND reviewer_role = ? ORDER BY submit_time, id",
                new org.springframework.jdbc.core.BeanPropertyRowMapper<>(IdpReview.class),
                planId, ROLE_RESPONSIBLE);
        if (!respHeads.isEmpty()) {
            Map<Long, List<IdpReviewItem>> itemsByReview = new HashMap<>();
            List<Object> headIds = new ArrayList<>(respHeads.stream().map(IdpReview::getId).toList());
            for (IdpReviewItem item : jdbc.query(
                    "SELECT * FROM uf_idp_review_item WHERE review_id IN ("
                            + joinPlaceholders(respHeads.size()) + ")",
                    new org.springframework.jdbc.core.BeanPropertyRowMapper<>(IdpReviewItem.class),
                    headIds.toArray())) {
                itemsByReview.computeIfAbsent(item.getReviewId(), k -> new ArrayList<>()).add(item);
            }
            List<com.company.ability.idp.service.vo.IdpArchiveVO.OwnerQuoteRow> quotes = new ArrayList<>();
            for (IdpReview head : respHeads) {
                com.company.ability.idp.service.vo.IdpArchiveVO.OwnerQuoteRow q =
                        new com.company.ability.idp.service.vo.IdpArchiveVO.OwnerQuoteRow();
                q.setOwnerName(realName(head.getReviewerId(), nameCache));
                q.setSubmitTime(head.getSubmitTime());
                List<String> comments = new ArrayList<>();
                for (IdpReviewItem item : itemsByReview.getOrDefault(head.getId(), List.of())) {
                    if (item.getComment() != null && !item.getComment().isBlank()) {
                        comments.add(item.getComment());
                    }
                }
                q.setComments(comments);
                if (!comments.isEmpty()) {
                    quotes.add(q);
                }
            }
            vo.setOwnerQuotes(quotes);
        }
        return vo;
    }

    private static String strategyName(Integer strategy) {
        if (strategy == null) {
            return null;
        }
        return switch (strategy) {
            case 1 -> "按月";
            case 2 -> "按周";
            case 3 -> "自定义";
            default -> String.valueOf(strategy);
        };
    }

    // ================================================================ 接口 11：复盘记录

    @Override
    public IdpReviewVO.ReviewsView reviews(Long planId, boolean maskSelf) {
        LoginUser user = requireLogin();
        IdpPlan plan = requirePlan(planId);
        int viewerRole = viewerRoleOf(plan, user);
        requireReadable(plan, user);

        IdpReviewVO.ReviewsView view = new IdpReviewVO.ReviewsView();
        view.setPlanId(planId);
        view.setViewerRole(viewerRole);
        view.setMaskSelf(maskSelf);
        view.setPeriods(buildPeriodReviews(plan, user, viewerRole, maskSelf));
        return view;
    }

    /** 查看者角色：1 本人 / 2 上级 / 3 责任人 / 4 HR/维度管理员（可能同时多角色，本人 > 上级 > 责任人 > HR） */
    private int viewerRoleOf(IdpPlan plan, LoginUser user) {
        long uid = user.resourceId();
        if (uid == plan.getResourceId()) {
            return 1;
        }
        if (uid == plan.getLeaderResourceId()) {
            return 2;
        }
        if (isOwnerOfPlan(plan.getId(), uid)) {
            return 3;
        }
        return 4;
    }

    /** 该计划的批次任务 owner_ids 是否含 uid */
    private boolean isOwnerOfPlan(Long planId, long uid) {
        String ownerExpr = IdpOwnerIds.stripBracketsExpr("owner_ids");
        List<String> patterns = IdpOwnerIds.likePatterns(uid);
        Integer cnt = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_task WHERE plan_id = ?"
                        + " AND (" + ownerExpr + " LIKE ? OR " + ownerExpr + " LIKE ?"
                        + " OR " + ownerExpr + " LIKE ?)",
                Integer.class,
                new Object[]{planId, patterns.get(0), patterns.get(1), patterns.get(2)});
        return cnt != null && cnt > 0;
    }

    /**
     * 按区间分组装复盘记录：区间行 + 批次统计 + 本人复盘 + 责任人评价。
     * <p>姓名脱敏规则：本人看责任人 → 「责任人1/责任人2」（序号按提交顺序）；
     * 责任人看他人评价 → 同样脱敏，只有自己的那条给真名；上级/HR → 真名。</p>
     */
    private List<IdpReviewVO.PeriodReviews> buildPeriodReviews(IdpPlan plan, LoginUser user, int viewerRole,
                                                               boolean maskSelf) {
        Long planId = plan.getId();
        List<IdpReviewPeriod> periods = periodMapper.selectList(
                new LambdaQueryWrapper<IdpReviewPeriod>()
                        .eq(IdpReviewPeriod::getPlanId, planId)
                        .orderByAsc(IdpReviewPeriod::getPeriodNo));
        LocalDate today = LocalDate.now();

        // 批次统计：区间 → [total, done]
        Map<Long, int[]> stats = new HashMap<>();
        jdbc.query("SELECT period_id, COUNT(*) AS total,"
                        + " SUM(CASE WHEN status IN (" + T_DONE + "," + T_DONE_LATE + ") THEN 1 ELSE 0 END) AS done"
                        + " FROM uf_idp_task WHERE plan_id = ? GROUP BY period_id", rs -> {
                    stats.put(rs.getLong("period_id"), new int[]{rs.getInt("total"), rs.getInt("done")});
                }, planId);

        // 复盘头按区间归组
        List<IdpReview> heads = reviewMapper.selectList(new LambdaQueryWrapper<IdpReview>()
                .eq(IdpReview::getPlanId, planId)
                .orderByAsc(IdpReview::getSubmitTime));
        Map<Long, List<IdpReview>> byPeriod = new HashMap<>();
        for (IdpReview head : heads) {
            byPeriod.computeIfAbsent(head.getPeriodId(), k -> new ArrayList<>()).add(head);
        }
        // 逐任务行一次取全，按 reviewId 归组
        Map<Long, List<IdpReviewItem>> itemsByReview = new HashMap<>();
        if (!heads.isEmpty()) {
            for (IdpReviewItem item : reviewItemMapper.selectList(
                    new LambdaQueryWrapper<IdpReviewItem>()
                            .in(IdpReviewItem::getReviewId,
                                    heads.stream().map(IdpReview::getId).toList()))) {
                itemsByReview.computeIfAbsent(item.getReviewId(), k -> new ArrayList<>()).add(item);
            }
        }
        Long currentPeriodId = currentPeriodOf(plan, periods, today);

        // 批次任务快照：区间 → 任务列表（执行跟踪块状展示数据源；任务不结转，全计划一份按 initial period 归组）
        Map<Long, List<IdpTask>> tasksByPeriod = new HashMap<>();
        List<IdpTask> allTasks = taskMapper.selectList(new LambdaQueryWrapper<IdpTask>()
                .eq(IdpTask::getPlanId, planId).orderByAsc(IdpTask::getSort));
        for (IdpTask task : allTasks) {
            tasksByPeriod.computeIfAbsent(task.getPeriodId(), k -> new ArrayList<>()).add(task);
        }

        Map<Long, String> nameCache = new HashMap<>();
        long uid = user.resourceId();
        // 2026-12-25 起（改名「复盘确认」）：责任人复盘确认对培养对象本人也可见——
        // 原 2026-12-15 的「本人（我的发展口径）整体隐藏」口径废除（恒 false）；
        // 任务责任人栏 *** 打码走 maskOwners，两语义拆开、打码维持不变
        boolean hideRespForSelf = false;
        boolean maskOwners = viewerRole == V_SELF && maskSelf;

        List<IdpReviewVO.PeriodReviews> result = new ArrayList<>(periods.size());
        for (IdpReviewPeriod rp : periods) {
            IdpReviewVO.PeriodReviews row = new IdpReviewVO.PeriodReviews();
            row.setPeriodId(rp.getId());
            row.setPeriodNo(rp.getPeriodNo());
            row.setPeriodStart(rp.getPeriodStart());
            row.setPeriodEnd(rp.getPeriodEnd());
            row.setReviewDeadline(rp.getReviewDeadline());
            row.setStatus(rp.getStatus());
            row.setOverdue(overdueFlag(rp, today));
            row.setIsCurrent(rp.getId().equals(currentPeriodId));
            int[] s = stats.get(rp.getId());
            if (s != null) {
                row.setTaskTotal(s[0]);
                row.setTaskDone(s[1]);
            } else {
                row.setTaskTotal(0);
                row.setTaskDone(0);
            }

            List<IdpReview> headsOfPeriod = byPeriod.getOrDefault(rp.getId(), List.of());
            List<IdpReviewVO.ReviewHead> responsible = new ArrayList<>();
            boolean selfSubmitted = headsOfPeriod.stream()
                    .anyMatch(h -> h.getReviewerRole() == ROLE_SELF_REVIEW);
            IdpReviewVO.ReviewHead selfReview = null;
            for (IdpReview head : headsOfPeriod) {
                IdpReviewVO.ReviewHead vo = toHeadVo(head, itemsByReview.get(head.getId()), nameCache);
                if (head.getReviewerRole() == ROLE_SELF_REVIEW) {
                    row.setSelfReview(vo);
                    selfReview = vo;
                    continue;
                }
                // 评价头本身给真名即可——hideRespForSelf 时整条不下发；
                // 其他角色（上级/责任人本人/HR/菜单入口本人）恒真名
                vo.setDisplayName(realName(head.getReviewerId(), nameCache));
                if (!hideRespForSelf) {
                    responsible.add(vo);
                }
            }
            row.setResponsibleReviews(responsible);
            // 按钮标志：操作动作只在「我的发展」口径下出现（2026-12-15 定稿）——
            // 菜单「人才发展」/推送进详情是只读管理视角，复盘/评价去个人工作台做，
            // 所以 maskSelf=false 时恒 false，页面只剩「查看」。闸门用入口信号本身
            // 而非 mask（mask 只对本人视角为真，会连带杀掉责任人的评价按钮）。
            // 「复盘」只给本人（培养对象），且只落在当前节点或逾期未复盘的区间
            // （2026-12-15 定稿：未到期的未复盘区间不显示按钮，复盘按节点走）；
            // 提交接口不拦非当前区间（逾期补填等其它路径仍可用），按钮是展示约束。
            // 2026-12-16 封存定稿：计划非执行中（已结束/作废）一律不下发按钮——
            // currentPeriodOf 在非执行中已返回 null，这里显式再拦一道
            boolean planExecuting = plan.getStatus() != null
                    && plan.getStatus() == IdpPlanServiceImpl.ST_EXECUTING;
            row.setCanSelfReview(planExecuting && maskSelf
                    && viewerRole == V_SELF
                    && rp.getStatus() == P_NOT_REVIEWED && !selfSubmitted
                    && (rp.getId().equals(currentPeriodId) || row.getOverdue() != null && row.getOverdue() == 1));
            // 「评价」与查看者角色解耦（2026-12-17 用户定稿：责任人跟是不是本人/上级无关）
            // ——判据改为：该区间存在开放的评价触发批次（sql/84），本人在该批次负责的
            // 任务里还有未评的。viewerRoleOf 的优先级（本人>上级>责任人）不再挡按钮：
            // 本人/上级同时是责任人时照样可评。maskSelf 口径下才下发（与复盘按钮同款）。
            IdpEvalTrigger batch = evalTriggerOf(plan, rp.getId());
            row.setTriggerId(batch == null ? null : batch.getId());
            List<IdpReviewVO.ReviewTaskRow> evaluable = batch == null
                    ? java.util.Collections.<IdpReviewVO.ReviewTaskRow>emptyList()
                    : evaluableTasks(planId, rp.getId(), uid);
            row.setEvaluableTasks(evaluable);
            // 名下没有该批次任务的人（非责任人）不给按钮——批次对全员可见但只有
            // 责任人可评；全评过也不给（去详情页看评语）
            row.setCanEvaluate(maskSelf && batch != null && !evaluable.isEmpty()
                    && !viewerEvaluatedInBatch(planId, batch.getPeriodId(), uid));
            // 执行跟踪 = 本区间复盘涉及的批次。2026-12-16 修正：已复盘区间不再按
            // 「本区间名下的任务」过滤——任务不结转、全计划一份挂初始区间，回填区间
            // 名下没任务会过滤成空（生产计划 22 区间②③看不见复盘内容）。改为按复盘
            // 明细里实际引用的任务编号去全计划任务里取（仍走同明细去重口径）；未复盘
            // 区间维持展示当前任务集，让「接下来要做什么」有落点
            List<IdpTask> track;
            if (row.getSelfReview() != null) {
                Set<Long> reviewedTaskIds = row.getSelfReview().getItems().stream()
                        .map(IdpReviewVO.ReviewItemRow::getTaskId).collect(java.util.stream.Collectors.toSet());
                track = allTasks.stream()
                        .filter(t -> reviewedTaskIds.contains(t.getId()))
                        .collect(java.util.stream.Collectors.collectingAndThen(
                                java.util.stream.Collectors.toList(), this::dedupeByDetail));
            } else {
                track = currentTasksOf(planId, tasksByPeriod);
            }
            row.setTrackTasks(trackTasks(track,
                    row.getSelfReview(), responsible, nameCache, maskOwners));
            result.add(row);
        }
        return result;
    }

    /** 该区间是否开着评价触发批次（sql/84；模式 1 触发区间 / 模式 2 末区间） */
    private IdpEvalTrigger evalTriggerOf(IdpPlan plan, Long periodId) {
        return evalTriggerMapper.selectOne(new LambdaQueryWrapper<IdpEvalTrigger>()
                .eq(IdpEvalTrigger::getPlanId, plan.getId())
                .eq(IdpEvalTrigger::getPeriodId, periodId));
    }

    /** 查看者在某批次（按批次的 period_id 记账）里是否已提交过评价明细行 */
    private boolean viewerEvaluatedInBatch(Long planId, Long periodId, long uid) {
        Integer cnt = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_review_item i"
                        + " JOIN uf_idp_review r ON r.id = i.review_id"
                        + " WHERE r.plan_id = ? AND r.period_id = ?"
                        + " AND r.reviewer_id = ? AND r.reviewer_role = ?",
                Integer.class, planId, periodId, uid, ROLE_RESPONSIBLE);
        return cnt != null && cnt > 0;
    }

    /** 逾期标记：提交过的用库里的 overdue 值；未提交的拿今天 vs 截止实时算（0/1） */
    private Integer overdueFlag(IdpReviewPeriod rp, LocalDate today) {        if (rp.getOverdue() != null) {
            return rp.getOverdue();
        }
        if (rp.getStatus() == P_REVIEWED) {
            // 已复盘但没有 overdue 值（sql/82 前的脏数据）：按提交时间现算一次兜底
            LocalDateTime submitTime = jdbc.query(
                    "SELECT submit_time FROM uf_idp_review WHERE period_id = ? AND reviewer_role = ?"
                            + " ORDER BY submit_time",
                    rs -> rs.next() ? rs.getObject(1, LocalDateTime.class) : null,
                    rp.getId(), ROLE_SELF_REVIEW);
            if (submitTime != null) {
                return submitTime.toLocalDate().isAfter(rp.getReviewDeadline()) ? 1 : 0;
            }
            return 0;
        }
        return rp.getReviewDeadline() != null && today.isAfter(rp.getReviewDeadline()) ? 1 : 0;
    }

    /** 责任人真名（脱敏判定通过后才展示） */
    private String realName(Long reviewerId, Map<Long, String> nameCache) {
        return nameCache.computeIfAbsent(reviewerId, rid ->
                jdbc.queryForObject(
                        "SELECT lastname FROM HrmResource WHERE id = ?", String.class, rid));
    }

    /** 查看者（责任人）在本区间负责的任务（owner_ids 含本人），供评价弹窗逐条提交。
     *  任务不结转：全计划一份任务集挂初始区间，区间②③评的是同一份（2026-12-15 定稿）。 */
    private List<IdpReviewVO.ReviewTaskRow> evaluableTasks(Long planId, Long periodId, long uid) {
        List<IdpTask> tasks = taskMapper.selectList(new LambdaQueryWrapper<IdpTask>()
                .eq(IdpTask::getPlanId, planId)
                .eq(IdpTask::getPeriodId, periodId)
                .orderByAsc(IdpTask::getSort));
        if (tasks.isEmpty()) {
            tasks = currentTaskSetBySql(planId);
        }
        return tasks.stream()
                .filter(t -> {
                    try {
                        return IdpOwnerIds.parse(t.getOwnerIds()).contains(uid);
                    } catch (Exception e) {
                        // 历史脏数据按无此责任人处理，与读侧宽容一致
                        return false;
                    }
                })
                .map(t -> {
                    IdpReviewVO.ReviewTaskRow row = new IdpReviewVO.ReviewTaskRow();
                    row.setTaskId(t.getId());
                    row.setDetailId(t.getDetailId());
                    row.setItemName(t.getItemName());
                    row.setCategory(t.getCategory());
                    row.setContent(t.getContent());
                    row.setMeasure(t.getMeasure());
                    row.setStatus(t.getStatus());
                    row.setPlanDueDate(t.getPlanDueDate());
                    row.setFinishDate(t.getFinishDate());
                    return row;
                }).toList();
    }

    /**
     * 执行跟踪块状展示行：区间任务快照全量 + 本人/责任人复盘填写。
     * <p>2026-12-25 起：责任人评价（复盘确认）对本人也下发（2026-12-15 的隐藏口径废除）；
     * owners（任务责任人栏）本人视角仍显示 ***（2026-12-15 业务方要求），其他角色真名。</p>
     */
    private List<IdpReviewVO.TrackTaskRow> trackTasks(List<IdpTask> tasks,
                                                      IdpReviewVO.ReviewHead selfReview,
                                                      List<IdpReviewVO.ReviewHead> responsible,
                                                      Map<Long, String> nameCache,
                                                      boolean maskOwners) {
        if (tasks.isEmpty()) {
            return List.of();
        }
        // 本人复盘：taskId → result/comment
        Map<Long, Integer> selfResults = new HashMap<>();
        Map<Long, String> selfComments = new HashMap<>();
        if (selfReview != null) {
            for (IdpReviewVO.ReviewItemRow item : selfReview.getItems()) {
                selfResults.put(item.getTaskId(), item.getResult());
                selfComments.put(item.getTaskId(), item.getComment());
            }
        }
        // 责任人评价：reviewId → 评价人展示名（已按查看者脱敏过的 displayName）；
        // taskId → (reviewId → comment)
        Map<Long, String> reviewerNames = new HashMap<>();
        for (IdpReviewVO.ReviewHead head : responsible) {
            reviewerNames.put(head.getReviewId(), head.getDisplayName());
        }
        Map<Long, Map<Long, String>> respComments = new HashMap<>();
        for (IdpReviewVO.ReviewHead head : responsible) {
            for (IdpReviewVO.ReviewItemRow item : head.getItems()) {
                String comment = item.getComment();
                if (comment != null && !comment.isBlank()) {
                    respComments.computeIfAbsent(item.getTaskId(), k -> new HashMap<>())
                            .put(head.getReviewId(), comment);
                }
            }
        }
        // 责任人脱敏（2026-12-15 定稿）：本人视角一律显示 ***，不区分人
        List<IdpReviewVO.TrackTaskRow> result = new ArrayList<>(tasks.size());
        for (IdpTask task : tasks) {
            IdpReviewVO.TrackTaskRow row = new IdpReviewVO.TrackTaskRow();
            row.setTaskId(task.getId());
            row.setItemName(task.getItemName());
            row.setCategory(task.getCategory());
            row.setContent(task.getContent());
            row.setMeasure(task.getMeasure());
            row.setPlanDueDate(task.getPlanDueDate());
            row.setStatus(task.getStatus());
            row.setFinishDate(task.getFinishDate());
            List<String> owners = new ArrayList<>();
            try {
                for (Long ownerId : IdpOwnerIds.parse(task.getOwnerIds())) {
                    owners.add(maskOwners ? "***" : realName(ownerId, nameCache));
                }
            } catch (Exception e) {
                // 历史脏数据：责任人栏留空，与读侧宽容一致
            }
            row.setOwners(owners);
            Integer selfResult = selfResults.get(task.getId());
            row.setSelfResult(selfResult);
            row.setSelfComment(selfComments.get(task.getId()));
            row.setResponsibleComments(
                    respComments.getOrDefault(task.getId(), Map.of()));
            result.add(row);
        }
        return result;
    }

    private IdpReviewVO.ReviewHead toHeadVo(IdpReview head, List<IdpReviewItem> items,
                                            Map<Long, String> nameCache) {
        IdpReviewVO.ReviewHead vo = new IdpReviewVO.ReviewHead();
        vo.setReviewId(head.getId());
        vo.setReviewerId(head.getReviewerId());
        vo.setReviewerRole(head.getReviewerRole());
        vo.setContent(head.getContent());
        vo.setSubmitTime(head.getSubmitTime());
        vo.setReviewerName(realName(head.getReviewerId(), nameCache));
        List<IdpReviewVO.ReviewItemRow> rows = new ArrayList<>();
        if (items != null) {
            for (IdpReviewItem item : items) {
                IdpReviewVO.ReviewItemRow row = new IdpReviewVO.ReviewItemRow();
                row.setTaskId(item.getTaskId());
                row.setResult(item.getResult());
                row.setComment(item.getComment());
                rows.add(row);
            }
        }
        vo.setItems(rows);
        return vo;
    }

    /**
     * 当前任务集（任务不结转，2026-12-15）：全计划一份任务集挂初始区间，未完成（0/2）即当前任务。
     * 复盘填写页与执行跟踪的「接下来要做什么」同源；按区间查批次时（区间②③无自己的批次）
     * 回退到这份当前任务集。
     * <p>2026-12-15 去重：sql/82 前的结转副本与原件共存时（如明细 id=11 有挂区间①的
     * 原件和挂区间②的结转副本），同一明细的未完成行只留最新的那条——按 detail_id
     * 分组取 id 最大（= 最近一次结转出来的副本），避免填写页/执行跟踪同一能力项出两行。</p>
     */
    private List<IdpTask> currentTasksOf(Long planId, Map<Long, List<IdpTask>> tasksByPeriod) {
        List<IdpTask> open = tasksByPeriod.values().stream().flatMap(List::stream)
                .filter(t -> t.getStatus() == null
                        || t.getStatus() == T_IN_PROGRESS || t.getStatus() == T_OVERDUE)
                .sorted(java.util.Comparator.comparing(IdpTask::getSort))
                .toList();
        return dedupeByDetail(open);
    }

    /** 同明细多行只留 id 最大的一条（结转副本 id 总比原件大，取最大=最新），输入须已按 sort 排序 */
    private List<IdpTask> dedupeByDetail(List<IdpTask> tasks) {
        Map<Long, IdpTask> latestByDetail = new LinkedHashMap<>();
        for (IdpTask t : tasks) {
            if (t.getDetailId() == null) {
                latestByDetail.put(t.getId(), t); // 无明细归属的孤儿行各自独立
            } else {
                latestByDetail.merge(t.getDetailId(), t,
                        (old, cur) -> cur.getId() > old.getId() ? cur : old);
            }
        }
        return new ArrayList<>(latestByDetail.values());
    }

    /**
     * SQL 侧取当前任务集（提交校验/评价路由等不能走 mapper 缓存的场景），与
     * {@link #currentTasksOf} 同口径：未完成 + 同明细去重（留最新副本）。
     */
    private List<IdpTask> currentTaskSetBySql(Long planId) {
        List<IdpTask> open = jdbc.query(
                "SELECT * FROM uf_idp_task WHERE plan_id = ? AND status IN (?, ?) ORDER BY sort",
                new org.springframework.jdbc.core.BeanPropertyRowMapper<>(IdpTask.class),
                planId, T_IN_PROGRESS, T_OVERDUE);
        return dedupeByDetail(open);
    }

    // ================================================================ 当前复盘节点（日期+状态）

    /**
     * 当前复盘节点：日期命中且未复盘 → 它；已复盘 → 往后第一个未复盘；
     * 日期未命中（未开始/已过末尾）→ 第一个未复盘（先补最老的欠账）；
     * 全部已复盘 → null。
     */
    private Long currentPeriodOf(IdpPlan plan, List<IdpReviewPeriod> periods, LocalDate today) {
        if (plan.getStatus() == null || plan.getStatus() != IdpPlanServiceImpl.ST_EXECUTING) {
            return null; // 只有执行中的计划有「当前节点」；已结束的没有
        }
        // 日期命中的区间
        IdpReviewPeriod hit = null;
        for (IdpReviewPeriod rp : periods) {
            if (!today.isBefore(rp.getPeriodStart()) && !today.isAfter(rp.getPeriodEnd())) {
                hit = rp;
                break;
            }
        }
        if (hit != null) {
            if (hit.getStatus() == P_NOT_REVIEWED) {
                return hit.getId();
            }
            // 命中的已复盘 → 往后第一个未复盘
            for (IdpReviewPeriod rp : periods) {
                if (rp.getPeriodNo() > hit.getPeriodNo() && rp.getStatus() == P_NOT_REVIEWED) {
                    return rp.getId();
                }
            }
            return null;
        }
        // 未命中：今天在计划周期之前或之后 → 第一个未复盘
        for (IdpReviewPeriod rp : periods) {
            if (rp.getStatus() == P_NOT_REVIEWED) {
                return rp.getId();
            }
        }
        return null;
    }

    // ================================================================ 接口 12 前置：填写页数据

    @Override
    public IdpReviewVO.ReviewFillView reviewFill(Long planId, Long periodId) {
        LoginUser user = requireLogin();
        IdpPlan plan = requirePlan(planId);
        requireSelf(plan, user, "查看复盘填写页");

        IdpReviewPeriod period;
        if (periodId != null) {
            // 指定区间：回看已复盘（只读）或填未复盘区间（含逾期补填）
            period = periodMapper.selectOne(new LambdaQueryWrapper<IdpReviewPeriod>()
                    .eq(IdpReviewPeriod::getId, periodId)
                    .eq(IdpReviewPeriod::getPlanId, planId));
            if (period == null) {
                throw new BusinessException(IdpPlanServiceImpl.ERR_NOT_FOUND, "复盘区间不存在");
            }
        } else {
            // 不指定：当前复盘节点（日期+状态实时算）
            List<IdpReviewPeriod> periods = periodMapper.selectList(
                    new LambdaQueryWrapper<IdpReviewPeriod>()
                            .eq(IdpReviewPeriod::getPlanId, planId)
                            .orderByAsc(IdpReviewPeriod::getPeriodNo));
            Long currentId = currentPeriodOf(plan, periods, LocalDate.now());
            if (currentId == null) {
                throw new BusinessException(IdpPlanServiceImpl.ERR_STATE_ILLEGAL,
                        "没有可复盘的区间（全部已复盘）");
            }
            period = periodMapper.selectById(currentId);
        }

        IdpReviewVO.ReviewFillView vo = new IdpReviewVO.ReviewFillView();
        vo.setPlanId(planId);
        vo.setPeriodId(period.getId());
        vo.setPeriodNo(period.getPeriodNo());
        vo.setPeriodStart(period.getPeriodStart());
        vo.setPeriodEnd(period.getPeriodEnd());
        vo.setReviewDeadline(period.getReviewDeadline());
        vo.setPeriodStatus(period.getStatus());
        vo.setSubmitted(period.getStatus() == P_REVIEWED);
        // 填写任务集 = 本区间批次；区间②③没有自己的批次（任务不结转，全计划一份挂初始区间）
        // → 回退到当前任务集（未完成的任务），与「填逾期的复盘用上个复盘剩下的任务」同口径
        List<IdpTask> fillTasks = taskMapper.selectList(new LambdaQueryWrapper<IdpTask>()
                .eq(IdpTask::getPlanId, planId)
                .eq(IdpTask::getPeriodId, period.getId())
                .orderByAsc(IdpTask::getSort));
        if (fillTasks.isEmpty() && period.getStatus() == P_NOT_REVIEWED) {
            fillTasks = currentTaskSetBySql(planId);
        }
        vo.setTasks(fillTasks.stream().map(t -> {
                    IdpReviewVO.ReviewTaskRow row = new IdpReviewVO.ReviewTaskRow();
                    row.setTaskId(t.getId());
                    row.setDetailId(t.getDetailId());
                    row.setItemName(t.getItemName());
                    row.setCategory(t.getCategory());
                    row.setContent(t.getContent());
                    row.setMeasure(t.getMeasure());
                    row.setStatus(t.getStatus());
                    row.setPlanDueDate(t.getPlanDueDate());
                    row.setFinishDate(t.getFinishDate());
                    return row;
                }).toList());
        return vo;
    }

    // ================================================================ 接口 12：区间复盘

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void submitSelfReview(Long planId, IdpReviewDTO.SelfReviewRequest req) {
        LoginUser user = requireLogin();
        IdpPlan plan = requirePlan(planId);
        requireSelf(plan, user, "提交复盘");
        // 状态判断不看 selectById：同事务里 MyBatis 一级缓存会回放旧快照（第一批结论）
        Integer planStatus = jdbc.queryForObject(
                "SELECT status FROM uf_idp_plan WHERE id = ?", Integer.class, planId);
        if (planStatus == null || planStatus != IdpPlanServiceImpl.ST_EXECUTING) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_STATE_ILLEGAL,
                    "只有执行中的计划可以提交复盘");
        }

        IdpReviewPeriod period = periodMapper.selectOne(new LambdaQueryWrapper<IdpReviewPeriod>()
                .eq(IdpReviewPeriod::getId, req.getPeriodId())
                .eq(IdpReviewPeriod::getPlanId, planId));
        if (period == null) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_NOT_FOUND, "复盘区间不存在");
        }
        // 任何未复盘区间都可提交（含逾期补填；已复盘的拒绝）
        if (period.getStatus() != P_NOT_REVIEWED) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_STATE_ILLEGAL,
                    "该区间已复盘，不能重复提交");
        }

        // 填写任务集：本区间批次；区间②③没有自己的批次（任务不结转，全计划一份挂初始区间）
        // → 回退到当前任务集（未完成的任务）。用 JdbcTemplate 现查：MyBatis 一级缓存会回放旧快照
        List<IdpTask> tasks = jdbc.query(
                "SELECT * FROM uf_idp_task WHERE plan_id = ? AND period_id = ? ORDER BY sort",
                new org.springframework.jdbc.core.BeanPropertyRowMapper<>(IdpTask.class),
                planId, period.getId());
        if (tasks.isEmpty()) {
            tasks = currentTaskSetBySql(planId);
        }
        if (tasks.isEmpty()) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_STATE_ILLEGAL, "该计划没有待跟进的任务");
        }
        Map<Long, IdpReviewDTO.SelfReviewItem> filled = new HashMap<>();
        for (IdpReviewDTO.SelfReviewItem item : req.getItems()) {
            if (item.getResult() == null
                    || (item.getResult() != T_IN_PROGRESS && item.getResult() != T_DONE)) {
                throw new BusinessException(400, "完成状态只允许 0 进行中 / 1 完成");
            }
            filled.put(item.getTaskId(), item);
        }
        if (filled.size() != req.getItems().size()) {
            throw new BusinessException(400, "复盘明细有重复任务");
        }
        for (IdpTask task : tasks) {
            if (!filled.containsKey(task.getId())) {
                throw new BusinessException(400, "本区间批次任务还有未复盘的条目（任务 "
                        + task.getItemName() + "），请逐条填写");
            }
        }

        // ① 复盘头 + 逐任务行（result 存本人原始两态填写，不污染逾期判定）
        IdpReview review = new IdpReview();
        review.setDimensionId(plan.getDimensionId());
        review.setPlanId(planId);
        review.setPeriodId(period.getId());
        review.setReviewerId(user.resourceId());
        review.setReviewerRole(ROLE_SELF_REVIEW);
        review.setContent(req.getContent());
        LocalDateTime now = LocalDateTime.now();
        review.setSubmitTime(now);
        try {
            reviewMapper.insert(review);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_DUPLICATE, "该区间已提交过复盘");
        }
        LocalDate today = LocalDate.now();
        for (IdpTask task : tasks) {
            IdpReviewDTO.SelfReviewItem item = filled.get(task.getId());
            IdpReviewItem row = new IdpReviewItem();
            row.setDimensionId(plan.getDimensionId());
            row.setReviewId(review.getId());
            row.setTaskId(task.getId());
            row.setResult(item.getResult());
            row.setComment(item.getComment());
            reviewItemMapper.insert(row);
        }

        // ② 批次任务状态：按填写 + 日期自动判逾期态（Q9：2/3 不由人选）。
        //    标完成 → 今天 > plan_due_date 即逾期完成（3），否则已完成（1）；
        //    进行中 → 保持 0（2 已逾期由 S3 逾期扫描置，这里不抢）。
        for (IdpTask task : tasks) {
            IdpReviewDTO.SelfReviewItem item = filled.get(task.getId());
            if (item.getResult() == T_DONE) {
                // plan_due_date 用 JdbcTemplate 现查：MyBatis 一级缓存会回放提交前的旧行
                LocalDate due = jdbc.queryForObject(
                        "SELECT plan_due_date FROM uf_idp_task WHERE id = ?",
                        LocalDate.class, task.getId());
                int newStatus = due != null && today.isAfter(due)
                        ? T_DONE_LATE : T_DONE;
                jdbc.update("UPDATE uf_idp_task SET status = ?, finish_date = ?,"
                                + " status_source = 0, status_time = SYSDATETIME()"
                                + " WHERE id = ? AND status NOT IN (?, ?)",
                        newStatus, today, task.getId(), T_DONE, T_DONE_LATE);
            }
        }

        // ③④ 顺序说明：先把本区间置已复盘，再按「已复盘区间数」现算总进度——
        //    旧 done+1 累加在重复提交/回滚窗口下会虚增（2026-12-29 修：王国栋计划被同一区间
        //    连提 6 次，进度累到 9/12 而真实复盘只有 3 期）。现算含本区间，天然幂等。
        jdbc.update("UPDATE uf_idp_review_period SET status = ?, overdue = ? WHERE id = ? AND status = ?",
                P_REVIEWED,
                period.getReviewDeadline() != null
                        && now.toLocalDate().isAfter(period.getReviewDeadline()) ? 1 : 0,
                period.getId(), P_NOT_REVIEWED);

        int total = plan.getTotalPeriodCount() == null ? 0 : plan.getTotalPeriodCount();
        Integer reviewed = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_review_period WHERE plan_id = ? AND status = ?",
                Integer.class, planId, P_REVIEWED);
        int newDone = reviewed == null ? 0 : reviewed;
        BigDecimal progress = total > 0
                ? BigDecimal.valueOf(newDone * 100L).divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        jdbc.update("UPDATE uf_idp_plan SET done_period_count = ?, total_progress = ?,"
                        + " update_time = SYSDATETIME() WHERE id = ?", newDone, progress, planId);

        // ⑤ 结束判定：末区间复盘 = 周期到（end_type=1）；
        //    全部批次任务完成 = 提前完成（end_type=2）
        List<IdpReviewPeriod> allPeriods = periodMapper.selectList(
                new LambdaQueryWrapper<IdpReviewPeriod>()
                        .eq(IdpReviewPeriod::getPlanId, planId)
                        .orderByAsc(IdpReviewPeriod::getPeriodNo));
        boolean lastInterval = period.getPeriodNo() >= allPeriods.get(allPeriods.size() - 1).getPeriodNo();
        boolean allTasksDone = countOpenTasks(planId) == 0;
        if (lastInterval) {
            finishPlan(planId, 1, user.resourceId());
        } else if (allTasksDone) {
            finishPlan(planId, 2, user.resourceId());
        }

        // ⑥ 模式 1「每次复盘」：按时提交（overdue=0）才开一轮评价批次（2026-12-17 用户定稿：
        //    逾期补填不触发——逾期本身已是惩罚，不再欠责任人一轮评价）
        boolean onTime = period.getReviewDeadline() == null
                || !now.toLocalDate().isAfter(period.getReviewDeadline());
        IdpEvalTrigger evalTrigger = null;
        if (onTime && plan.getEvalMode() != null
                && plan.getEvalMode() == EVAL_MODE_PER_REVIEW) {
            evalTrigger = createEvalTrigger(plan, period.getId(), EVAL_MODE_PER_REVIEW);
        }

        writeLog(planId, "区间复盘", user.resourceId(),
                "区间 " + period.getPeriodNo() + "（" + period.getPeriodStart()
                        + " ~ " + period.getPeriodEnd() + "）复盘提交：完成 "
                        + filled.values().stream().filter(i -> i.getResult() == T_DONE).count()
                        + " / 共 " + tasks.size() + " 条"
                        + (onTime ? "" : "，逾期提交")
                        + (lastInterval ? "，末区间复盘完成，计划结束（周期到）"
                        : allTasksDone ? "，全部批次任务完成，计划提前结束" : ""));

        // ⑦ 通知责任人：本次复盘开了评价批次才通知；模式 1 逾期提交不开批次也不通知
        if (onTime && plan.getEvalMode() != null
                && plan.getEvalMode() == EVAL_MODE_PER_REVIEW) {
            notifyResponsiblesEvalTrigger(plan, evalTrigger.getId(),
                    "区间 " + period.getPeriodNo() + "（"
                            + period.getPeriodStart() + " ~ " + period.getPeriodEnd()
                            + "）已复盘");
        }
    }

    /**
     * 建评价触发批次（sql/84）。UNIQUE(plan_id, period_id, mode) 兜底并发，
     * 撞唯一索引按已建处理——评价批次是「开放状态」不是「业务行」，重复无害。
     */
    private IdpEvalTrigger createEvalTrigger(IdpPlan plan, Long periodId, int mode) {
        IdpEvalTrigger trigger = new IdpEvalTrigger();
        trigger.setDimensionId(plan.getDimensionId());
        trigger.setPlanId(plan.getId());
        trigger.setMode(mode);
        trigger.setPeriodId(periodId);
        trigger.setTriggerTime(LocalDateTime.now());
        try {
            evalTriggerMapper.insert(trigger);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            return evalTriggerMapper.selectOne(new LambdaQueryWrapper<IdpEvalTrigger>()
                    .eq(IdpEvalTrigger::getPlanId, plan.getId())
                    .eq(IdpEvalTrigger::getPeriodId, periodId)
                    .eq(IdpEvalTrigger::getMode, mode));
        }
        return trigger;
    }

    /**
     * 执行中计划的全库未完成任务数（提前完成判据的「全部批次任务完成」）。
     * 与当前任务集同口径：同明细多副本时只看最新副本，老副本未完成不阻塞提前完成。
     */
    private int countOpenTasks(Long planId) {
        Integer open = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_task t WHERE t.plan_id = ? AND t.status NOT IN (?, ?)"
                        + " AND NOT EXISTS (SELECT 1 FROM uf_idp_task t2 WHERE t2.plan_id = t.plan_id"
                        + " AND ((t.detail_id IS NOT NULL AND t2.detail_id = t.detail_id)"
                        + " OR (t.detail_id IS NULL AND t2.detail_id IS NULL)) AND t2.id > t.id)",
                Integer.class, planId, T_DONE, T_DONE_LATE);
        return open == null ? 0 : open;
    }

    /** T4：3→4 幂等结束（条件更新兜底并发）；提前完成=2 / 周期到=1 */
    private void finishPlan(Long planId, int endType, Long actorId) {
        int updated = jdbc.update(
                "UPDATE uf_idp_plan SET status = 4, end_type = ?,"
                        + " finish_time = SYSDATETIME(), update_time = SYSDATETIME()"
                        + " WHERE id = ? AND status = 3", endType, planId);
        if (updated > 0) {
            writeLog(planId, "计划结束", actorId,
                    endType == 1 ? "末区间复盘完成，计划结束（周期到）" : "全部批次任务完成，计划提前结束");
            // 模式 2「复盘结束后评价」：自然结束开一轮评价批次（manual finish 在 planService.finish 触发）
            IdpPlan plan = planMapper.selectById(planId);
            if (plan != null && plan.getEvalMode() != null
                    && plan.getEvalMode() == EVAL_MODE_AFTER_REVIEW) {
                Long lastPeriodId = jdbc.query(
                        "SELECT TOP 1 id FROM uf_idp_review_period WHERE plan_id = ?"
                                + " ORDER BY period_no DESC",
                        rs -> rs.next() ? rs.getLong(1) : null, planId);
                if (lastPeriodId != null) {
                    IdpEvalTrigger evalTrigger =
                            createEvalTrigger(plan, lastPeriodId, EVAL_MODE_AFTER_REVIEW);
                    notifyResponsiblesEvalTrigger(plan, evalTrigger.getId(), "计划已结束");
                }
            }
        }
    }

    // ================================================================ 接口 13：我负责的任务

    @Override
    public List<IdpReviewVO.ResponsibleTaskRow> responsibleTasks() {
        LoginUser user = requireLogin();
        long uid = user.resourceId();
        List<String> ownerLike = IdpOwnerIds.likePatterns(uid);
        String ownerExpr = IdpOwnerIds.stripBracketsExpr("t.owner_ids");

        // 路由按评价触发批次（sql/84）：一张批次开一轮评价——
        //   模式 1 每次复盘：一个按时提交的区间开一轮（period_id=触发区间），
        //     任务集 = 全计划任务集（任务不结转，责任人评的是他负责的全部任务）；
        //   模式 2 复盘结束后：计划结束时开一轮（period_id=末区间），同样是全计划任务集。
        // 已结束计划也返回（评价与封存解耦 2026-12-17：结束后评价仍可提交）。
        // 区间号/起止仅作展示（批次页头显示「区间 N」），不再是开放判据。
        record TaskCtx(long taskId, long planId, String planName, long resourceId,
                       long triggerId, int mode, long periodId, int periodNo,
                       LocalDate periodStart, LocalDate periodEnd, LocalDateTime triggerTime) {
        }
        List<TaskCtx> rows = jdbc.query(
                "SELECT t.id AS task_id, t.plan_id, p.plan_name, p.resource_id,"
                        + " g.id AS trigger_id, g.mode, g.period_id, g.trigger_time,"
                        + " r.period_no, r.period_start, r.period_end"
                        + " FROM uf_idp_eval_trigger g"
                        + " JOIN uf_idp_plan p ON p.id = g.plan_id"
                        + " JOIN uf_idp_review_period r ON r.id = g.period_id"
                        + " CROSS JOIN uf_idp_task t"
                        + " WHERE g.plan_id = p.id"
                        + " AND (" + ownerExpr + " LIKE ? OR " + ownerExpr + " LIKE ?"
                        + " OR " + ownerExpr + " LIKE ?)"
                        + " AND p.status IN (3, 4) AND p.deleted = 0"
                        + " AND t.plan_id = p.id"
                        + " ORDER BY g.trigger_time DESC, t.sort",
                (rs, i) -> new TaskCtx(rs.getLong("task_id"), rs.getLong("plan_id"),
                        rs.getString("plan_name"), rs.getLong("resource_id"),
                        rs.getLong("trigger_id"), rs.getInt("mode"),
                        rs.getLong("period_id"), rs.getInt("period_no"),
                        rs.getObject("period_start", LocalDate.class),
                        rs.getObject("period_end", LocalDate.class),
                        rs.getObject("trigger_time", LocalDateTime.class)),
                ownerLike.toArray());
        if (rows.isEmpty()) {
            return List.of();
        }

        // 已评判定（按触发批次）：本人在该批次提交过的评价明细行（评价头 period_id=批次
        // 的 period_id）——行存在=该任务在该批次真的评过；跨批次可再评（同任务）。
        // 顺带取回本人评语，供已评只读展示。
        Map<String, String> evaluatedComments = new HashMap<>();
        List<Long> planIds = rows.stream().map(TaskCtx::planId).distinct().toList();
        List<Object> evalArgs = new ArrayList<>(List.of(ROLE_RESPONSIBLE, uid));
        evalArgs.addAll(planIds);
        jdbc.query("SELECT r.plan_id, r.period_id, i.task_id, i.comment FROM uf_idp_review r"
                        + " JOIN uf_idp_review_item i ON i.review_id = r.id"
                        + " WHERE r.reviewer_role = ? AND r.reviewer_id = ? AND r.plan_id IN ("
                        + joinPlaceholders(planIds.size()) + ")",
                rs -> {
                    evaluatedComments.put(rs.getLong("plan_id") + ":" + rs.getLong("period_id")
                                    + ":" + rs.getLong("task_id"),
                            rs.getString("comment"));
                },
                evalArgs.toArray());

        Map<Long, String> nameCache = new HashMap<>();
        List<IdpReviewVO.ResponsibleTaskRow> result = new ArrayList<>(rows.size());
        // 任务内容快照一次取全（LIKE 已筛出 taskId，回表按 id 取快照字段）
        // 2026-12-19：待评价只跟人有关——不按浏览器当前维度过滤（与上面的手写 SQL 同口径），
        // 否则当前维度与计划维度不一致时任务取不回来，评价页整行被跳过
        List<Long> taskIds = rows.stream().map(TaskCtx::taskId).distinct().toList();
        Map<Long, IdpTask> tasksById = new HashMap<>();
        List<Object> taskArgs = new ArrayList<>(taskIds);
        for (IdpTask t : jdbc.query(
                "SELECT * FROM uf_idp_task WHERE id IN (" + joinPlaceholders(taskIds.size()) + ")",
                new org.springframework.jdbc.core.BeanPropertyRowMapper<>(IdpTask.class),
                taskArgs.toArray())) {
            tasksById.put(t.getId(), t);
        }
        for (TaskCtx ctx : rows) {
            IdpTask task = tasksById.get(ctx.taskId());
            if (task == null) {
                continue;
            }
            IdpReviewVO.ResponsibleTaskRow row = new IdpReviewVO.ResponsibleTaskRow();
            row.setTaskId(task.getId());
            row.setPlanId(ctx.planId());
            row.setPlanName(ctx.planName());
            row.setResourceId(ctx.resourceId());
            row.setResourceName(nameCache.computeIfAbsent(ctx.resourceId(), rid ->
                    jdbc.queryForObject(
                            "SELECT lastname FROM HrmResource WHERE id = ?", String.class, rid)));
            row.setTriggerId(ctx.triggerId());
            row.setEvalMode(ctx.mode());
            row.setPeriodId(ctx.periodId());
            row.setPeriodNo(ctx.periodNo());
            row.setPeriodStart(ctx.periodStart());
            row.setPeriodEnd(ctx.periodEnd());
            row.setItemName(task.getItemName());
            row.setCategory(task.getCategory());
            row.setContent(task.getContent());
            row.setMeasure(task.getMeasure());
            row.setPlanDueDate(task.getPlanDueDate());
            row.setFinishDate(task.getFinishDate());
            row.setStatus(task.getStatus());
            String key = ctx.planId() + ":" + ctx.periodId() + ":" + ctx.taskId();
            row.setEvaluated(evaluatedComments.containsKey(key));
            row.setMyComment(evaluatedComments.get(key));
            result.add(row);
        }
        return result;
    }

    // ================================================================ 接口 14：责任人评价

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void submitResponsibleReview(IdpReviewDTO.ResponsibleReviewRequest req) {
        LoginUser user = requireLogin();
        long uid = user.resourceId();

        IdpPlan plan = requirePlan(req.getPlanId());
        // 评价批次必须存在（sql/84）：一次触发=一轮评价；批次是开放的唯一凭据。
        // 计划结束也放行（评价与封存解耦 2026-12-17：结束只是主流程收口，
        // 评价是附加操作，提交过就不允许改）。
        IdpEvalTrigger trigger = evalTriggerMapper.selectOne(new LambdaQueryWrapper<IdpEvalTrigger>()
                .eq(IdpEvalTrigger::getId, req.getTriggerId())
                .eq(IdpEvalTrigger::getPlanId, plan.getId()));
        if (trigger == null) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_STATE_ILLEGAL,
                    "复盘确认批次不存在或已失效");
        }
        IdpReviewPeriod period = periodMapper.selectById(trigger.getPeriodId());
        if (period == null) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_NOT_FOUND, "复盘区间不存在");
        }

        // 评价对象必须是本计划的任务（任务不结转，全计划一份任务集）
        // 且 owner_ids 含本人（越权 40903）
        List<IdpReviewDTO.ResponsibleReviewItem> items = req.getItems();
        List<Long> taskIds = items.stream().map(IdpReviewDTO.ResponsibleReviewItem::getTaskId).toList();
        List<Long> distinctTaskIds = taskIds.stream().distinct().toList();
        List<String> ownerLike = IdpOwnerIds.likePatterns(uid);
        String ownerExpr = IdpOwnerIds.stripBracketsExpr("owner_ids");
        List<Object> ownedArgs = new ArrayList<>(List.of(plan.getId()));
        ownedArgs.addAll(distinctTaskIds);
        ownedArgs.addAll(ownerLike);
        Integer owned = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_task WHERE plan_id = ?"
                        + " AND id IN (" + joinPlaceholders(distinctTaskIds.size()) + ")"
                        + " AND (" + ownerExpr + " LIKE ? OR " + ownerExpr + " LIKE ?"
                        + " OR " + ownerExpr + " LIKE ?)",
                Integer.class, ownedArgs.toArray());
        if (owned == null || owned != distinctTaskIds.size()) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_FORBIDDEN,
                    "确认列表里含非本人负责的任务");
        }

        // 本批次已评过（明细行存在）的任务不允许再评——评价头 period_id=批次 period_id，
        // 同任务跨批次可再评（新批次=新一轮评价）；明细行唯一索引兜底并发。
        // 提交过就不允许改（2026-12-17 用户定稿：一旦提交后不允许再修改）。
        List<Object> doneArgs = new ArrayList<>(List.of(plan.getId(), period.getId(), uid, ROLE_RESPONSIBLE));
        doneArgs.addAll(distinctTaskIds);
        Integer alreadyDone = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_review_item i"
                        + " JOIN uf_idp_review r ON r.id = i.review_id"
                        + " WHERE r.plan_id = ? AND r.period_id = ?"
                        + " AND r.reviewer_id = ? AND r.reviewer_role = ?"
                        + " AND i.task_id IN (" + joinPlaceholders(distinctTaskIds.size()) + ")",
                Integer.class, doneArgs.toArray());
        if (alreadyDone != null && alreadyDone > 0) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_DUPLICATE,
                    "所选任务中有已确认过的，请刷新后只确认未确认的任务");
        }

        IdpReview review = new IdpReview();
        review.setDimensionId(plan.getDimensionId());
        review.setPlanId(plan.getId());
        review.setPeriodId(period.getId());
        review.setReviewerId(uid);
        review.setReviewerRole(ROLE_RESPONSIBLE);
        review.setContent(null);
        review.setSubmitTime(LocalDateTime.now());
        reviewMapper.insert(review);
        for (IdpReviewDTO.ResponsibleReviewItem item : items) {
            IdpReviewItem row = new IdpReviewItem();
            row.setDimensionId(plan.getDimensionId());
            row.setReviewId(review.getId());
            row.setTaskId(item.getTaskId());
            row.setResult(null);
            row.setComment(item.getComment());
            try {
                reviewItemMapper.insert(row);
            } catch (org.springframework.dao.DuplicateKeyException e) {
                throw new BusinessException(IdpPlanServiceImpl.ERR_DUPLICATE,
                        "所选任务中有已确认过的，请刷新后只确认未确认的任务");
            }
        }
        // log 动作名保持「责任人评价」不变（历史记录映射/查询靠它，前端 ACTION_AT 消费）
        writeLog(plan.getId(), "责任人评价", uid,
                "区间 " + period.getPeriodNo() + "（" + period.getPeriodStart()
                        + " ~ " + period.getPeriodEnd() + "）确认 " + items.size() + " 条任务");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void ignoreEvalTodo(IdpReviewDTO.IgnoreEvalRequest req) {
        LoginUser user = requireLogin();
        IdpPlan plan = requirePlan(req.getPlanId());
        IdpEvalTrigger trigger = evalTriggerMapper.selectOne(new LambdaQueryWrapper<IdpEvalTrigger>()
                .eq(IdpEvalTrigger::getId, req.getTriggerId())
                .eq(IdpEvalTrigger::getPlanId, plan.getId()));
        if (trigger == null) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_STATE_ILLEGAL,
                    "复盘确认批次不存在或已失效");
        }
        IdpEvalIgnore ignore = new IdpEvalIgnore();
        ignore.setDimensionId(plan.getDimensionId());
        ignore.setPlanId(plan.getId());
        ignore.setTriggerId(trigger.getId());
        ignore.setUserId(user.resourceId());
        ignore.setIgnoreTime(LocalDateTime.now());
        try {
            evalIgnoreMapper.insert(ignore);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // 幂等：已忽略过再点忽略不算错
        }
    }

    // ================================================================ 通知

    /** 评价批次开放后通知各责任人（owner 去重；推送失败不回滚主流程）。链接直达该批次评价页 */
    private void notifyResponsiblesEvalTrigger(IdpPlan plan, Long triggerId, String what) {
        // 任务不结转：全计划一份任务集挂初始区间，责任人按全计划任务取（不按区间筛）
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
        String content = "「" + plan.getPlanName() + "」" + what
                + "，您负责的任务待复盘确认。";
        String pcPath = triggerId == null
                ? "/idp/responsible"
                : "/idp/responsible/" + plan.getId() + "/" + triggerId;
        String mobilePath = triggerId == null
                ? "/m/idp/responsible"
                : "/m/idp/responsible/" + plan.getId() + "/" + triggerId;
        for (Long ownerId : ownerIds) {
            try {
                pushService.writeSingle(ownerId, null, "IDP 责任人待复盘确认",
                        content, null,
                        new AssessPushService.FillPaths(pcPath, mobilePath),
                        AssessPushService.Hint.CLICK_AND_ENTRY);
            } catch (Exception e) {
                log.error("IDP 责任人评价通知失败 planId={}, ownerId={}", plan.getId(), ownerId, e);
            }
        }
    }

    // ================================================================ 公共

    /**
     * 按计划 ID 取计划（2026-12-19 改为「只跟人有关，不跟当前维度有关」）：
     * 不看浏览器当前维度，找到后把本次请求的维度切到计划自己的维度，
     * 后续带租户过滤的读写与 HR 判定都按计划所属维度走。
     */
    private IdpPlan requirePlan(Long planId) {
        IdpPlan plan = planMapper.selectByIdIgnoreTenant(planId);
        if (plan == null) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_NOT_FOUND, "计划不存在");
        }
        // 回收站中的计划对外不可见（2026-12-16）：复盘记录/填写/提交全被拦
        if (plan.getDeleted() != null && plan.getDeleted() == 1) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_NOT_FOUND, "计划不存在");
        }
        IdpPlanServiceImpl.switchToPlanDimension(plan);
        return plan;
    }

    /** 复盘仅限本人（§5.2：月度复盘责任人只评、上级/HR 都不行） */
    private void requireSelf(IdpPlan plan, LoginUser user, String what) {
        if (!user.resourceId().equals(plan.getResourceId())) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_FORBIDDEN,
                    "只有培养对象本人可以" + what);
        }
    }

    /** 复盘记录可见性 = 详情可见性（§5.2 四角色） */
    private void requireReadable(IdpPlan plan, LoginUser user) {
        if (adminService.isAdmin(user.loginid())) {
            return;
        }
        if (dimensionService.isDimensionAdmin(DimensionContext.getOrDefault(), user.resourceId())) {
            return;
        }
        if (user.resourceId().equals(plan.getResourceId())
                || user.resourceId().equals(plan.getLeaderResourceId())) {
            return;
        }
        Integer owner = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_task WHERE plan_id = ?"
                        + " AND (" + IdpOwnerIds.stripBracketsExpr("owner_ids") + " LIKE ?"
                        + " OR " + IdpOwnerIds.stripBracketsExpr("owner_ids") + " LIKE ?"
                        + " OR " + IdpOwnerIds.stripBracketsExpr("owner_ids") + " LIKE ?)",
                Integer.class,
                listOf(plan.getId(), IdpOwnerIds.likePatterns(user.resourceId())).toArray());
        if (owner != null && owner > 0) {
            return;
        }
        throw new BusinessException(IdpPlanServiceImpl.ERR_FORBIDDEN, "无权查看该计划的复盘记录");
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

    private static String joinPlaceholders(int n) {
        return String.join(",", java.util.Collections.nCopies(n, "?"));
    }

    /** 前缀 + 子列表合并成一组 SQL 参数 */
    private static List<Object> listOf(Object first, List<String> tail) {
        List<Object> all = new ArrayList<>();
        all.add(first);
        all.addAll(tail);
        return all;
    }
}
