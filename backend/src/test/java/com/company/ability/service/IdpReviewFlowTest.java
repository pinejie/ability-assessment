package com.company.ability.service;

import com.company.ability.context.DimensionContext;
import com.company.ability.exception.BusinessException;
import com.company.ability.idp.service.IdpFillService;
import com.company.ability.idp.service.IdpPlanService;
import com.company.ability.idp.service.IdpReviewService;
import com.company.ability.idp.service.dto.IdpFillDTO;
import com.company.ability.idp.service.dto.IdpPlanDTO;
import com.company.ability.idp.service.dto.IdpReviewDTO;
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
 * <p>重点：复盘提交五步事务的每一步都要可断言——区间状态推进、逾期态自动判定、
 * 进度 +1/N、结转规则（未完成结转/已完成不结转）、末区间周期到 / 提前完成；
 * 以及接口 13 的 owner_ids LIKE 路由与接口 14 的闸门。</p>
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
    private long paItemId;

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
    }

    @AfterEach
    void tearDown() {
        DimensionContext.clear();
        PaTestData.logout();
    }

    // ================================================================ 接口 12：区间复盘

    @Test
    @DisplayName("复盘：区间①逐条填完后 1→3 落 2 已提交，区间②结转生成批次并置进行中")
    void submitReviewCarriesOver() {
        advanceToExecuting();

        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewFillView fill = reviewService.reviewFill(planId, null);
        assertEquals(1, fill.getPeriodNo(), "当前进行中区间 = 区间①");
        assertEquals(2, fill.getTasks().size());
        assertFalse(fill.getSubmitted());

        // 全部标「进行中」→ 两条都结转到区间②
        IdpReviewDTO.SelfReviewRequest req = allInProgress(fill);
        reviewService.submitSelfReview(planId, req);

        // 区间行：① 已提交，② 进行中
        assertEquals(2, intOf("SELECT status FROM uf_idp_review_period WHERE plan_id = " + planId
                + " AND period_no = 1"));
        assertEquals(1, intOf("SELECT status FROM uf_idp_review_period WHERE plan_id = " + planId
                + " AND period_no = 2"));
        // current_period_id 推进到区间②
        Long cur = jdbc.queryForObject(
                "SELECT current_period_id FROM uf_idp_plan WHERE id = ?", Long.class, planId);
        assertEquals(2, (int) jdbc.queryForObject(
                "SELECT period_no FROM uf_idp_review_period WHERE id = ?", Integer.class, cur));
        // 进度 +1/3
        assertEquals(1, intOf("SELECT done_period_count FROM uf_idp_plan WHERE id = " + planId));
        assertEquals(0, BigDecimal.valueOf(33.33).compareTo(
                jdbc.queryForObject("SELECT total_progress FROM uf_idp_plan WHERE id = ?",
                        BigDecimal.class, planId)));
        // 结转：区间②批次 2 条（两条任务都标「进行中」→ 全结转）
        Long p2 = periodId(2);
        assertEquals(2, intOf("SELECT COUNT(*) FROM uf_idp_task WHERE plan_id = " + planId
                + " AND period_id = " + p2));
        // 区间①任务保持进行中（0），未标完成
        assertEquals(2, intOf("SELECT COUNT(*) FROM uf_idp_task WHERE plan_id = " + planId
                + " AND period_id = " + periodId(1) + " AND status = 0"));
        // 复盘头 + 行
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_idp_review WHERE plan_id = " + planId
                + " AND reviewer_role = 1"));
        assertEquals(2, intOf("SELECT COUNT(*) FROM uf_idp_review_item"));
        // log
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = " + planId
                + " AND action = '区间复盘'"));
        // 责任人收到待评价通知（新区间开启）
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_push_msg WHERE receiver_id = " + OWNER
                + " AND title = 'IDP 责任人待评价'"));
        // 计划仍在执行中
        assertEquals(3, statusOf(planId));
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
        // 区间①提交后 → 区间②结转（只有未完成那一条）
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_idp_task WHERE plan_id = " + planId
                + " AND period_id = " + periodId(2)));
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
    @DisplayName("复盘：同区间重复提交 40901（区间已置 2 不是进行中）")
    void reviewDuplicateRejected() {
        advanceToExecuting();
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewFillView fill = reviewService.reviewFill(planId, null);
        reviewService.submitSelfReview(planId, selfReviewReq(fill));

        BusinessException e = assertThrows(BusinessException.class,
                () -> reviewService.submitSelfReview(planId, selfReviewReq(fill)));
        assertEquals(40902, e.getCode());
        assertTrue(e.getMessage().contains("当前进行中"));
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
        // 回看页再提交 → 区间不是进行中 → 40902
        BusinessException e = assertThrows(BusinessException.class,
                () -> reviewService.submitSelfReview(planId, selfReviewReq(again)));
        assertEquals(40902, e.getCode());
    }

    // ================================================================ 结束判定

    @Test
    @DisplayName("末区间复盘验收 → 计划结束 end_type=1 周期到")
    void lastPeriodFinishesPlan() {
        advanceToExecuting();
        PaTestData.loginAs(SELF, "zhangbc");
        // 区间①：全进行中（结转 2 条）
        reviewService.submitSelfReview(planId, allInProgress(reviewService.reviewFill(planId, null)));
        // 区间②：全进行中（结转 2 条到末区间）
        IdpReviewVO.ReviewFillView second = reviewService.reviewFill(planId, null);
        assertEquals(2, second.getPeriodNo());
        reviewService.submitSelfReview(planId, allInProgress(second));
        // 区间③（末区间）：全标完成 → 周期到
        IdpReviewVO.ReviewFillView third = reviewService.reviewFill(planId, null);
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
    @DisplayName("提前完成：全部批次任务完成且下一区间无可结转 → end_type=2")
    void earlyFinish() {
        advanceToExecuting();
        // 区间①两条任务全部标完成 → 区间②结转 0 条 → 提前完成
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
        // 区间②没有批次（无可结转）
        assertEquals(0, intOf("SELECT COUNT(*) FROM uf_idp_task WHERE plan_id = " + planId
                + " AND period_id = " + periodId(2)));
        // 区间②被推进为进行中后计划提前结束（状态推进先于结束判定）
        assertEquals(1, intOf("SELECT status FROM uf_idp_review_period WHERE plan_id = " + planId
                + " AND period_no = 2"));
    }

    // ================================================================ 接口 11：复盘记录

    @Test
    @DisplayName("复盘记录：按区间分组，本人复盘+责任人评价+批次统计都在；四角色可读")
    void reviewsView() {
        advanceToExecuting();
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewFillView fill = reviewService.reviewFill(planId, null);
        reviewService.submitSelfReview(planId, selfReviewReq(fill));
        // 责任人评一条
        PaTestData.loginAs(OWNER, "wangjia");
        reviewService.submitResponsibleReview(responsibleReq());

        // 本人视角
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewsView view = reviewService.reviews(planId);
        assertEquals(3, view.getPeriods().size());
        IdpReviewVO.PeriodReviews p1 = view.getPeriods().get(0);
        assertEquals(2, p1.getStatus(), "区间①已提交");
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
        assertEquals(3, reviewService.reviews(planId).getPeriods().size());
        PaTestData.loginAs(OWNER, "wangjia");
        assertEquals(3, reviewService.reviews(planId).getPeriods().size());
        PaTestData.loginAs(HR, "hr-admin");
        assertEquals(3, reviewService.reviews(planId).getPeriods().size());

        // 无关人员不可读（40903）
        jdbc.update("INSERT INTO HrmResource (id, lastname, status, loginid, workcode, departmentid,"
                        + " jobtitle, managerid, subcompanyid1) VALUES (8199, '无关者', 1, 'wuguan', 'W8199', ?, 1, 0, ?)",
                PaTestData.DEPT, PaTestData.SUBCOMPANY);
        PaTestData.loginAs(8199, "wuguan");
        BusinessException e = assertThrows(BusinessException.class, () -> reviewService.reviews(planId));
        assertEquals(40903, e.getCode());
    }

    // ================================================================ 接口 13/14：责任人

    @Test
    @DisplayName("我负责的任务：跨计划 owner_ids LIKE 路由，待评/已评状态正确")
    void responsibleTasksRouting() {
        advanceToExecuting();

        // 未评：夹具两条任务 owner 都是 OWNER → 2 行
        PaTestData.loginAs(OWNER, "wangjia");
        List<IdpReviewVO.ResponsibleTaskRow> mine = reviewService.responsibleTasks();
        assertEquals(2, mine.size());
        assertFalse(mine.get(0).getEvaluated());
        assertEquals(planId, mine.get(0).getPlanId());
        assertEquals(1, mine.get(0).getPeriodNo());
        assertEquals("张被测", mine.get(0).getResourceName());

        // 提交评价后（评价按 plan:period 记一次）→ 区间① 全部已评
        reviewService.submitResponsibleReview(responsibleReq());
        List<IdpReviewVO.ResponsibleTaskRow> after = reviewService.responsibleTasks();
        assertEquals(2, after.size());
        assertTrue(after.get(0).getEvaluated());

        // 非责任人看不到
        PaTestData.loginAs(PaTestData.RATER_B, "zhaoyi");
        assertEquals(0, reviewService.responsibleTasks().size());
    }

    @Test
    @DisplayName("我负责的任务：区间②结转开启后路由含新区间任务")
    void responsibleTasksAcrossPeriods() {
        advanceToExecuting();
        PaTestData.loginAs(SELF, "zhangbc");
        // 区间①全进行中 → 结转 2 条到区间②
        reviewService.submitSelfReview(planId, allInProgress(reviewService.reviewFill(planId, null)));

        PaTestData.loginAs(OWNER, "wangjia");
        List<IdpReviewVO.ResponsibleTaskRow> mine = reviewService.responsibleTasks();
        // 区间① 2 条（未评）+ 区间② 2 条结转（未评）
        assertEquals(4, mine.size());
        assertEquals(2, mine.stream().filter(r -> r.getPeriodNo() == 1).count());
        assertEquals(2, mine.stream().filter(r -> r.getPeriodNo() == 2).count());
    }

    @Test
    @DisplayName("责任人评价：owner_ids 不含本人的任务不可评（40903）")
    void responsibleReviewOwnership() {
        advanceToExecuting();
        PaTestData.loginAs(OWNER, "wangjia");
        Long taskId = jdbc.queryForObject(
                "SELECT id FROM uf_idp_task WHERE plan_id = ? AND period_id = ? AND sort = 1",
                Long.class, planId, periodId(1));
        // 把这条任务的责任人改成别人
        jdbc.update("UPDATE uf_idp_task SET owner_ids = '[9999,]' WHERE id = ?", taskId);
        IdpReviewDTO.ResponsibleReviewRequest req = new IdpReviewDTO.ResponsibleReviewRequest();
        req.setPlanId(planId);
        req.setPeriodId(periodId(1));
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
    @DisplayName("责任人评价：每区间每责任人一次（40901）；评价可空；区间未开始不可评（40902）")
    void responsibleReviewGates() {
        advanceToExecuting();
        PaTestData.loginAs(OWNER, "wangjia");
        reviewService.submitResponsibleReview(responsibleReq());
        // 重复提交 → 40901（唯一索引兜底）
        BusinessException e = assertThrows(BusinessException.class,
                () -> reviewService.submitResponsibleReview(responsibleReq()));
        assertEquals(40901, e.getCode());
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_idp_review WHERE plan_id = " + planId
                + " AND reviewer_role = 2"));

        // 未开始区间（区间③）不可评
        IdpReviewDTO.ResponsibleReviewRequest future = new IdpReviewDTO.ResponsibleReviewRequest();
        future.setPlanId(planId);
        future.setPeriodId(periodId(3));
        future.setItems(responsibleReq().getItems());
        BusinessException e2 = assertThrows(BusinessException.class,
                () -> reviewService.submitResponsibleReview(future));
        assertEquals(40902, e2.getCode());
    }

    @Test
    @DisplayName("评价落库：review 头 content 为空，逐任务行 result 为空、comment 落库")
    void responsibleReviewPersists() {
        advanceToExecuting();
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
    @DisplayName("复盘记录：本人看责任人评价脱敏为责任人1/责任人2；上级/责任人本人看真名；按钮标志正确")
    void reviewsMaskingAndFlags() {
        advanceToExecuting();
        // 本人先提交区间①复盘（触发通知责任人）
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewFillView fill = reviewService.reviewFill(planId, null);
        reviewService.submitSelfReview(planId, selfReviewReq(fill));
        // 责任人评价区间①
        PaTestData.loginAs(OWNER, "wangjia");
        reviewService.submitResponsibleReview(responsibleReq());

        // 本人：责任人评价脱敏为「责任人1」；自己的复盘给真名
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewsView selfView = reviewService.reviews(planId);
        assertEquals(1, selfView.getViewerRole());
        IdpReviewVO.PeriodReviews selfP1 = selfView.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 1).findFirst().orElseThrow();
        assertEquals(1, selfP1.getResponsibleReviews().size());
        assertEquals("责任人1", selfP1.getResponsibleReviews().get(0).getDisplayName());
        assertNull(selfP1.getResponsibleReviews().get(0).getReviewerName(), "本人视角不应拿到真名");
        assertNull(selfP1.getResponsibleReviews().get(0).getReviewerId(), "本人视角不应拿到 reviewerId");
        // 区间①本人已提交复盘 → canSelfReview=false；区间②进行中未提交 → true
        assertFalse(selfP1.getCanSelfReview());
        IdpReviewVO.PeriodReviews selfP2 = selfView.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 2).findFirst().orElseThrow();
        assertTrue(selfP2.getCanSelfReview());
        assertFalse(selfP2.getCanEvaluate(), "本人不是责任人，不给评价按钮");
        // 评价过的区间给「查看」数据源：selfReview 非空
        assertNotNull(selfP1.getSelfReview());

        // 上级：看真名；canSelfReview=false
        PaTestData.loginAs(LEADER, "u" + LEADER);
        IdpReviewVO.ReviewsView leaderView = reviewService.reviews(planId);
        assertEquals(2, leaderView.getViewerRole());
        IdpReviewVO.PeriodReviews leaderP1 = leaderView.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 1).findFirst().orElseThrow();
        assertEquals("王甲", leaderP1.getResponsibleReviews().get(0).getDisplayName(),
                "上级看责任人真名");

        // 责任人：自己的评价给真名；canEvaluate=false（已评过）；区间② canEvaluate=true
        PaTestData.loginAs(OWNER, "wangjia");
        IdpReviewVO.ReviewsView ownerView = reviewService.reviews(planId);
        assertEquals(3, ownerView.getViewerRole());
        IdpReviewVO.PeriodReviews ownerP1 = ownerView.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 1).findFirst().orElseThrow();
        assertEquals("王甲", ownerP1.getResponsibleReviews().get(0).getDisplayName(),
                "责任人看自己的评价给真名");
        assertFalse(ownerP1.getCanEvaluate());
        assertFalse(ownerP1.getCanSelfReview(), "责任人不是培养对象，不给复盘按钮");
        IdpReviewVO.PeriodReviews ownerP2 = ownerView.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 2).findFirst().orElseThrow();
        assertTrue(ownerP2.getCanEvaluate());
        assertEquals(1, ownerP2.getEvaluableTasks().size(),
                "区间②只结转 1 条未完成任务（sort=1 标完成不结转），责任人 = OWNER");

        // HR：看真名，按钮都不给
        PaTestData.loginAs(HR, "hr-admin");
        IdpReviewVO.ReviewsView hrView = reviewService.reviews(planId);
        assertEquals(4, hrView.getViewerRole());
        IdpReviewVO.PeriodReviews hrP2 = hrView.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 2).findFirst().orElseThrow();
        assertFalse(hrP2.getCanSelfReview());
        assertFalse(hrP2.getCanEvaluate());
    }

    @Test
    @DisplayName("复盘记录：多位责任人按提交顺序编号责任人1/2；本人视角全部脱敏")
    void reviewsMaskingMultipleOwners() {
        advanceToExecuting();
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
        req.setPeriodId(periodId(1));
        IdpReviewDTO.ResponsibleReviewItem item = new IdpReviewDTO.ResponsibleReviewItem();
        item.setTaskId(t2);
        item.setComment("进度正常");
        req.setItems(List.of(item));
        reviewService.submitResponsibleReview(req);

        // 本人视角：按提交顺序 = 责任人1（OWNER）、责任人2（LEADER）
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewsView view = reviewService.reviews(planId);
        IdpReviewVO.PeriodReviews p1 = view.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 1).findFirst().orElseThrow();
        assertEquals(2, p1.getResponsibleReviews().size());
        assertEquals("责任人1", p1.getResponsibleReviews().get(0).getDisplayName());
        assertEquals("责任人2", p1.getResponsibleReviews().get(1).getDisplayName());
        // 两条都拿不到真名与 reviewerId
        for (IdpReviewVO.ReviewHead r : p1.getResponsibleReviews()) {
            assertNull(r.getReviewerName());
            assertNull(r.getReviewerId());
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
        req.setMonthNos(List.of(1, 3, 6));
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

    /** 状态 0→3：第一部分 → 双方草稿 → 合并（区间①批次 2 条，责任人 = OWNER） */
    private void advanceToExecuting() {
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitPart1(planId, part1Req());
        PaTestData.loginAs(SELF, "zhangbc");
        fillService.submitDraft(planId, selfDraftReq());
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitDraft(planId, leaderDraftReq());
        fillService.merge(planId, mergeReq());
        assertEquals(3, statusOf(planId));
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

    /** 全部标「进行中」的复盘请求（全部结转到下一区间） */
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

    /** 责任人评价请求：区间① sort=1 的任务 */
    private IdpReviewDTO.ResponsibleReviewRequest responsibleReq() {
        Long taskId = jdbc.queryForObject(
                "SELECT id FROM uf_idp_task WHERE plan_id = ? AND period_id = ? AND sort = 1",
                Long.class, planId, periodId(1));
        IdpReviewDTO.ResponsibleReviewRequest req = new IdpReviewDTO.ResponsibleReviewRequest();
        req.setPlanId(planId);
        req.setPeriodId(periodId(1));
        IdpReviewDTO.ResponsibleReviewItem item = new IdpReviewDTO.ResponsibleReviewItem();
        item.setTaskId(taskId);
        item.setComment("干得不错，继续保持");
        req.setItems(List.of(item));
        return req;
    }

    private Long periodId(int periodNo) {
        return jdbc.queryForObject(
                "SELECT id FROM uf_idp_review_period WHERE plan_id = ? AND period_no = ?",
                Long.class, planId, periodNo);
    }

    private int statusOf(Long planId) {
        return jdbc.queryForObject("SELECT status FROM uf_idp_plan WHERE id = ?", Integer.class, planId);
    }

    private int intOf(String sql) {
        Integer c = jdbc.queryForObject(sql, Integer.class);
        return c == null ? 0 : c;
    }
}
