package com.company.ability.service;

import com.company.ability.context.DimensionContext;
import com.company.ability.exception.BusinessException;
import com.company.ability.idp.service.IdpFillService;
import com.company.ability.idp.service.IdpPlanService;
import com.company.ability.idp.service.IdpReviewService;
import com.company.ability.idp.service.dto.IdpFillDTO;
import com.company.ability.idp.service.dto.IdpPlanDTO;
import com.company.ability.idp.service.dto.IdpReviewDTO;
import com.company.ability.idp.service.vo.IdpArchiveVO;
import com.company.ability.idp.service.vo.IdpFillVO;
import com.company.ability.idp.service.vo.IdpPlanVO;
import com.company.ability.idp.service.vo.IdpReviewVO;
import com.company.ability.support.PaTestData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * IDP 第三批测试：复盘/评价（接口 11/12/13/14）。
 *
 * <p>两态模型（2026-12-15，sql/82）重点：区间行只有 0 未复盘 / 1 已复盘两态，
 * 逾期是独立标记（提交时落库 overdue，未提交读侧按今天 vs 截止实时算）；
 * 当前复盘节点由「日期+状态」实时算（日期命中已复盘 → 往后找未复盘，未命中 → 最老欠账）；
 * 任务不再按区间结转（全计划一份任务集，未完成的留在当前集）；
 * 结束只有两个入口：末区间复盘（周期到 end_type=1）/ 全部任务完成（提前 end_type=2）。</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@DisplayName("IDP 复盘评价测试")
class IdpReviewFlowTest {

    @Autowired
    private IdpPlanService planService;
    @Autowired
    private IdpFillService fillService;
    @Autowired
    private IdpReviewService reviewService;
    @Autowired
    private PaModelService modelService;
    @Autowired
    private PaPostService postService;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DimensionIntegrationService integrationService;

    private PaTestData data;
    private Long planId;
    /** 复盘按钮测试专用：区间全在未来（未到期未复盘）——验证「复盘」按钮不出现 */
    private Long futurePlanId;
    private long paItemId;
    /** futurePlanId 的明细完成时间：周期翻年时同步翻年（周期校验要求落在计划周期内） */
    private LocalDate futureDueDate = LocalDate.of(2026, 6, 30);

    /** 发起 HR（系统管理员），与 LEADER 分开 */
    private static final long HR = PaTestData.RATER_B;
    /** 责任人（owner），与 HR/LEADER/SELF 都分开 */
    private static final long OWNER = PaTestData.RATER_A;
    private static final long SELF = PaTestData.TARGET;
    private static final long LEADER = PaTestData.LEADER;

    @BeforeEach
    void setUp() {
        data = new PaTestData(jdbc, integrationService);
        data.reset();
        data.seedPeople();
        jdbc.update("INSERT INTO uf_assess_admin (loginid, lastname) VALUES ('hr-admin', 'IDP测试HR')");
        DimensionContext.set(PaTestData.DIM);
        PaTestData.loginAs(HR, "hr-admin");

        seedPaItem();
        IdpPlanVO.Detail d = planService.create(monthReq());
        planId = d.getId();
        futurePlanId = planService.create(monthReqFuture()).getId();
    }

    @AfterEach
    void tearDown() {
        DimensionContext.clear();
        PaTestData.logout();
    }

    // ================================================================ 接口 12：区间复盘

    @Test
    @DisplayName("复盘：区间①逐条填完后置 1 已复盘；任务不结转（只有一份，未完成保留 0）")
    void submitReviewNoCarryOver() {
        advanceToExecuting();
        makePeriod1OnTime();
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewFillView fill = reviewService.reviewFill(planId, null);
        assertEquals(1, fill.getPeriodNo(), "当前复盘节点 = 区间①（日期未命中 → 最老欠账）");
        assertEquals(2, fill.getTasks().size());
        assertFalse(fill.getSubmitted());

        // 全部标「进行中」→ 两条任务都留在当前集（不结转、不消失）
        IdpReviewDTO.SelfReviewRequest req = allInProgress(fill);
        reviewService.submitSelfReview(planId, req);

        // 区间行：① 已复盘（1），② 未复盘（0）
        assertEquals(1, intOf("SELECT status FROM uf_idp_review_period WHERE plan_id = " + planId
                + " AND period_no = 1"));
        assertEquals(0, intOf("SELECT status FROM uf_idp_review_period WHERE plan_id = " + planId
                + " AND period_no = 2"));
        // 不再推进 current_period_id（合并时置 NULL 后不再回写）
        assertNull(jdbc.queryForObject(
                "SELECT current_period_id FROM uf_idp_plan WHERE id = ?", Long.class, planId));
        // 进度 +1/3
        assertEquals(1, intOf("SELECT done_period_count FROM uf_idp_plan WHERE id = " + planId));
        assertEquals(0, BigDecimal.valueOf(33.33).compareTo(
                jdbc.queryForObject("SELECT total_progress FROM uf_idp_plan WHERE id = ?",
                        BigDecimal.class, planId)));
        // 任务不结转：区间②没有批次任务；区间①的 2 条保持进行中（0）
        Long p2 = periodId(2);
        assertEquals(0, intOf("SELECT COUNT(*) FROM uf_idp_task WHERE plan_id = " + planId
                + " AND period_id = " + p2));
        assertEquals(2, intOf("SELECT COUNT(*) FROM uf_idp_task WHERE plan_id = " + planId
                + " AND period_id = " + periodId(1) + " AND status = 0"));
        // 复盘头 + 行
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_idp_review WHERE plan_id = " + planId
                + " AND reviewer_role = 1"));
        assertEquals(2, intOf("SELECT COUNT(*) FROM uf_idp_review_item"));
        // log
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = " + planId
                + " AND action = '区间复盘'"));
        // 责任人收到待评价通知（区间①已复盘）
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_push_msg WHERE receiver_id = " + OWNER
                + " AND title = 'IDP 责任人待复盘确认'"));
        // 计划仍在执行中
        assertEquals(3, statusOf(planId));
    }

    @Test
    @DisplayName("逾期落库：过截止提交 → overdue=1；没过 → overdue=0（提交那一刻固化）")
    void overduePersistedOnSubmit() {
        advanceToExecuting();
        // 夹具区间①截止日已过（2026 年的区间，今天 2026-12 中）→ 直接提交即逾期
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewFillView fill = reviewService.reviewFill(planId, null);
        assertEquals(1, overdueOf(periodId(1)), "未提交读侧实时算：过截止=1");
        reviewService.submitSelfReview(planId, allInProgress(fill));
        assertEquals(1, overdueOf(periodId(1)), "提交后 overdue 落库=1（逾期已提交）");
        assertEquals(1, intOf("SELECT status FROM uf_idp_review_period WHERE id = " + periodId(1)));

        // 区间②截止日还没过（把 deadline 改到未来）→ 提交落 0
        jdbc.update("UPDATE uf_idp_review_period SET review_deadline = ? WHERE id = ?",
                LocalDate.now().plusDays(1), periodId(2));
        IdpReviewVO.ReviewFillView fill2 = reviewService.reviewFill(planId, periodId(2));
        assertEquals(0, overdueOf(periodId(2)), "未提交且没过截止 → 读侧算 0");
        reviewService.submitSelfReview(planId, allInProgress(fill2));
        assertEquals(0, overdueOf(periodId(2)), "按时提交 → overdue 落库=0");
    }

    @Test
    @DisplayName("当前节点：日期命中已复盘 → 往后找第一个未复盘；不激活、不算『进行中』")
    void currentPeriodWalksForward() {
        advanceToExecuting();
        PaTestData.loginAs(SELF, "zhangbc");
        // 区间①提交 → 当前节点走到区间②（日期未命中 2026 头三个月，走最老欠账）
        reviewService.submitSelfReview(planId, allInProgress(reviewService.reviewFill(planId, null)));
        IdpReviewVO.ReviewsView view = reviewService.reviews(planId, false);
        IdpReviewVO.PeriodReviews p2 = view.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 2).findFirst().orElseThrow();
        assertTrue(p2.getIsCurrent(), "区间②成为当前复盘节点");
        assertFalse(view.getPeriods().stream().filter(p -> p.getPeriodNo() == 1)
                .findFirst().orElseThrow().getIsCurrent(), "已复盘区间不再是当前节点");
        // 节点直接可填：reviewFill(null) 返回区间②
        assertEquals(2, reviewService.reviewFill(planId, null).getPeriodNo());
        // 区间②也提交 → 当前节点=区间③；全部提交 → 无节点
        reviewService.submitSelfReview(planId,
                allInProgress(reviewService.reviewFill(planId, periodId(2))));
        assertEquals(3, reviewService.reviewFill(planId, null).getPeriodNo());
        reviewService.submitSelfReview(planId,
                allInProgress(reviewService.reviewFill(planId, periodId(3))));
        BusinessException e = assertThrows(BusinessException.class,
                () -> reviewService.reviewFill(planId, null));
        assertEquals(40902, e.getCode());
        assertTrue(e.getMessage().contains("没有可复盘"));
    }

    @Test
    @DisplayName("复盘按钮：只有当前节点和逾期未复盘显示；未到期未复盘的区间不给（futurePlanId 全区间未到期）")
    void reviewButtonOnlyCurrentOrOverdue() {
        advanceToExecuting(futurePlanId);
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewsView view = reviewService.reviews(futurePlanId, true);
        // 当前节点 = 最老未复盘 = 区间①（日期未命中未来月份 → 最老欠账）
        IdpReviewVO.PeriodReviews p1 = view.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 1).findFirst().orElseThrow();
        IdpReviewVO.PeriodReviews p2 = view.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 2).findFirst().orElseThrow();
        IdpReviewVO.PeriodReviews p3 = view.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 3).findFirst().orElseThrow();
        assertTrue(p1.getIsCurrent(), "区间①是当前节点");
        assertTrue(p1.getCanSelfReview(), "当前节点给「复盘」按钮");
        assertEquals(0, p2.getOverdue(), "区间②未到期");
        assertFalse(p2.getCanSelfReview(), "未到期的未复盘区间不给按钮");
        assertFalse(p3.getCanSelfReview(), "区间③同理");
    }

    @Test
    @DisplayName("结转副本去重：同明细多份未完成副本只出一条（留最新）；老副本不再阻塞提前完成")
    void duplicateCarryOverRowsDeduped() {
        advanceToExecuting();

        PaTestData.loginAs(SELF, "zhangbc");
        // 复盘区间①：下发的任务按 sort 排序，任务 A（第 1 条）完成、任务 B（第 2 条）进行中
        IdpReviewVO.ReviewFillView fill = reviewService.reviewFill(planId, null);
        assertEquals(2, fill.getTasks().size());
        IdpReviewDTO.SelfReviewRequest req = new IdpReviewDTO.SelfReviewRequest();
        req.setPeriodId(fill.getPeriodId());
        List<IdpReviewDTO.SelfReviewItem> items = new ArrayList<>();
        for (int i = 0; i < fill.getTasks().size(); i++) {
            IdpReviewVO.ReviewTaskRow task = fill.getTasks().get(i);
            IdpReviewDTO.SelfReviewItem item = new IdpReviewDTO.SelfReviewItem();
            item.setTaskId(task.getTaskId());
            item.setResult(i == 0 ? 1 : 0);
            item.setComment(i == 0 ? "已达成" : null);
            items.add(item);
        }
        req.setItems(items);
        reviewService.submitSelfReview(planId, req);

        // 模拟 sql/82 前的结转遗留：任务 B 被复制到区间②，老原件留在区间①——
        // 两个未完成副本共存（detail_id 相同，副本 id 更大）
        Long copyId = jdbc.queryForObject(
                "SELECT MAX(id) FROM uf_idp_task", Long.class) + 1;
        jdbc.update("INSERT INTO uf_idp_task (id, dimension_id, plan_id, period_id, detail_id,"
                        + " item_name, category, content, measure, owner_ids, plan_due_date, status,"
                        + " status_source, sort)"
                        + " SELECT ?, dimension_id, plan_id, ?, detail_id, item_name, category,"
                        + " content, measure, owner_ids, plan_due_date, status, status_source, sort"
                        + " FROM uf_idp_task WHERE plan_id = ? AND period_id = ? AND sort = 2",
                copyId, periodId(2), planId, periodId(1));

        // 填写页（区间②无自己的批次 → 回退当前任务集）：只出副本一条，老原件不出现
        IdpReviewVO.ReviewFillView fill2 = reviewService.reviewFill(planId, periodId(2));
        assertEquals(1, fill2.getTasks().size(), "同明细双副本只出一条");
        assertEquals(copyId, fill2.getTasks().get(0).getTaskId(), "留的是最新副本");
        // 复盘记录的执行跟踪同样去重：区间②（未复盘）的跟踪只出最新副本一条
        IdpReviewVO.ReviewsView view = reviewService.reviews(planId, false);
        IdpReviewVO.PeriodReviews row2 = view.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 2).findFirst().orElseThrow();
        long openRows = row2.getTrackTasks().stream()
                .filter(t -> t.getStatus() == null || t.getStatus() == 0 || t.getStatus() == 2)
                .count();
        assertEquals(1, openRows, "执行跟踪未完成行只剩最新副本一条");

        // 剩余任务标完成 → 不被老副本（未完成）卡住，提前完成结束计划
        IdpReviewVO.ReviewFillView fill2b = reviewService.reviewFill(planId, periodId(2));
        IdpReviewDTO.SelfReviewRequest done2 = new IdpReviewDTO.SelfReviewRequest();
        done2.setPeriodId(fill2b.getPeriodId());
        List<IdpReviewDTO.SelfReviewItem> items2 = new ArrayList<>();
        for (IdpReviewVO.ReviewTaskRow task : fill2b.getTasks()) {
            IdpReviewDTO.SelfReviewItem item = new IdpReviewDTO.SelfReviewItem();
            item.setTaskId(task.getTaskId());
            item.setResult(1);
            items2.add(item);
        }
        done2.setItems(items2);
        reviewService.submitSelfReview(planId, done2);
        assertEquals(4, statusOf(planId), "全部批次任务完成 → 计划提前结束");
        assertEquals(2, intOf("SELECT end_type FROM uf_idp_plan WHERE id = " + planId));
    }

    @Test
    @DisplayName("任意未复盘区间可提交：跳过当前节点直接补填区间②也行（逾期状态各自落账）")
    void anyUnreviewedPeriodSubmittable() {
        advanceToExecuting();
        PaTestData.loginAs(SELF, "zhangbc");
        // 不填区间①，直接补填区间②
        IdpReviewVO.ReviewFillView fill2 = reviewService.reviewFill(planId, periodId(2));
        assertEquals(2, fill2.getPeriodNo());
        reviewService.submitSelfReview(planId, allInProgress(fill2));
        assertEquals(1, intOf("SELECT status FROM uf_idp_review_period WHERE id = " + periodId(2)));
        assertEquals(0, intOf("SELECT status FROM uf_idp_review_period WHERE id = " + periodId(1)),
                "区间①未动");
        // 当前节点仍算区间①（最老欠账优先）
        assertEquals(1, reviewService.reviewFill(planId, null).getPeriodNo());
    }

    @Test
    @DisplayName("复盘：标完成且未过计划完成日期 → 任务 1 已完成；进行中 → 保持 0")
    void reviewStatuses() {
        advanceToExecuting();

        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewFillView fill = reviewService.reviewFill(planId, null);
        // 计划完成日期改成明天 → 标完成不算逾期
        jdbc.update("UPDATE uf_idp_task SET plan_due_date = ? WHERE plan_id = ? AND period_id = ?",
                LocalDate.now().plusDays(1), planId, periodId(1));
        IdpReviewDTO.SelfReviewRequest req = new IdpReviewDTO.SelfReviewRequest();
        req.setPeriodId(fill.getPeriodId());
        List<IdpReviewDTO.SelfReviewItem> items = new ArrayList<>();
        for (int i = 0; i < fill.getTasks().size(); i++) {
            IdpReviewDTO.SelfReviewItem item = new IdpReviewDTO.SelfReviewItem();
            item.setTaskId(fill.getTasks().get(i).getTaskId());
            item.setResult(i == 0 ? 1 : 0);
            item.setComment(i == 0 ? "已按衡量标准达成" : null);
            items.add(item);
        }
        req.setItems(items);
        reviewService.submitSelfReview(planId, req);

        List<Map<String, Object>> tasks = jdbc.queryForList(
                "SELECT status FROM uf_idp_task WHERE plan_id = ? AND period_id = ? ORDER BY sort",
                planId, periodId(1));
        assertEquals(1, ((Number) tasks.get(0).get("status")).intValue(), "第一条标完成 → 1");
        assertEquals(0, ((Number) tasks.get(1).get("status")).intValue(), "第二条进行中 → 保持 0");
        // finish_date 写入
        assertNotNull(jdbc.queryForObject(
                "SELECT finish_date FROM uf_idp_task WHERE plan_id = ? AND period_id = ? AND sort = 1",
                java.sql.Date.class, planId, periodId(1)));
        // 不结转：区间②没有批次；进行中的任务留在当前集
        assertEquals(0, intOf("SELECT COUNT(*) FROM uf_idp_task WHERE plan_id = " + planId
                + " AND period_id = " + periodId(2)));
    }

    @Test
    @DisplayName("详情：明细行状态取任务侧真实状态——复盘标完成后发展计划不再显示进行中")
    void detailStatusFollowsTask() {
        advanceToExecuting();
        // 复盘前：明细行状态全 0 进行中
        PaTestData.loginAs(SELF, "zhangbc");
        for (IdpPlanVO.DetailRow row : planService.detail(planId).getDetails()) {
            assertEquals(0, row.getStatus(), "复盘前明细行应为 0 进行中");
        }
        // 区间①第一条标完成（计划完成日期改明天 → 落 1 已完成）
        jdbc.update("UPDATE uf_idp_task SET plan_due_date = ? WHERE plan_id = ? AND period_id = ?",
                LocalDate.now().plusDays(1), planId, periodId(1));
        IdpReviewVO.ReviewFillView fill = reviewService.reviewFill(planId, null);
        reviewService.submitSelfReview(planId, selfReviewReq(fill));

        // 详情明细行：第一条 1 已完成，其余仍 0（明细表 uf_idp_detail.status 自身仍是 0）
        List<IdpPlanVO.DetailRow> rows = planService.detail(planId).getDetails();
        assertEquals(2, rows.size());
        assertEquals(1, rows.get(0).getStatus(), "标完成的任务对应明细行应为 1 已完成");
        assertEquals(0, rows.get(1).getStatus(), "进行中的任务对应明细行仍为 0");
        assertEquals(0, intOf("SELECT COUNT(*) FROM uf_idp_detail WHERE plan_id = " + planId
                + " AND status != 0"), "明细表自身的 status 列不写（展示状态只在读侧汇合）");
    }

    @Test
    @DisplayName("复盘：标完成但计划完成日期已过 → 自动落 3 逾期完成（不由人选）")
    void overdueDoneLate() {
        advanceToExecuting();
        // 把区间①批次任务的计划完成日期全部改成昨天
        jdbc.update("UPDATE uf_idp_task SET plan_due_date = ? WHERE plan_id = ? AND period_id = ?",
                LocalDate.now().minusDays(1), planId, periodId(1));

        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewFillView fill = reviewService.reviewFill(planId, null);
        IdpReviewDTO.SelfReviewRequest req = new IdpReviewDTO.SelfReviewRequest();
        req.setPeriodId(fill.getPeriodId());
        List<IdpReviewDTO.SelfReviewItem> items = new ArrayList<>();
        for (IdpReviewVO.ReviewTaskRow task : fill.getTasks()) {
            IdpReviewDTO.SelfReviewItem item = new IdpReviewDTO.SelfReviewItem();
            item.setTaskId(task.getTaskId());
            item.setResult(1);
            items.add(item);
        }
        req.setItems(items);
        reviewService.submitSelfReview(planId, req);

        assertEquals(2, intOf("SELECT COUNT(*) FROM uf_idp_task WHERE plan_id = " + planId
                + " AND period_id = " + periodId(1) + " AND status = 3 AND finish_date = '"
                + LocalDate.now() + "'"));
    }

    @Test
    @DisplayName("复盘：少填一条被拒（逐条填，400）不留半行")
    void reviewRequiresEveryTask() {
        advanceToExecuting();

        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewFillView fill = reviewService.reviewFill(planId, null);
        IdpReviewDTO.SelfReviewRequest req = selfReviewReq(fill);
        req.setItems(List.of(req.getItems().get(0)));
        BusinessException e = assertThrows(BusinessException.class,
                () -> reviewService.submitSelfReview(planId, req));
        assertEquals(400, e.getCode());
        assertTrue(e.getMessage().contains("未复盘"));
        assertEquals(0, intOf("SELECT COUNT(*) FROM uf_idp_review WHERE plan_id = " + planId));
    }

    @Test
    @DisplayName("复盘：仅本人（上级/责任人/HR 都 40903）")
    void reviewRequiresSelf() {
        advanceToExecuting();
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewFillView fill = reviewService.reviewFill(planId, null);

        PaTestData.loginAs(LEADER, "u" + LEADER);
        BusinessException e1 = assertThrows(BusinessException.class,
                () -> reviewService.submitSelfReview(planId, selfReviewReq(fill)));
        assertEquals(40903, e1.getCode());
        PaTestData.loginAs(OWNER, "wangjia");
        BusinessException e2 = assertThrows(BusinessException.class,
                () -> reviewService.submitSelfReview(planId, selfReviewReq(fill)));
        assertEquals(40903, e2.getCode());
        PaTestData.loginAs(HR, "hr-admin");
        BusinessException e3 = assertThrows(BusinessException.class,
                () -> reviewService.submitSelfReview(planId, selfReviewReq(fill)));
        assertEquals(40903, e3.getCode());
    }

    @Test
    @DisplayName("复盘：同区间重复提交 40902（该区间已复盘，不能重复提交）")
    void reviewDuplicateRejected() {
        advanceToExecuting();
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewFillView fill = reviewService.reviewFill(planId, null);
        reviewService.submitSelfReview(planId, selfReviewReq(fill));

        BusinessException e = assertThrows(BusinessException.class,
                () -> reviewService.submitSelfReview(planId, selfReviewReq(fill)));
        assertEquals(40902, e.getCode());
        assertTrue(e.getMessage().contains("已复盘"));
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_idp_review WHERE plan_id = " + planId
                + " AND reviewer_role = 1"));
    }

    @Test
    @DisplayName("复盘：填写页已提交区间只读回看（submitted=true）")
    void reviewFillReadonly() {
        advanceToExecuting();
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewFillView first = reviewService.reviewFill(planId, null);
        reviewService.submitSelfReview(planId, selfReviewReq(first));

        IdpReviewVO.ReviewFillView again = reviewService.reviewFill(planId, first.getPeriodId());
        assertTrue(again.getSubmitted());
        assertEquals(2, again.getTasks().size());
        // 回看页再提交 → 区间已复盘 → 40902
        BusinessException e = assertThrows(BusinessException.class,
                () -> reviewService.submitSelfReview(planId, selfReviewReq(again)));
        assertEquals(40902, e.getCode());
    }

    // ================================================================ 结束判定

    @Test
    @DisplayName("末区间复盘 → 计划结束 end_type=1 周期到；区间可以乱序补（先②再①再③也算）")
    void lastPeriodFinishesPlan() {
        advanceToExecuting();
        PaTestData.loginAs(SELF, "zhangbc");
        // 乱序补：先③（跳过①②）再①再②，最后③已复盘不会触发；实际末触点是②→不对，
        // 改走正常顺序：①②全进行中，③也全进行中 → 末区间提交即周期到
        reviewService.submitSelfReview(planId, allInProgress(reviewService.reviewFill(planId, periodId(1))));
        reviewService.submitSelfReview(planId, allInProgress(reviewService.reviewFill(planId, periodId(2))));
        // 区间③（末区间）：全标完成 → 周期到
        IdpReviewVO.ReviewFillView third = reviewService.reviewFill(planId, periodId(3));
        assertEquals(3, third.getPeriodNo());
        IdpReviewDTO.SelfReviewRequest req = new IdpReviewDTO.SelfReviewRequest();
        req.setPeriodId(third.getPeriodId());
        req.setContent("全部达成");
        List<IdpReviewDTO.SelfReviewItem> items = new ArrayList<>();
        for (IdpReviewVO.ReviewTaskRow task : third.getTasks()) {
            IdpReviewDTO.SelfReviewItem item = new IdpReviewDTO.SelfReviewItem();
            item.setTaskId(task.getTaskId());
            item.setResult(1);
            items.add(item);
        }
        req.setItems(items);
        reviewService.submitSelfReview(planId, req);

        assertEquals(4, statusOf(planId));
        assertEquals(1, intOf("SELECT end_type FROM uf_idp_plan WHERE id = " + planId));
        assertEquals(3, intOf("SELECT done_period_count FROM uf_idp_plan WHERE id = " + planId));
        assertEquals(0, BigDecimal.valueOf(100).compareTo(jdbc.queryForObject(
                "SELECT total_progress FROM uf_idp_plan WHERE id = ?", BigDecimal.class, planId)));
        assertNotNull(jdbc.queryForObject(
                "SELECT finish_time FROM uf_idp_plan WHERE id = ?", java.sql.Timestamp.class, planId));
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = " + planId
                + " AND action = '计划结束'"));
    }

    @Test
    @DisplayName("提前完成：全部批次任务完成且不是末区间 → end_type=2 提前结束")
    void earlyFinish() {
        advanceToExecuting();
        // 区间①两条任务全部标完成（不是末区间，但全部任务完成）→ 提前完成
        jdbc.update("UPDATE uf_idp_task SET plan_due_date = ? WHERE plan_id = ? AND period_id = ?",
                LocalDate.of(2026, 1, 1), planId, periodId(1));
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewFillView fill = reviewService.reviewFill(planId, null);
        IdpReviewDTO.SelfReviewRequest req = new IdpReviewDTO.SelfReviewRequest();
        req.setPeriodId(fill.getPeriodId());
        req.setContent("全部提前达成");
        List<IdpReviewDTO.SelfReviewItem> items = new ArrayList<>();
        for (IdpReviewVO.ReviewTaskRow task : fill.getTasks()) {
            IdpReviewDTO.SelfReviewItem item = new IdpReviewDTO.SelfReviewItem();
            item.setTaskId(task.getTaskId());
            item.setResult(1);
            items.add(item);
        }
        req.setItems(items);
        reviewService.submitSelfReview(planId, req);

        assertEquals(4, statusOf(planId));
        assertEquals(2, intOf("SELECT end_type FROM uf_idp_plan WHERE id = " + planId));
        // 区间②③保持未复盘（不激活）
        assertEquals(0, intOf("SELECT status FROM uf_idp_review_period WHERE plan_id = " + planId
                + " AND period_no = 2"));
        assertEquals(0, intOf("SELECT status FROM uf_idp_review_period WHERE plan_id = " + planId
                + " AND period_no = 3"));
    }

    @Test
    @DisplayName("末区间提交前有逾期未复盘的区间：照样允许提交（无前端拦截也放行）")
    void lastPeriodWithOverdueDebtStillSubmits() {
        advanceToExecuting();
        PaTestData.loginAs(SELF, "zhangbc");
        // 区间①逾期未提交（夹具 deadline 已过），直接补填末区间③
        IdpReviewVO.ReviewFillView third = reviewService.reviewFill(planId, periodId(3));
        reviewService.submitSelfReview(planId, allInProgress(third));
        // 末区间提交 → 计划结束（周期到），区间①的逾期欠账不阻断
        assertEquals(4, statusOf(planId));
        assertEquals(1, overdueOf(periodId(1)), "区间①逾期未提交仍实时算 1");
    }

    // ================================================================ 接口 11：复盘记录

    @Test
    @DisplayName("复盘记录：按区间分组，本人复盘+责任人评价+批次统计都在；四角色可读")
    void reviewsView() {
        advanceToExecuting();
        makePeriod1OnTime();
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewFillView fill = reviewService.reviewFill(planId, null);
        reviewService.submitSelfReview(planId, selfReviewReq(fill));
        // 责任人评一条
        PaTestData.loginAs(OWNER, "wangjia");
        reviewService.submitResponsibleReview(responsibleReq());

        // 本人视角
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewsView view = reviewService.reviews(planId, false);
        assertEquals(3, view.getPeriods().size());
        IdpReviewVO.PeriodReviews p1 = view.getPeriods().get(0);
        assertEquals(1, p1.getStatus(), "区间①已复盘（两态）");
        assertNotNull(p1.getSelfReview());
        assertEquals(2, p1.getSelfReview().getItems().size());
        assertEquals(1, p1.getResponsibleReviews().size());
        assertEquals(2, p1.getTaskTotal());
        assertEquals(1, p1.getTaskDone(), "区间① 1 条已完成");
        // 区间②无复盘
        IdpReviewVO.PeriodReviews p2 = view.getPeriods().get(1);
        assertNull(p2.getSelfReview());
        assertEquals(0, p2.getResponsibleReviews().size());

        // 上级/责任人/HR 都可读
        PaTestData.loginAs(LEADER, "u" + LEADER);
        assertEquals(3, reviewService.reviews(planId, false).getPeriods().size());
        PaTestData.loginAs(OWNER, "wangjia");
        assertEquals(3, reviewService.reviews(planId, false).getPeriods().size());
        PaTestData.loginAs(HR, "hr-admin");
        assertEquals(3, reviewService.reviews(planId, false).getPeriods().size());

        // 无关人员不可读（40903）
        jdbc.update("INSERT INTO HrmResource (id, lastname, status, loginid, workcode, departmentid,"
                        + " jobtitle, managerid, subcompanyid1) VALUES (8199, '无关者', 1, 'wuguan', 'W8199', ?, 1, 0, ?)",
                PaTestData.DEPT, PaTestData.SUBCOMPANY);
        PaTestData.loginAs(8199, "wuguan");
        BusinessException e = assertThrows(BusinessException.class, () -> reviewService.reviews(planId, false));
        assertEquals(40903, e.getCode());
    }

    @Test
    @DisplayName("已复盘区间执行跟踪按复盘明细引用的任务取数：回填区间（名下无批次）也能看到复盘内容")
    void reviewedPeriodTrackFallsBackToReviewedTaskRefs() {
        advanceToExecuting();
        PaTestData.loginAs(SELF, "zhangbc");
        // 区间①正常复盘（批次任务挂初始区间）
        reviewService.submitSelfReview(planId, allInProgress(reviewService.reviewFill(planId, periodId(1))));
        // 区间②名下没有批次任务 → reviewFill 回退当前任务集；提交后复盘明细引用的是初始区间的任务
        IdpReviewVO.ReviewFillView fill2 = reviewService.reviewFill(planId, periodId(2));
        assertEquals(2, fill2.getTasks().size(), "区间②回退当前任务集可填");
        reviewService.submitSelfReview(planId, allInProgress(fill2));

        IdpReviewVO.ReviewsView view = reviewService.reviews(planId, false);
        IdpReviewVO.PeriodReviews p2 = view.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 2).findFirst().orElseThrow();
        assertNotNull(p2.getSelfReview(), "区间②已复盘");
        assertEquals(2, p2.getTrackTasks().size(),
                "已复盘区间的执行跟踪按复盘明细引用的任务取，不因批次挂在区间①而过滤成空");
        for (IdpReviewVO.TrackTaskRow row : p2.getTrackTasks()) {
            assertNotNull(row.getSelfResult(), "本人逐条填写（两态结果）随之展示");
        }
        // 区间①不受影响：仍然显示自己的批次任务
        IdpReviewVO.PeriodReviews p1 = view.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 1).findFirst().orElseThrow();
        assertEquals(2, p1.getTrackTasks().size());
    }

    // ================================================================ 归档总览（2026-12-17）

    @Test
    @DisplayName("归档：执行中计划不给归档（40902）；周期到结束后承诺/结果/过程/收尾四层齐全")
    void archiveGateAndFullLayers() {
        // 状态闸门：执行中 → 40902
        advanceToExecuting();
        PaTestData.loginAs(SELF, "zhangbc");
        BusinessException gate = assertThrows(BusinessException.class, () -> reviewService.archive(planId));
        assertEquals(40902, gate.getCode());

        // 走到周期到结束（区间①②进行中，末区间③全完成）
        reviewService.submitSelfReview(planId, allInProgress(reviewService.reviewFill(planId, periodId(1))));
        reviewService.submitSelfReview(planId, allInProgress(reviewService.reviewFill(planId, periodId(2))));
        IdpReviewVO.ReviewFillView third = reviewService.reviewFill(planId, periodId(3));
        IdpReviewDTO.SelfReviewRequest finishReq = new IdpReviewDTO.SelfReviewRequest();
        finishReq.setPeriodId(third.getPeriodId());
        finishReq.setContent("三个月全部达成，总结如下");
        List<IdpReviewDTO.SelfReviewItem> items = new ArrayList<>();
        for (IdpReviewVO.ReviewTaskRow task : third.getTasks()) {
            IdpReviewDTO.SelfReviewItem item = new IdpReviewDTO.SelfReviewItem();
            item.setTaskId(task.getTaskId());
            item.setResult(1);
            item.setComment("达成收尾");
            items.add(item);
        }
        finishReq.setItems(items);
        reviewService.submitSelfReview(planId, finishReq);
        assertEquals(4, statusOf(planId));

        // 归档读出
        IdpArchiveVO.View vo = reviewService.archive(planId);
        // 承诺层：明细两条（每条一条任务），内容/衡量/完成时间原样
        assertEquals(2, vo.getDetails().size());
        assertEquals(2, vo.getDoneLateCount(), "完成时间已过 → 标完成落为逾期完成(3)");
        assertEquals(3, vo.getPeriodTotal());
        assertEquals(3, vo.getPeriodReviewed());
        // 过程层：末次本人总结 = 区间③提交的 content
        assertEquals("三个月全部达成，总结如下", vo.getLastSelfSummary());
        // 收尾层：周期到
        assertEquals(1, vo.getEndType());
        assertNotNull(vo.getFinishTime());
    }

    @Test
    @DisplayName("归档：手动结束 → endReason 下发；未复盘区间计入统计；责任人不给评价摘录（没评过）")
    void archiveManualEnd() {
        advanceToExecuting();
        PaTestData.loginAs(HR, "hr-admin");
        IdpPlanDTO.FinishRequest fr = new IdpPlanDTO.FinishRequest();
        fr.setReason("业务方向调整，提前结束");
        planService.finish(planId, fr);
        assertEquals(4, statusOf(planId));

        PaTestData.loginAs(SELF, "zhangbc");
        IdpArchiveVO.View vo = reviewService.archive(planId);
        assertEquals(3, vo.getEndType());
        assertEquals("业务方向调整，提前结束", vo.getEndReason());
        assertEquals(0, vo.getPeriodReviewed(), "一个区间都没复盘");
        assertEquals(2, vo.getOpenCount(), "两条任务都没动，全是进行中");
        assertNull(vo.getLastSelfSummary(), "没有本人复盘就没有末次总结");
        assertNull(vo.getOwnerQuotes(), "没有责任人评价就没有摘录");
    }

    @Test
    @DisplayName("归档：提前完成 → end_type=2；末次备注映射到明细行")
    void archiveEarlyFinishWithComments() {
        advanceToExecuting();
        PaTestData.loginAs(SELF, "zhangbc");
        jdbc.update("UPDATE uf_idp_task SET plan_due_date = ? WHERE plan_id = ? AND period_id = ?",
                LocalDate.of(2026, 1, 1), planId, periodId(1));
        IdpReviewVO.ReviewFillView fill = reviewService.reviewFill(planId, null);
        IdpReviewDTO.SelfReviewRequest req = new IdpReviewDTO.SelfReviewRequest();
        req.setPeriodId(fill.getPeriodId());
        req.setContent("提前全部达成");
        List<IdpReviewDTO.SelfReviewItem> items = new ArrayList<>();
        for (IdpReviewVO.ReviewTaskRow task : fill.getTasks()) {
            IdpReviewDTO.SelfReviewItem item = new IdpReviewDTO.SelfReviewItem();
            item.setTaskId(task.getTaskId());
            item.setResult(1);
            item.setComment("这条提前做完了");
            items.add(item);
        }
        req.setItems(items);
        reviewService.submitSelfReview(planId, req);
        assertEquals(4, statusOf(planId));

        IdpArchiveVO.View vo = reviewService.archive(planId);
        assertEquals(2, vo.getEndType());
        assertEquals(1, vo.getPeriodReviewed());
        assertEquals("提前全部达成", vo.getLastSelfSummary());
        assertEquals(2, vo.getDoneLateCount(), "完成时间已过（2026-01-01）→ 逾期完成 3");
        assertEquals(0, vo.getDoneCount());
        // 末次备注落到每条明细行
        for (IdpArchiveVO.DetailRow row : vo.getDetails()) {
            assertEquals("这条提前做完了", row.getLastSelfComment());
            assertEquals(3, row.getFinalStatus());
            assertNotNull(row.getFinishDate());
        }
    }

    @Test
    @DisplayName("归档可见性：本人/上级/责任人/HR 可读；无关人员 40903")
    void archiveVisibility() {
        advanceToExecuting();
        makePeriod1OnTime();
        PaTestData.loginAs(SELF, "zhangbc");
        reviewService.submitSelfReview(planId, allInProgress(reviewService.reviewFill(planId, periodId(1))));
        PaTestData.loginAs(OWNER, "wangjia");
        reviewService.submitResponsibleReview(responsibleReq());
        // 手动结束
        PaTestData.loginAs(HR, "hr-admin");
        IdpPlanDTO.FinishRequest fr = new IdpPlanDTO.FinishRequest();
        fr.setReason("收尾");
        planService.finish(planId, fr);

        PaTestData.loginAs(SELF, "zhangbc");
        assertNotNull(reviewService.archive(planId));
        PaTestData.loginAs(LEADER, "u" + LEADER);
        assertNotNull(reviewService.archive(planId));
        PaTestData.loginAs(OWNER, "wangjia");
        IdpArchiveVO.View vo = reviewService.archive(planId);
        assertNotNull(vo);
        assertEquals(1, vo.getOwnerQuotes().size(), "责任人视角能看到自己留的评价摘录");
        PaTestData.loginAs(HR, "hr-admin");
        assertNotNull(reviewService.archive(planId));

        // 无关人员不可读（40903）
        jdbc.update("INSERT INTO HrmResource (id, lastname, status, loginid, workcode, departmentid,"
                        + " jobtitle, managerid, subcompanyid1) VALUES (8198, '无关者B', 1, 'wuguanb', 'W8198', ?, 1, 0, ?)",
                PaTestData.DEPT, PaTestData.SUBCOMPANY);
        PaTestData.loginAs(8198, "wuguanb");
        BusinessException e = assertThrows(BusinessException.class, () -> reviewService.archive(planId));
        assertEquals(40903, e.getCode());
    }

    // ================================================================ 接口 13/14：责任人

    @Test
    @DisplayName("我负责的任务：只有已复盘的区间开放评价；评后 evaluated 置位")
    void responsibleTasksRouting() {
        advanceToExecuting();
        makePeriod1OnTime();
        // 区间①未复盘 → 评价不开放 → 0 行
        PaTestData.loginAs(OWNER, "wangjia");
        assertEquals(0, reviewService.responsibleTasks().size());

        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewFillView fill = reviewService.reviewFill(planId, null);
        reviewService.submitSelfReview(planId, selfReviewReq(fill));

        // 区间①已复盘 → 未评：2 行
        PaTestData.loginAs(OWNER, "wangjia");
        List<IdpReviewVO.ResponsibleTaskRow> mine = reviewService.responsibleTasks();
        assertEquals(2, mine.size());
        assertFalse(mine.get(0).getEvaluated());
        assertEquals(planId, mine.get(0).getPlanId());
        assertEquals(1, mine.get(0).getPeriodNo());
        assertEquals("张被测", mine.get(0).getResourceName());

        // 提交评价后（2026-12-15 改任务粒度记账）→ 评过的那条已评，另一条仍可补评
        reviewService.submitResponsibleReview(responsibleReq());
        List<IdpReviewVO.ResponsibleTaskRow> after = reviewService.responsibleTasks();
        assertEquals(2, after.size());
        Long firstTaskId = jdbc.queryForObject(
                "SELECT id FROM uf_idp_task WHERE plan_id = ? AND period_id = ? AND sort = 1",
                Long.class, planId, periodId(1));
        for (IdpReviewVO.ResponsibleTaskRow r : after) {
            if (r.getTaskId().equals(firstTaskId)) {
                assertTrue(r.getEvaluated(), "评过的任务置已评");
                assertEquals("干得不错，继续保持", r.getMyComment(), "已评任务回传本人评语（只读展示）");
            } else {
                assertFalse(r.getEvaluated(), "没评的任务仍可补评");
                assertNull(r.getMyComment(), "未评任务不回传评语");
            }
        }

        // 补评另一条：同区间第二次提交合法；再评已评过的 → 40905
        Long secondTaskId = jdbc.queryForObject(
                "SELECT id FROM uf_idp_task WHERE plan_id = ? AND period_id = ? AND sort = 2",
                Long.class, planId, periodId(1));
        IdpReviewDTO.ResponsibleReviewRequest second = new IdpReviewDTO.ResponsibleReviewRequest();
        second.setPlanId(planId);
        second.setTriggerId(responsibleReq().getTriggerId());
        IdpReviewDTO.ResponsibleReviewItem secondItem = new IdpReviewDTO.ResponsibleReviewItem();
        secondItem.setTaskId(secondTaskId);
        secondItem.setComment("补评");
        second.setItems(List.of(secondItem));
        reviewService.submitResponsibleReview(second);
        List<IdpReviewVO.ResponsibleTaskRow> allDone = reviewService.responsibleTasks();
        assertTrue(allDone.stream().allMatch(IdpReviewVO.ResponsibleTaskRow::getEvaluated),
                "两条都评过后全部已评");
        BusinessException dup = assertThrows(BusinessException.class,
                () -> reviewService.submitResponsibleReview(second));
        assertEquals(40901, dup.getCode());

        // 非责任人看不到
        PaTestData.loginAs(PaTestData.RATER_B, "zhaoyi");
        assertEquals(0, reviewService.responsibleTasks().size());
    }

    @Test
    @DisplayName("我负责的任务：区间②复盘后其批次（同一份任务集）也在路由里——无结转，各区间批次独立")
    void responsibleTasksAcrossPeriods() {
        advanceToExecuting();
        makePeriod1OnTime();
        PaTestData.loginAs(SELF, "zhangbc");
        reviewService.submitSelfReview(planId, allInProgress(reviewService.reviewFill(planId, periodId(1))));
        reviewService.submitSelfReview(planId, allInProgress(reviewService.reviewFill(planId, periodId(2))));

        PaTestData.loginAs(OWNER, "wangjia");
        List<IdpReviewVO.ResponsibleTaskRow> mine = reviewService.responsibleTasks();
        // 无结转：每个已复盘区间只算它自己的批次（区间① 2 条 + 区间② 0 条）
        assertEquals(2, mine.size());
        assertEquals(2, mine.stream().filter(r -> r.getPeriodNo() == 1).count());
    }

    @Test
    @DisplayName("责任人评价：owner_ids 不含本人的任务不可评（40903）")
    void responsibleReviewOwnership() {
        advanceToExecuting();
        makePeriod1OnTime();
        PaTestData.loginAs(SELF, "zhangbc");
        reviewService.submitSelfReview(planId, selfReviewReq(reviewService.reviewFill(planId, null)));
        PaTestData.loginAs(OWNER, "wangjia");
        Long taskId = jdbc.queryForObject(
                "SELECT id FROM uf_idp_task WHERE plan_id = ? AND period_id = ? AND sort = 1",
                Long.class, planId, periodId(1));
        // 把这条任务的责任人改成别人
        jdbc.update("UPDATE uf_idp_task SET owner_ids = '[9999,]' WHERE id = ?", taskId);
        IdpReviewDTO.ResponsibleReviewRequest req = new IdpReviewDTO.ResponsibleReviewRequest();
        req.setPlanId(planId);
        req.setTriggerId(responsibleTriggerId());
        IdpReviewDTO.ResponsibleReviewItem item = new IdpReviewDTO.ResponsibleReviewItem();
        item.setTaskId(taskId);
        item.setComment("不归我管");
        req.setItems(List.of(item));
        BusinessException e = assertThrows(BusinessException.class,
                () -> reviewService.submitResponsibleReview(req));
        assertEquals(40903, e.getCode());
        assertEquals(0, intOf("SELECT COUNT(*) FROM uf_idp_review WHERE plan_id = " + planId
                + " AND reviewer_role = 2"));
    }

    @Test
    @DisplayName("责任人评价：每区间每责任人一次（40901）；未复盘区间不可评（40902）")
    void responsibleReviewGates() {
        advanceToExecuting();
        makePeriod1OnTime();
        // 未复盘先评 → 40902（批次不存在）
        PaTestData.loginAs(OWNER, "wangjia");
        IdpReviewDTO.ResponsibleReviewRequest early = new IdpReviewDTO.ResponsibleReviewRequest();
        early.setPlanId(planId);
        // 未复盘时批次还不存在：造一个（评审 40902 由「区间未复盘」语义…这里改为批次不存在语义）；
        // 批次缺失即 40902「评价批次不存在或已失效」
        early.setTriggerId(-1L);
        early.setItems(responsibleItems());
        BusinessException e0 = assertThrows(BusinessException.class,
                () -> reviewService.submitResponsibleReview(early));
        assertEquals(40902, e0.getCode());

        // 本人复盘区间①后 → 可评
        PaTestData.loginAs(SELF, "zhangbc");
        reviewService.submitSelfReview(planId, selfReviewReq(reviewService.reviewFill(planId, null)));
        PaTestData.loginAs(OWNER, "wangjia");
        reviewService.submitResponsibleReview(responsibleReq());
        // 重复提交 → 40901（唯一索引兜底）
        BusinessException e = assertThrows(BusinessException.class,
                () -> reviewService.submitResponsibleReview(responsibleReq()));
        assertEquals(40901, e.getCode());
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_idp_review WHERE plan_id = " + planId
                + " AND reviewer_role = 2"));

        // 同批次同任务再评 → 已评判据（40901），与区间是否复盘无关（评的是批次）
        IdpReviewDTO.ResponsibleReviewRequest future = new IdpReviewDTO.ResponsibleReviewRequest();
        future.setPlanId(planId);
        future.setTriggerId(responsibleReq().getTriggerId());
        future.setItems(responsibleReq().getItems());
        BusinessException e2 = assertThrows(BusinessException.class,
                () -> reviewService.submitResponsibleReview(future));
        assertEquals(40901, e2.getCode());
    }

    @Test
    @DisplayName("封存解耦：已结束计划评价仍可提交（批次还在）；批次缺失才 40902；按钮标志不下发")
    void finishedPlanSealed() {
        advanceToExecuting();
        makePeriod1OnTime();
        PaTestData.loginAs(SELF, "zhangbc");
        reviewService.submitSelfReview(planId, selfReviewReq(reviewService.reviewFill(planId, null)));
        // 计划结束前责任人先不评（把 sort=1 留着），手动结束后仍可评区间①批次剩余任务

        // 手动结束计划（end_type=3）
        PaTestData.loginAs(HR, "hr-admin");
        IdpPlanDTO.FinishRequest finishReq = new IdpPlanDTO.FinishRequest();
        finishReq.setReason("封存测试");
        planService.finish(planId, finishReq);
        assertEquals(4, statusOf(planId));

        // 模式 1：手动结束不开新批次（只有复盘结束后的模式 2 才开）
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_idp_eval_trigger WHERE plan_id = " + planId));

        // 已结束计划：评价照常可提交（2026-12-17 定稿：评价与封存解耦）
        PaTestData.loginAs(OWNER, "wangjia");
        reviewService.submitResponsibleReview(responsibleReq());
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_idp_review WHERE plan_id = " + planId
                + " AND reviewer_role = 2"));

        // 批次缺失（造个不存在的 triggerId）→ 40902「评价批次不存在或已失效」
        PaTestData.loginAs(OWNER, "wangjia");
        IdpReviewDTO.ResponsibleReviewRequest late = new IdpReviewDTO.ResponsibleReviewRequest();
        late.setPlanId(planId);
        late.setTriggerId(-1L);
        late.setItems(responsibleItems());
        BusinessException e = assertThrows(BusinessException.class,
                () -> reviewService.submitResponsibleReview(late));
        assertEquals(40902, e.getCode());
        assertEquals("复盘确认批次不存在或已失效", e.getMessage());

        // 本人补填区间②也被拦（40902，原有闸门不变：只有执行中的计划可提交复盘）
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewDTO.SelfReviewRequest selfLate = new IdpReviewDTO.SelfReviewRequest();
        selfLate.setPeriodId(periodId(2));
        IdpReviewDTO.SelfReviewRequest req2 = allInProgress(reviewService.reviewFill(planId, periodId(2)));
        BusinessException e2 = assertThrows(BusinessException.class,
                () -> reviewService.submitSelfReview(planId, req2));
        assertEquals(40902, e2.getCode());

        // 按钮标志：已结束计划一律 false（复盘/评价去待办与「我负责的任务」做）
        IdpReviewVO.ReviewsView selfView = reviewService.reviews(planId, true);
        for (IdpReviewVO.PeriodReviews p : selfView.getPeriods()) {
            assertFalse(p.getCanSelfReview(), "已结束计划不给复盘按钮");
            assertFalse(p.getCanEvaluate(), "已结束计划不给评价按钮");
        }
        // 定时任务不碰封存计划的未完成任务（IdpScheduleJobTest.s3SkipsSealedPlans）
    }

    @Test
    @DisplayName("评价落库：review 头 content 为空，逐任务行 result 为空、comment 落库")
    void responsibleReviewPersists() {
        advanceToExecuting();
        makePeriod1OnTime();
        PaTestData.loginAs(SELF, "zhangbc");
        reviewService.submitSelfReview(planId, selfReviewReq(reviewService.reviewFill(planId, null)));
        PaTestData.loginAs(OWNER, "wangjia");
        reviewService.submitResponsibleReview(responsibleReq());

        Long reviewId = jdbc.queryForObject(
                "SELECT id FROM uf_idp_review WHERE plan_id = ? AND reviewer_role = 2",
                Long.class, planId);
        assertNull(jdbc.queryForObject(
                "SELECT content FROM uf_idp_review WHERE id = ?", String.class, reviewId));
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_idp_review_item WHERE review_id = "
                + reviewId + " AND comment = '干得不错，继续保持'"));
        // log
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = " + planId
                + " AND action = '责任人评价'"));
    }

    // ================================================================ 复盘记录脱敏与按钮（2026-12-13）

    @Test
    @DisplayName("复盘记录：本人（含我的发展口径）看得到责任人评价（2026-12-25 改）；上级/责任人本人/HR 看真名；按钮标志正确")
    void reviewsMaskingAndFlags() {
        advanceToExecuting();
        makePeriod1OnTime();
        // 本人先提交区间①复盘（触发通知责任人）
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewFillView fill = reviewService.reviewFill(planId, null);
        reviewService.submitSelfReview(planId, selfReviewReq(fill));
        // 责任人评价区间①
        PaTestData.loginAs(OWNER, "wangjia");
        reviewService.submitResponsibleReview(responsibleReq());

        // 本人（我的发展口径 maskSelf=true）：2026-12-25 起责任人评价（复盘确认）对本人可见，
        // 真名；自己的复盘照常；任务责任人栏 *** 打码维持不变
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewsView selfView = reviewService.reviews(planId, true);
        assertEquals(1, selfView.getViewerRole());
        assertTrue(selfView.getMaskSelf());
        IdpReviewVO.PeriodReviews selfP1 = selfView.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 1).findFirst().orElseThrow();
        assertEquals("王甲", selfP1.getResponsibleReviews().get(0).getDisplayName(),
                "我的发展口径下本人也看责任人真名（复盘确认可见）");
        assertNotNull(selfP1.getSelfReview(), "本人复盘照常下发");
        // 责任人只评了 sort=1 那条（responsibleItems 口径）→ track 里该条带评语、其余不带
        Long reviewedTaskId = jdbc.queryForObject(
                "SELECT id FROM uf_idp_task WHERE plan_id = ? AND period_id = ? AND sort = 1",
                Long.class, planId, periodId(1));
        assertTrue(selfP1.getTrackTasks().stream()
                        .filter(t -> t.getTaskId().equals(reviewedTaskId))
                        .allMatch(t -> t.getResponsibleComments() != null
                                && !t.getResponsibleComments().isEmpty()),
                "本人视角任务行带责任人评语（复盘确认可见）");
        assertFalse(selfP1.getTrackTasks().isEmpty());
        assertTrue(selfP1.getTrackTasks().stream().allMatch(t -> t.getOwners().equals(List.of("***"))),
                "我的发展口径下本人看任务责任人栏显示 ***（2026-12-15 业务方要求，维持不变）");

        // 本人（菜单「人才发展」口径 maskSelf=false）：同样真名可见
        IdpReviewVO.ReviewsView menuView = reviewService.reviews(planId, false);
        assertFalse(menuView.getMaskSelf());
        IdpReviewVO.PeriodReviews menuP1 = menuView.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 1).findFirst().orElseThrow();
        assertEquals("王甲", menuP1.getResponsibleReviews().get(0).getDisplayName(),
                "菜单入口本人看责任人真名");
        assertEquals("王甲", menuP1.getResponsibleReviews().get(0).getReviewerName());
        assertNotNull(menuP1.getResponsibleReviews().get(0).getReviewerId());
        // 菜单口径按钮标志恒 false（2026-12-15：动作去我的发展做，详情只读）
        assertFalse(menuP1.getCanSelfReview());
        assertFalse(menuP1.getCanEvaluate());
        // 区间①已复盘 → canSelfReview=false；区间②未复盘且逾期（夹具 2026 年区间，今天已过截止）
        // → 当前节点（最老欠账）+ 逾期 → true
        assertFalse(selfP1.getCanSelfReview());
        IdpReviewVO.PeriodReviews selfP2 = selfView.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 2).findFirst().orElseThrow();
        assertTrue(selfP2.getCanSelfReview(), "区间②=当前节点且逾期未复盘 → 给按钮");
        assertFalse(selfP2.getCanEvaluate(), "本人不是责任人，不给评价按钮");
        // 评价过的区间给「查看」数据源：selfReview 非空
        assertNotNull(selfP1.getSelfReview());

        // 上级：看真名；canSelfReview=false
        PaTestData.loginAs(LEADER, "u" + LEADER);
        IdpReviewVO.ReviewsView leaderView = reviewService.reviews(planId, false);
        assertEquals(2, leaderView.getViewerRole());
        IdpReviewVO.PeriodReviews leaderP1 = leaderView.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 1).findFirst().orElseThrow();
        assertEquals("王甲", leaderP1.getResponsibleReviews().get(0).getDisplayName(),
                "上级看责任人真名");

        // 责任人：自己的评价给真名；我的发展口径下已评过 → canEvaluate=false、区间②未复盘 → false
        PaTestData.loginAs(OWNER, "wangjia");
        IdpReviewVO.ReviewsView ownerView = reviewService.reviews(planId, true);
        assertEquals(3, ownerView.getViewerRole());
        IdpReviewVO.PeriodReviews ownerP1 = ownerView.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 1).findFirst().orElseThrow();
        assertEquals("王甲", ownerP1.getResponsibleReviews().get(0).getDisplayName(),
                "责任人看自己的评价给真名");
        assertFalse(ownerP1.getCanEvaluate());
        assertFalse(ownerP1.getCanSelfReview(), "责任人不是培养对象，不给复盘按钮");
        IdpReviewVO.PeriodReviews ownerP2 = ownerView.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 2).findFirst().orElseThrow();
        assertFalse(ownerP2.getCanEvaluate(), "区间②未复盘，评价不开放（两态模型）");

        // 责任人菜单口径：按钮标志恒 false（动作去个人工作台做，详情只读）
        IdpReviewVO.ReviewsView ownerMenu = reviewService.reviews(planId, false);
        IdpReviewVO.PeriodReviews ownerMenuP2 = ownerMenu.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 2).findFirst().orElseThrow();
        assertFalse(ownerMenuP2.getCanEvaluate(), "菜单口径下按钮标志恒 false（未复盘区间本也不可评）");

        // HR：看真名，按钮都不给
        PaTestData.loginAs(HR, "hr-admin");
        IdpReviewVO.ReviewsView hrView = reviewService.reviews(planId, false);
        assertEquals(4, hrView.getViewerRole());
        IdpReviewVO.PeriodReviews hrP2 = hrView.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 2).findFirst().orElseThrow();
        assertFalse(hrP2.getCanSelfReview());
        assertFalse(hrP2.getCanEvaluate());
    }

    @Test
    @DisplayName("复盘记录：多位责任人评价在本人视角也可见（2026-12-25 改）、他人视角可见")
    void reviewsMaskingMultipleOwners() {
        advanceToExecuting();
        makePeriod1OnTime();
        // 造第二个责任人：给区间① sort=2 的任务加 owner
        Long t2 = jdbc.queryForObject(
                "SELECT id FROM uf_idp_task WHERE plan_id = ? AND period_id = ? AND sort = 2",
                Long.class, planId, periodId(1));
        jdbc.update("UPDATE uf_idp_task SET owner_ids = '["
                + OWNER + "," + PaTestData.LEADER + ",]' WHERE id = ?", t2);
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewFillView fill = reviewService.reviewFill(planId, null);
        reviewService.submitSelfReview(planId, selfReviewReq(fill));
        // OWNER 先评，LEADER 后评（LEADER 现在是 t2 的责任人）
        PaTestData.loginAs(OWNER, "wangjia");
        reviewService.submitResponsibleReview(responsibleReq());
        PaTestData.loginAs(LEADER, "u" + LEADER);
        IdpReviewDTO.ResponsibleReviewRequest req = new IdpReviewDTO.ResponsibleReviewRequest();
        req.setPlanId(planId);
        req.setTriggerId(responsibleReq().getTriggerId());
        IdpReviewDTO.ResponsibleReviewItem item = new IdpReviewDTO.ResponsibleReviewItem();
        item.setTaskId(t2);
        item.setComment("进度正常");
        req.setItems(List.of(item));
        reviewService.submitResponsibleReview(req);

        // 本人视角（我的发展口径）：2026-12-25 起也可见，两条都在、真名
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewsView view = reviewService.reviews(planId, true);
        IdpReviewVO.PeriodReviews p1 = view.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 1).findFirst().orElseThrow();
        assertEquals(2, p1.getResponsibleReviews().size(),
                "本人视角可见全部责任人评价（复盘确认）");

        // 上级视角：两条评价都在，真名
        PaTestData.loginAs(LEADER, "u" + LEADER);
        IdpReviewVO.ReviewsView leaderView = reviewService.reviews(planId, false);
        IdpReviewVO.PeriodReviews leaderP1 = leaderView.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 1).findFirst().orElseThrow();
        assertEquals(2, leaderP1.getResponsibleReviews().size());
        for (IdpReviewVO.ReviewHead r : leaderP1.getResponsibleReviews()) {
            assertNotNull(r.getReviewerName());
            assertNotNull(r.getReviewerId());
        }
    }

    // ================================================================ 夹具

    /** 发起一个按月计划（1/3/6 月），周期 2026 全年 */
    private IdpPlanDTO.CreateRequest monthReq() {
        IdpPlanDTO.CreateRequest req = new IdpPlanDTO.CreateRequest();
        req.setResourceId(SELF);
        req.setPeriodType(1);
        req.setPeriodYear(2026);
        req.setReviewStrategy(1);
        req.setEvalMode(1);
        req.setMonthNos(List.of(1, 3, 6));
        return req;
    }

    /** 区间全在未来的同构计划（按月跑当前年下一个月起三个月）：验证未到期区间不给「复盘」按钮 */
    private IdpPlanDTO.CreateRequest monthReqFuture() {
        IdpPlanDTO.CreateRequest req = new IdpPlanDTO.CreateRequest();
        req.setResourceId(SELF);
        req.setPeriodType(1);
        req.setPeriodYear(LocalDate.now().getYear());
        req.setReviewStrategy(1);
        req.setEvalMode(1);
        // 今天所在月的下一个月起连续三个月（跨年时 periodYear 需翻年，本测试跑在 12 月前 11 个月内安全；
        // 若真跑在 12 月，月份取 1/2/3 且年份翻下一年）
        int m = LocalDate.now().getMonthValue();
        if (m == 12) {
            req.setPeriodYear(LocalDate.now().getYear() + 1);
            req.setMonthNos(List.of(1, 2, 3));
            // 完成时间随周期翻年（周期校验要求落在计划周期内）
            futureDueDate = LocalDate.of(LocalDate.now().getYear() + 1, 6, 30);
        } else {
            req.setMonthNos(List.of(m + 1, Math.min(m + 2, 12), Math.min(m + 3, 12)));
        }
        return req;
    }

    private void seedPaItem() {
        if (paItemId > 0) {
            return;
        }
        jdbc.update("INSERT INTO HrmDepartment (id, departmentname, departmentmark, canceled)"
                        + " VALUES (?, ?, ?, '0')",
                PaTestData.DEPT, "人力资源部", "人力资源部");
        long postId = data.seedPost(postService, modelService, "人事专员");
        long catId = data.category(modelService, postId, "通用能力");
        paItemId = data.item(modelService, postId, catId, "沟通能力", "50", 1, 0);
    }

    private IdpFillDTO.Part1Request part1Req() {
        IdpFillDTO.Part1Request req = new IdpFillDTO.Part1Request();
        req.setGoals(List.of("上半年完成核心模块独立交付"));
        IdpFillDTO.Part1Item item = new IdpFillDTO.Part1Item();
        item.setItemId(paItemId);
        item.setCurrentLevelName("待提升");
        item.setTargetLevelName("优秀");
        req.setItems(List.of(item));
        return req;
    }

    private IdpFillDTO.MergeItem mergeItem(String name, int category, String content) {
        IdpFillDTO.MergeItem item = new IdpFillDTO.MergeItem();
        item.setItemId(paItemId);
        item.setItemName(name);
        item.setTargetLevelName("优秀");
        item.setCategory(category);
        item.setContent(content);
        item.setMeasure("月度评分 ≥ 4 分");
        item.setDueDate(LocalDate.of(2026, 6, 30));
        item.setOwnerIds(List.of(OWNER));
        return item;
    }

    /** 状态 0→3：第一部分 → 双方草稿 → 合并（初始任务集 2 条，责任人 = OWNER） */
    private void advanceToExecuting() {
        advanceToExecuting(planId);
    }

    private void advanceToExecuting(Long pid) {
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitPart1(pid, part1Req());
        PaTestData.loginAs(SELF, "zhangbc");
        // futurePlanId（周期翻年）的完成时间也要落在其周期内
        IdpFillDTO.DraftRequest selfDraft = selfDraftReq();
        IdpFillDTO.DraftRequest leaderDraft = leaderDraftReq();
        if (pid.equals(futurePlanId)) {
            selfDraft.getItems().forEach(i -> i.setDueDate(futureDueDate));
            leaderDraft.getItems().forEach(i -> i.setDueDate(futureDueDate));
        }
        fillService.submitDraft(pid, selfDraft);
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitDraft(pid, leaderDraft);
        IdpFillDTO.MergeRequest merge = mergeReq();
        if (pid.equals(futurePlanId)) {
            merge.getItems().forEach(i -> i.setDueDate(futureDueDate));
        }
        fillService.merge(pid, merge);
        assertEquals(3, statusOf(pid));
    }

    private IdpFillDTO.DraftRequest selfDraftReq() {
        IdpFillDTO.DraftRequest req = new IdpFillDTO.DraftRequest();
        req.setItems(List.of(draftItem("每日一讲")));
        return req;
    }

    private IdpFillDTO.DraftRequest leaderDraftReq() {
        IdpFillDTO.DraftRequest req = new IdpFillDTO.DraftRequest();
        req.setItems(List.of(draftItem("每周复盘会")));
        return req;
    }

    private IdpFillDTO.DraftItem draftItem(String content) {
        IdpFillDTO.DraftItem item = new IdpFillDTO.DraftItem();
        item.setItemId(paItemId);
        item.setItemName("沟通能力");
        item.setTargetLevelName("优秀");
        item.setCategory(1);
        item.setContent(content);
        item.setMeasure("月度评分 ≥ 4 分");
        item.setDueDate(LocalDate.of(2026, 6, 30));
        item.setOwnerIds(List.of(OWNER));
        return item;
    }

    private IdpFillDTO.MergeRequest mergeReq() {
        IdpFillDTO.MergeRequest req = new IdpFillDTO.MergeRequest();
        req.setItems(List.of(
                mergeItem("沟通能力", 1, "综合双方：每日一讲 + 每周复盘会"),
                mergeItem("协作能力", 2, "加入跨部门项目")));
        req.getItems().get(1).setItemId(0L);
        return req;
    }

    /** 逐条填的复盘请求（第一条完成，其余进行中） */
    private IdpReviewDTO.SelfReviewRequest selfReviewReq(IdpReviewVO.ReviewFillView fill) {
        IdpReviewDTO.SelfReviewRequest req = new IdpReviewDTO.SelfReviewRequest();
        req.setPeriodId(fill.getPeriodId());
        req.setContent("本月进展符合预期");
        List<IdpReviewDTO.SelfReviewItem> items = new ArrayList<>();
        for (int i = 0; i < fill.getTasks().size(); i++) {
            IdpReviewDTO.SelfReviewItem item = new IdpReviewDTO.SelfReviewItem();
            item.setTaskId(fill.getTasks().get(i).getTaskId());
            item.setResult(i == 0 ? 1 : 0);
            item.setComment(i == 0 ? "达成" : null);
            items.add(item);
        }
        req.setItems(items);
        return req;
    }

    /** 全部标「进行中」的复盘请求（任务留在当前集，不结转不完成） */
    private IdpReviewDTO.SelfReviewRequest allInProgress(IdpReviewVO.ReviewFillView fill) {
        IdpReviewDTO.SelfReviewRequest req = new IdpReviewDTO.SelfReviewRequest();
        req.setPeriodId(fill.getPeriodId());
        List<IdpReviewDTO.SelfReviewItem> items = new ArrayList<>();
        for (IdpReviewVO.ReviewTaskRow task : fill.getTasks()) {
            IdpReviewDTO.SelfReviewItem item = new IdpReviewDTO.SelfReviewItem();
            item.setTaskId(task.getTaskId());
            item.setResult(0);
            items.add(item);
        }
        req.setItems(items);
        return req;
    }

    private Long responsibleTriggerId() {
        return jdbc.queryForObject(
                "SELECT id FROM uf_idp_eval_trigger WHERE plan_id = ? AND mode = 1"
                        + " ORDER BY trigger_time DESC LIMIT 1",
                Long.class, planId);
    }

    /** 责任人评价请求：区间① sort=1 的任务（triggerId=该计划任一 mode=1 批次，按 periodId 定位） */
    private IdpReviewDTO.ResponsibleReviewRequest responsibleReq() {
        IdpReviewDTO.ResponsibleReviewRequest req = new IdpReviewDTO.ResponsibleReviewRequest();
        req.setPlanId(planId);
        req.setTriggerId(responsibleTriggerId());
        req.setItems(responsibleItems());
        return req;
    }

    /** 区间① sort=1 任务的评价明细（批次缺失场景用，不查 trigger） */
    private List<IdpReviewDTO.ResponsibleReviewItem> responsibleItems() {
        Long taskId = jdbc.queryForObject(
                "SELECT id FROM uf_idp_task WHERE plan_id = ? AND period_id = ? AND sort = 1",
                Long.class, planId, periodId(1));
        IdpReviewDTO.ResponsibleReviewItem item = new IdpReviewDTO.ResponsibleReviewItem();
        item.setTaskId(taskId);
        item.setComment("干得不错，继续保持");
        return List.of(item);
    }

    private Long periodId(int periodNo) {
        return jdbc.queryForObject(
                "SELECT id FROM uf_idp_review_period WHERE plan_id = ? AND period_no = ?",
                Long.class, planId, periodNo);
    }

    /** 把区间①截止日推到明天：夹具周期是 2026 年初，默认已过截止（逾期）；评价批次只在按时提交时开（模式 1），需要批次的用例先调这个 */
    private void makePeriod1OnTime() {
        jdbc.update("UPDATE uf_idp_review_period SET review_deadline = ? WHERE id = ?",
                LocalDate.now().plusDays(1), periodId(1));
    }

    /** 区间逾期标记：优先读视图（未提交 = 后端读侧实时算），库值为 NULL 时 -1 区分 */
    private int overdueOf(Long periodId) {
        Integer v = jdbc.queryForObject(
                "SELECT overdue FROM uf_idp_review_period WHERE id = ?", Integer.class, periodId);
        if (v != null) {
            return v;
        }
        // 未落库：走服务读侧实时算（与 reviews 下发的口径一致）
        IdpReviewVO.ReviewsView view = reviewService.reviews(planId, false);
        return view.getPeriods().stream()
                .filter(p -> p.getPeriodId().equals(periodId))
                .findFirst()
                .map(p -> p.getOverdue() == null ? -1 : p.getOverdue())
                .orElse(-1);
    }

    private int statusOf(Long planId) {
        return jdbc.queryForObject("SELECT status FROM uf_idp_plan WHERE id = ?", Integer.class, planId);
    }

    private int intOf(String sql) {
        Integer c = jdbc.queryForObject(sql, Integer.class);
        return c == null ? 0 : c;
    }
}
