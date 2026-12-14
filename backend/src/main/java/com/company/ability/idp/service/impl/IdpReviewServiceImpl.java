package com.company.ability.idp.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.company.ability.context.DimensionContext;
import com.company.ability.exception.BusinessException;
import com.company.ability.idp.entity.IdpDetail;
import com.company.ability.idp.entity.IdpLog;
import com.company.ability.idp.entity.IdpPlan;
import com.company.ability.idp.entity.IdpReview;
import com.company.ability.idp.entity.IdpReviewItem;
import com.company.ability.idp.entity.IdpReviewPeriod;
import com.company.ability.idp.entity.IdpTask;
import com.company.ability.idp.mapper.IdpDetailMapper;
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
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * IDP 复盘/评价实现（接口 11/12/13/14）。
 *
 * <p>区间状态推进口径（§3.4）：区间行 status 0 未开始 / 1 进行中（当前区间）/
 * 2 已提交 / 3 已逾期。合并生效时区间①置 1；复盘验收置 2 并把下一区间置 1。
 * 「进行中」是区间唯一可填态——验收时区间必须处于 1（进行中），历史区间只读。</p>
 *
 * <p>批次任务状态（Q9）：本人只填 0/1 两态；落库时按日期自动判定——
 * 标完成且 finishDate（今天）> planDueDate → 3 逾期完成；进行中不落 2
 * （2 已逾期由 S3 逾期扫描置，复盘验收只推 1/3 两态）。</p>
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

    /** uf_idp_review_period.status */
    static final int P_NOT_START = 0;
    static final int P_ACTIVE = 1;
    static final int P_SUBMITTED = 2;
    static final int P_OVERDUE = 3;

    /** uf_idp_task.status 四枚举（Q9） */
    static final int T_IN_PROGRESS = 0;
    static final int T_DONE = 1;
    static final int T_OVERDUE = 2;
    static final int T_DONE_LATE = 3;

    private final IdpPlanMapper planMapper;
    private final IdpReviewMapper reviewMapper;
    private final IdpReviewItemMapper reviewItemMapper;
    private final IdpReviewPeriodMapper periodMapper;
    private final IdpTaskMapper taskMapper;
    private final IdpDetailMapper detailMapper;
    private final IdpLogMapper logMapper;
    private final JdbcTemplate jdbc;
    private final AdminService adminService;
    private final AssessDimensionService dimensionService;
    private final AssessPushService pushService;

    // ================================================================ 接口 11：复盘记录

    @Override
    public IdpReviewVO.ReviewsView reviews(Long planId) {
        LoginUser user = requireLogin();
        IdpPlan plan = requirePlan(planId);
        int viewerRole = viewerRoleOf(plan, user);
        requireReadable(plan, user);

        IdpReviewVO.ReviewsView view = new IdpReviewVO.ReviewsView();
        view.setPlanId(planId);
        view.setViewerRole(viewerRole);
        view.setPeriods(buildPeriodReviews(plan, user, viewerRole));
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
    private List<IdpReviewVO.PeriodReviews> buildPeriodReviews(IdpPlan plan, LoginUser user, int viewerRole) {
        Long planId = plan.getId();
        List<IdpReviewPeriod> periods = periodMapper.selectList(
                new LambdaQueryWrapper<IdpReviewPeriod>()
                        .eq(IdpReviewPeriod::getPlanId, planId)
                        .orderByAsc(IdpReviewPeriod::getPeriodNo));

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
        Map<Long, String> nameCache = new HashMap<>();
        long uid = user.resourceId();

        List<IdpReviewVO.PeriodReviews> result = new ArrayList<>(periods.size());
        for (IdpReviewPeriod rp : periods) {
            IdpReviewVO.PeriodReviews row = new IdpReviewVO.PeriodReviews();
            row.setPeriodId(rp.getId());
            row.setPeriodNo(rp.getPeriodNo());
            row.setPeriodStart(rp.getPeriodStart());
            row.setPeriodEnd(rp.getPeriodEnd());
            row.setReviewDeadline(rp.getReviewDeadline());
            row.setStatus(rp.getStatus());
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
            boolean viewerEvaluated = headsOfPeriod.stream()
                    .anyMatch(h -> h.getReviewerRole() == ROLE_RESPONSIBLE && h.getReviewerId() == uid);
            // 责任人序号（脱敏用）：按提交顺序在本区间内编号，同一个人评多个区间编号可不同
            int respNo = 0;
            for (IdpReview head : headsOfPeriod) {
                IdpReviewVO.ReviewHead vo = toHeadVo(head, itemsByReview.get(head.getId()), nameCache);
                if (head.getReviewerRole() == ROLE_SELF_REVIEW) {
                    row.setSelfReview(vo);
                    continue;
                }
                respNo++;
                boolean known = viewerRole == V_LEADER || viewerRole == V_ADMIN
                        || head.getReviewerId() == uid;
                if (!known) {
                    vo.setReviewerName(null);
                    vo.setReviewerId(null);
                }
                vo.setDisplayName(known
                        ? realName(head.getReviewerId(), nameCache)
                        : "责任人" + respNo);
                responsible.add(vo);
            }
            row.setResponsibleReviews(responsible);
            // 按钮标志：
            // 「复盘」只给本人（培养对象），区间进行中且本人尚未提交——与提交接口的校验完全同判
            row.setCanSelfReview(viewerRole == V_SELF
                    && rp.getStatus() == P_ACTIVE && !selfSubmitted);
            // 「评价」只给责任人，且该区间本人尚未评过（区间未开始也不能评，与提交接口同判）
            row.setCanEvaluate(viewerRole == V_OWNER
                    && rp.getStatus() != P_NOT_START && !viewerEvaluated);
            if (Boolean.TRUE.equals(row.getCanEvaluate())) {
                row.setEvaluableTasks(evaluableTasks(planId, rp.getId(), uid));
            }
            result.add(row);
        }
        return result;
    }

    /** 责任人真名（脱敏判定通过后才展示） */
    private String realName(Long reviewerId, Map<Long, String> nameCache) {
        return nameCache.computeIfAbsent(reviewerId, rid ->
                jdbc.queryForObject(
                        "SELECT lastname FROM HrmResource WHERE id = ?", String.class, rid));
    }

    /** 查看者（责任人）在本区间负责的任务（owner_ids 含本人），供评价弹窗逐条提交 */
    private List<IdpReviewVO.ReviewTaskRow> evaluableTasks(Long planId, Long periodId, long uid) {
        return taskMapper.selectList(new LambdaQueryWrapper<IdpTask>()
                        .eq(IdpTask::getPlanId, planId)
                        .eq(IdpTask::getPeriodId, periodId)
                        .orderByAsc(IdpTask::getSort))
                .stream()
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

    // ================================================================ 接口 12 前置：填写页数据

    @Override
    public IdpReviewVO.ReviewFillView reviewFill(Long planId, Long periodId) {
        LoginUser user = requireLogin();
        IdpPlan plan = requirePlan(planId);
        requireSelf(plan, user, "查看复盘填写页");

        IdpReviewPeriod period;
        if (periodId != null) {
            // 指定区间：回看历史（只读）或填当前
            period = periodMapper.selectOne(new LambdaQueryWrapper<IdpReviewPeriod>()
                    .eq(IdpReviewPeriod::getId, periodId)
                    .eq(IdpReviewPeriod::getPlanId, planId));
            if (period == null) {
                throw new BusinessException(IdpPlanServiceImpl.ERR_NOT_FOUND, "复盘区间不存在");
            }
        } else {
            // 不指定：当前进行中区间（current_period_id 与区间行 status=1 双口径互为兜底）
            period = activePeriod(planId);
        }

        IdpReviewVO.ReviewFillView vo = new IdpReviewVO.ReviewFillView();
        vo.setPlanId(planId);
        vo.setPeriodId(period.getId());
        vo.setPeriodNo(period.getPeriodNo());
        vo.setPeriodStart(period.getPeriodStart());
        vo.setPeriodEnd(period.getPeriodEnd());
        vo.setReviewDeadline(period.getReviewDeadline());
        vo.setPeriodStatus(period.getStatus());
        vo.setSubmitted(period.getStatus() == P_SUBMITTED);
        vo.setTasks(taskMapper.selectList(new LambdaQueryWrapper<IdpTask>()
                        .eq(IdpTask::getPlanId, planId)
                        .eq(IdpTask::getPeriodId, period.getId())
                        .orderByAsc(IdpTask::getSort))
                .stream().map(t -> {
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

    /** 当前进行中区间：current_period_id 优先，兜底区间行 status=1 */
    private IdpReviewPeriod activePeriod(Long planId) {
        IdpPlan plan = planMapper.selectById(planId);
        if (plan.getCurrentPeriodId() != null) {
            IdpReviewPeriod byId = periodMapper.selectById(plan.getCurrentPeriodId());
            if (byId != null && byId.getPlanId().equals(planId)) {
                return byId;
            }
        }
        IdpReviewPeriod active = periodMapper.selectOne(new LambdaQueryWrapper<IdpReviewPeriod>()
                .eq(IdpReviewPeriod::getPlanId, planId)
                .eq(IdpReviewPeriod::getStatus, P_ACTIVE)
                .orderByAsc(IdpReviewPeriod::getPeriodNo)
                .last("OFFSET 0 ROWS FETCH NEXT 1 ROWS ONLY"));
        if (active == null) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_STATE_ILLEGAL, "当前没有进行中的复盘区间");
        }
        return active;
    }

    // ================================================================ 接口 12：区间复盘（区间验收）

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
        // 「进行中」是唯一可验收态：历史区间（已提交/已逾期）与未开始区间都不行
        if (period.getStatus() != P_ACTIVE) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_STATE_ILLEGAL,
                    "该区间不是当前进行中的区间，不能提交复盘");
        }

        // 本区间批次任务全量校验：逐条填（少一条不行，多一条/串计划的任务也不行）。
        // 用 JdbcTemplate 现查：上一区间结转刚插入的新批次会被 MyBatis 一级缓存回放成空
        List<IdpTask> tasks = jdbc.query(
                "SELECT * FROM uf_idp_task WHERE plan_id = ? AND period_id = ? ORDER BY sort",
                new BeanPropertyRowMapper<>(IdpTask.class),
                planId, period.getId());
        if (tasks.isEmpty()) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_STATE_ILLEGAL, "该区间没有批次任务");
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
        review.setSubmitTime(LocalDateTime.now());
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
                // （填写页回看已按旧参数查过同语句），逾期判定不能信 task.getPlanDueDate()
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

        // ③ 总进度 +1/N（进度推进唯一触发点就是复盘提交，与单条任务完成与否无关）
        int total = plan.getTotalPeriodCount() == null ? 0 : plan.getTotalPeriodCount();
        int done = plan.getDonePeriodCount() == null ? 0 : plan.getDonePeriodCount();
        int newDone = done + 1;
        BigDecimal progress = total > 0
                ? BigDecimal.valueOf(newDone * 100L).divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        jdbc.update("UPDATE uf_idp_plan SET done_period_count = ?, total_progress = ?,"
                        + " update_time = SYSDATETIME() WHERE id = ?", newDone, progress, planId);

        // ④ 区间行：当前区间置 2 已提交；生成下一区间批次（结转未完成）
        jdbc.update("UPDATE uf_idp_review_period SET status = ? WHERE id = ? AND status = ?",
                P_SUBMITTED, period.getId(), P_ACTIVE);
        List<IdpReviewPeriod> allPeriods = periodMapper.selectList(
                new LambdaQueryWrapper<IdpReviewPeriod>()
                        .eq(IdpReviewPeriod::getPlanId, planId)
                        .orderByAsc(IdpReviewPeriod::getPeriodNo));
        IdpReviewPeriod nextPeriod = nextPeriodAfter(allPeriods, period.getPeriodNo());
        boolean lastInterval = nextPeriod == null;
        if (!lastInterval) {
            carryOver(plan, period, nextPeriod);
            jdbc.update("UPDATE uf_idp_review_period SET status = ? WHERE id = ? AND status = ?",
                    P_ACTIVE, nextPeriod.getId(), P_NOT_START);
            jdbc.update("UPDATE uf_idp_plan SET current_period_id = ?, update_time = SYSDATETIME()"
                    + " WHERE id = ?", nextPeriod.getId(), planId);
        }

        // ⑤ 结束判定：末区间验收完成 = 周期到（end_type=1）；
        //    全部批次任务完成且剩余区间无待办 = 提前完成（end_type=2）
        boolean allTasksDone = countOpenTasks(planId) == 0;
        if (lastInterval) {
            finishPlan(planId, 1, user.resourceId());
        } else if (allTasksDone) {
            // 剩余区间无待办 = 下一区间没有可结转的任务（提前完成）
            finishPlan(planId, 2, user.resourceId());
        }

        writeLog(planId, "区间复盘", user.resourceId(),
                "区间 " + period.getPeriodNo() + "（" + period.getPeriodStart()
                        + " ~ " + period.getPeriodEnd() + "）复盘提交：完成 "
                        + filled.values().stream().filter(i -> i.getResult() == T_DONE).count()
                        + " / 共 " + tasks.size() + " 条"
                        + (lastInterval ? "，末区间验收完成，计划结束（周期到）"
                        : allTasksDone ? "，全部批次任务完成，计划提前结束" : ""));

        // 通知责任人（有新待评价区间才有意义；末区间不催）
        if (!lastInterval && !allTasksDone) {
            notifyResponsibles(plan, nextPeriod);
        }
    }

    /** period_no 之后的下一个区间（跳选后 period_no 连续但日期有空窗，按序号即可） */
    private IdpReviewPeriod nextPeriodAfter(List<IdpReviewPeriod> periods, int periodNo) {
        for (IdpReviewPeriod rp : periods) {
            if (rp.getPeriodNo() > periodNo) {
                return rp;
            }
        }
        return null;
    }

    /** 结转：未完成任务（status NOT IN 1,3）复制生成下一区间批次；已完成/手动标完成不结转 */
    private void carryOver(IdpPlan plan, IdpReviewPeriod from, IdpReviewPeriod to) {
        List<IdpTask> unfinished = jdbc.query(
                "SELECT * FROM uf_idp_task WHERE plan_id = ? AND period_id = ?"
                        + " AND status NOT IN (?, ?) ORDER BY sort",
                new BeanPropertyRowMapper<>(IdpTask.class),
                plan.getId(), from.getId(), T_DONE, T_DONE_LATE);
        long dimensionId = plan.getDimensionId();
        for (IdpTask src : unfinished) {
            IdpTask task = new IdpTask();
            task.setDimensionId(dimensionId);
            task.setPlanId(src.getPlanId());
            task.setPeriodId(to.getId());
            task.setDetailId(src.getDetailId());
            // 内容快照原样复制（不可变原则：结转也是「生成新行」，不改旧行）
            task.setItemName(src.getItemName());
            task.setCategory(src.getCategory());
            task.setContent(src.getContent());
            task.setMeasure(src.getMeasure());
            task.setOwnerIds(src.getOwnerIds());
            task.setPlanDueDate(src.getPlanDueDate());
            task.setStatus(T_IN_PROGRESS);
            task.setStatusSource(0);
            task.setSort(src.getSort());
            taskMapper.insert(task);
        }
    }

    /** 执行中计划的全库未完成任务数（提前完成判据的「全部批次任务完成」） */
    private int countOpenTasks(Long planId) {
        Integer open = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_task WHERE plan_id = ? AND status NOT IN (?, ?)",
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
                    endType == 1 ? "末区间验收完成，计划结束（周期到）" : "全部批次任务完成，计划提前结束");
        }
    }

    // ================================================================ 接口 13：我负责的任务

    @Override
    public List<IdpReviewVO.ResponsibleTaskRow> responsibleTasks() {
        LoginUser user = requireLogin();
        long uid = user.resourceId();
        List<String> ownerLike = IdpOwnerIds.likePatterns(uid);
        String ownerExpr = IdpOwnerIds.stripBracketsExpr("t.owner_ids");

        // 路由只打 uf_idp_task（Q-3）；执行中/已结束计划的任务都可看——
        // 已结束计划的未评区间仍可补评（评价不做强制闭环，迟到评也有价值）
        record TaskCtx(long taskId, long planId, String planName, long resourceId,
                       long periodId, int periodNo, LocalDate periodStart, LocalDate periodEnd) {
        }
        List<TaskCtx> rows = jdbc.query(
                "SELECT t.id AS task_id, t.plan_id, t.status AS task_status, t.period_id,"
                        + " p.plan_name, p.resource_id, r.period_no, r.period_start, r.period_end,"
                        + " r.status AS period_status"
                        + " FROM uf_idp_task t"
                        + " JOIN uf_idp_plan p ON p.id = t.plan_id"
                        + " JOIN uf_idp_review_period r ON r.id = t.period_id"
                        + " WHERE (" + ownerExpr + " LIKE ? OR " + ownerExpr + " LIKE ?"
                        + " OR " + ownerExpr + " LIKE ?)"
                        + " AND p.status IN (3, 4)"
                        + " AND r.status IN (1, 2, 3)"
                        + " ORDER BY p.id, r.period_no, t.sort",
                (rs, i) -> new TaskCtx(rs.getLong("task_id"), rs.getLong("plan_id"),
                        rs.getString("plan_name"), rs.getLong("resource_id"),
                        rs.getLong("period_id"), rs.getInt("period_no"),
                        rs.getObject("period_start", LocalDate.class),
                        rs.getObject("period_end", LocalDate.class)),
                ownerLike.toArray());
        if (rows.isEmpty()) {
            return List.of();
        }

        // 已评判定：本人（责任人）在这些区间是否提交过 reviewer_role=2 的评价头
        Set<String> evaluated = new HashSet<>();
        List<Long> planIds = rows.stream().map(TaskCtx::planId).distinct().toList();
        List<Object> evalArgs = new ArrayList<>(List.of(ROLE_RESPONSIBLE, uid));
        evalArgs.addAll(planIds);
        jdbc.query("SELECT plan_id, period_id FROM uf_idp_review"
                        + " WHERE reviewer_role = ? AND reviewer_id = ? AND plan_id IN ("
                        + joinPlaceholders(planIds.size()) + ")",
                rs -> {
                    evaluated.add(rs.getLong("plan_id") + ":" + rs.getLong("period_id"));
                },
                evalArgs.toArray());

        Map<Long, String> nameCache = new HashMap<>();
        List<IdpReviewVO.ResponsibleTaskRow> result = new ArrayList<>(rows.size());
        // 任务内容快照一次取全（LIKE 已筛出 taskId，回表按 id 取快照字段）
        List<Long> taskIds = rows.stream().map(TaskCtx::taskId).toList();
        Map<Long, IdpTask> tasksById = new HashMap<>();
        for (IdpTask t : taskMapper.selectBatchIds(taskIds)) {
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
            row.setEvaluated(evaluated.contains(ctx.planId() + ":" + ctx.periodId()));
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
        IdpReviewPeriod period = periodMapper.selectOne(new LambdaQueryWrapper<IdpReviewPeriod>()
                .eq(IdpReviewPeriod::getId, req.getPeriodId())
                .eq(IdpReviewPeriod::getPlanId, plan.getId()));
        if (period == null) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_NOT_FOUND, "复盘区间不存在");
        }
        // 计划执行中/已结束都可评（迟到评）；区间必须有批次生成过（0 未开始 = 还没轮到）
        Integer planStatus = jdbc.queryForObject(
                "SELECT status FROM uf_idp_plan WHERE id = ?", Integer.class, plan.getId());
        if (planStatus == null
                || (planStatus != IdpPlanServiceImpl.ST_EXECUTING
                && planStatus != IdpPlanServiceImpl.ST_FINISHED)) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_STATE_ILLEGAL,
                    "计划未进入执行阶段，还不能评价");
        }
        if (period.getStatus() == P_NOT_START) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_STATE_ILLEGAL, "该区间还未开始，不能评价");
        }

        // 评价对象必须是本计划本区间内、owner_ids 含本人的任务（越权 40903）
        List<IdpReviewDTO.ResponsibleReviewItem> items = req.getItems();
        List<Long> taskIds = items.stream().map(IdpReviewDTO.ResponsibleReviewItem::getTaskId).toList();
        List<Long> distinctTaskIds = taskIds.stream().distinct().toList();
        List<String> ownerLike = IdpOwnerIds.likePatterns(uid);
        String ownerExpr = IdpOwnerIds.stripBracketsExpr("owner_ids");
        List<Object> ownedArgs = new ArrayList<>(List.of(plan.getId(), period.getId()));
        ownedArgs.addAll(distinctTaskIds);
        ownedArgs.addAll(ownerLike);
        Integer owned = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_task WHERE plan_id = ? AND period_id = ?"
                        + " AND id IN (" + joinPlaceholders(distinctTaskIds.size()) + ")"
                        + " AND (" + ownerExpr + " LIKE ? OR " + ownerExpr + " LIKE ?"
                        + " OR " + ownerExpr + " LIKE ?)",
                Integer.class, ownedArgs.toArray());
        if (owned == null || owned != distinctTaskIds.size()) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_FORBIDDEN,
                    "评价列表里含非本人负责的任务");
        }

        IdpReview review = new IdpReview();
        review.setDimensionId(plan.getDimensionId());
        review.setPlanId(plan.getId());
        review.setPeriodId(period.getId());
        review.setReviewerId(uid);
        review.setReviewerRole(ROLE_RESPONSIBLE);
        review.setContent(null);
        review.setSubmitTime(LocalDateTime.now());
        try {
            reviewMapper.insert(review);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_DUPLICATE,
                    "该区间已提交过评价（每区间每责任人一次）");
        }
        for (IdpReviewDTO.ResponsibleReviewItem item : items) {
            IdpReviewItem row = new IdpReviewItem();
            row.setDimensionId(plan.getDimensionId());
            row.setReviewId(review.getId());
            row.setTaskId(item.getTaskId());
            row.setResult(null);
            row.setComment(item.getComment());
            reviewItemMapper.insert(row);
        }
        writeLog(plan.getId(), "责任人评价", uid,
                "区间 " + period.getPeriodNo() + "（" + period.getPeriodStart()
                        + " ~ " + period.getPeriodEnd() + "）评价 " + items.size() + " 条任务");
    }

    // ================================================================ 通知

    /** 区间复盘提交后通知各责任人（owner 去重；推送失败不回滚主流程） */
    private void notifyResponsibles(IdpPlan plan, IdpReviewPeriod nextPeriod) {
        List<Long> ownerIds = jdbc.queryForList(
                "SELECT DISTINCT owner_ids FROM uf_idp_task WHERE plan_id = ? AND period_id = ?",
                String.class, plan.getId(), nextPeriod.getId()).stream()
                .flatMap(raw -> {
                    try {
                        return IdpOwnerIds.parse(raw).stream();
                    } catch (Exception e) {
                        return java.util.stream.Stream.empty();
                    }
                })
                .distinct().toList();
        String content = "「" + plan.getPlanName() + "」区间 " + nextPeriod.getPeriodNo()
                + "（" + nextPeriod.getPeriodStart() + " ~ " + nextPeriod.getPeriodEnd()
                + "）已开始，您负责的任务待评价。";
        for (Long ownerId : ownerIds) {
            try {
                pushService.writeSingle(ownerId, null, "IDP 责任人待评价",
                        content, null,
                        new AssessPushService.FillPaths(
                                "/idp/responsible", "/m/idp/responsible"),
                        AssessPushService.Hint.CLICK_AND_ENTRY);
            } catch (Exception e) {
                log.error("IDP 责任人评价通知失败 planId={}, ownerId={}", plan.getId(), ownerId, e);
            }
        }
    }

    // ================================================================ 公共

    private IdpPlan requirePlan(Long planId) {
        IdpPlan plan = planMapper.selectById(planId);
        if (plan == null) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_NOT_FOUND, "计划不存在");
        }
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
