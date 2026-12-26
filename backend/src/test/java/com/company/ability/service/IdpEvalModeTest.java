package com.company.ability.service;

import com.company.ability.context.DimensionContext;
import com.company.ability.exception.BusinessException;
import com.company.ability.idp.service.IdpFillService;
import com.company.ability.idp.service.IdpPlanService;
import com.company.ability.idp.service.IdpReviewService;
import com.company.ability.idp.service.dto.IdpFillDTO;
import com.company.ability.idp.service.dto.IdpPlanDTO;
import com.company.ability.idp.service.dto.IdpReviewDTO;
import com.company.ability.idp.service.vo.IdpPlanVO;
import com.company.ability.idp.service.vo.IdpReviewVO;
import com.company.ability.idp.service.vo.IdpTodoVO;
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

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * IDP 责任人评价方式（sql/84，2026-12-17 定稿）专项测试：
 *
 * <ul>
 *   <li>模式 1「每次复盘」：按时提交开批次 + 推送；逾期补填不开不推；
 *       末区间按时提交也开（结转后责任人对最后一轮仍可评）。</li>
 *   <li>模式 2「复盘结束后评价」：自然结束（末区间复盘/提前完成）开一轮；
 *       HR 手动结束也开一轮；唯一索引兜底不重复开。</li>
 *   <li>评价与封存解耦：已结束计划评价照常提交；提交过不可改（40901）。</li>
 *   <li>待办按批次聚合：一次触发一条待办；全评完消失；忽略持久；
 *       新触发出新待办。</li>
 *   <li>评价与角色解耦：本人是责任人照样可评（按钮 + 提交）。</li>
 *   <li>跨批次：同任务在新批次可再评（新批次=新一轮评价）。</li>
 * </ul>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@DisplayName("IDP 责任人评价方式测试")
class IdpEvalModeTest {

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

    private static final long HR = PaTestData.RATER_B;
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
    }

    @AfterEach
    void tearDown() {
        DimensionContext.clear();
        PaTestData.logout();
    }

    // ================================================================ 模式 1：每次复盘

    @Test
    @DisplayName("模式 1：按时复盘提交开批次 + 推送；逾期补填不开不推")
    void mode1OnTimeTriggersLateDoesNot() {
        planId = planService.create(monthReq(1)).getId();
        advanceToExecuting(planId);

        // 按时提交（截止日推到明天）→ 批次 +1、OWNER 收推送
        makePeriodOnTime(planId, 1);
        PaTestData.loginAs(SELF, "zhangbc");
        reviewService.submitSelfReview(planId, allInProgress(reviewService.reviewFill(planId, periodId(planId, 1))));
        assertEquals(1, triggerCount(planId, 1), "按时提交开批次");
        assertEquals(1, pushCount(OWNER, "IDP 责任人待复盘确认"), "按时提交推送责任人");

        // 区间②逾期补填 → 不开批次、不推送
        PaTestData.loginAs(SELF, "zhangbc");
        reviewService.submitSelfReview(planId, allInProgress(reviewService.reviewFill(planId, periodId(planId, 2))));
        assertEquals(1, triggerCount(planId, 1), "逾期补填不开新批次");
        assertEquals(1, pushCount(OWNER, "IDP 责任人待复盘确认"), "逾期补填不推送");
    }

    @Test
    @DisplayName("模式 1：末区间按时提交也开批次（最后一轮评价）")
    void mode1LastIntervalTriggers() {
        planId = planService.create(monthReq(1)).getId();
        advanceToExecuting(planId);

        // 依次按时提交全部三个区间
        for (int no = 1; no <= 3; no++) {
            makePeriodOnTime(planId, no);
            PaTestData.loginAs(SELF, "zhangbc");
            reviewService.submitSelfReview(planId,
                    allInProgress(reviewService.reviewFill(planId, periodId(planId, no))));
        }
        // 末区间计划结束（周期到）；每次复盘各开一轮
        assertEquals(4, statusOf(planId));
        assertEquals(3, triggerCountAll(planId), "三个区间各开一轮批次");
    }

    // ================================================================ 模式 2：复盘结束后

    @Test
    @DisplayName("模式 2：自然结束（末区间复盘）开一轮 + 手动结束也开一轮（唯一索引不重复）")
    void mode2NaturalAndManualFinish() {
        planId = planService.create(monthReq(2)).getId();
        advanceToExecuting(planId);

        // 手动结束（区间还没全复盘）→ 开一轮（period_id=末区间）
        PaTestData.loginAs(HR, "hr-admin");
        IdpPlanDTO.FinishRequest fr = new IdpPlanDTO.FinishRequest();
        fr.setReason("提前收口");
        planService.finish(planId, fr);
        assertEquals(1, triggerCount(planId, 2), "手动结束开模式 2 批次");
        Long lastPeriodId = jdbc.queryForObject(
                "SELECT MAX(id) FROM uf_idp_review_period WHERE plan_id = ?", Long.class, planId);
        assertEquals(lastPeriodId, triggerPeriodOf(planId, 2), "period_id=末区间");
        assertEquals(1, pushCount(OWNER, "IDP 责任人待复盘确认"), "手动结束推送责任人");

        // 重复手动结束不可能（状态已 4），但同 plan+period+mode 唯一索引兜底验证：
        // 再造一次同键插入会撞唯一索引（业务上由 createEvalTrigger 捕获处理）
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_eval_trigger WHERE plan_id = ? AND mode = 2",
                Integer.class, planId));
    }

    @Test
    @DisplayName("模式 2：末区间复盘自然结束开一轮，责任人可评全计划任务集")
    void mode2NaturalFinish() {
        planId = planService.create(monthReq(2)).getId();
        advanceToExecuting(planId);

        // 依次提交三个区间（夹具逾期 → 不影响模式 2，只有计划结束才触发）
        for (int no = 1; no <= 3; no++) {
            PaTestData.loginAs(SELF, "zhangbc");
            reviewService.submitSelfReview(planId,
                    allInProgress(reviewService.reviewFill(planId, periodId(planId, no))));
        }
        assertEquals(4, statusOf(planId), "末区间复盘 → 计划结束");
        assertEquals(1, triggerCount(planId, 2), "自然结束开一轮");
        assertEquals(1, pushCount(OWNER, "IDP 责任人待复盘确认"), "自然结束推送责任人");

        // 责任人：已结束计划仍可评（评价与封存解耦）
        PaTestData.loginAs(OWNER, "wangjia");
        List<IdpReviewVO.ResponsibleTaskRow> mine = reviewService.responsibleTasks();
        assertFalse(mine.isEmpty(), "已结束计划的批次仍出现在我负责的任务里");
        assertTrue(mine.stream().allMatch(r -> r.getEvalMode() == 2), "批次标记模式 2");
        reviewService.submitResponsibleReview(responsibleReq());
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_idp_review WHERE plan_id = " + planId
                + " AND reviewer_role = 2"));
    }

    @Test
    @DisplayName("模式 2 逾期：区间逾期补填不影响（只有结束才触发）；全任务完成提前结束也触发")
    void mode2EarlyFinish() {
        planId = planService.create(monthReq(2)).getId();
        advanceToExecuting(planId);

        // 区间①全任务标完成 → 提前结束（end_type=2）
        makePeriodOnTime(planId, 1);
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewFillView fill = reviewService.reviewFill(planId, periodId(planId, 1));
        IdpReviewDTO.SelfReviewRequest req = allDone(fill);
        reviewService.submitSelfReview(planId, req);
        assertEquals(4, statusOf(planId), "全任务完成提前结束");
        assertEquals(2, endTypeOf(planId));
        assertEquals(1, triggerCount(planId, 2), "提前结束也开一轮");
    }

    // ================================================================ 待办聚合

    @Test
    @DisplayName("待办：一次触发一条待办；全评完消失；忽略持久；新触发出新待办")
    void todoLifecycleWithIgnore() {
        planId = planService.create(monthReq(1)).getId();
        advanceToExecuting(planId);
        makePeriodOnTime(planId, 1);

        PaTestData.loginAs(SELF, "zhangbc");
        reviewService.submitSelfReview(planId, allInProgress(reviewService.reviewFill(planId, periodId(planId, 1))));

        // 一条待办（type=5）
        IdpTodoVO.MyView owner = loginGet(OWNER);
        assertEquals(1, owner.getTodos().size());
        assertEquals(IdpTodoVO.T_EVALUATE, owner.getTodos().get(0).getType());
        Long triggerId = owner.getTodos().get(0).getTriggerId();
        assertNotNull(triggerId, "待办带 triggerId");

        // 评一部分 → 待办还在
        PaTestData.loginAs(OWNER, "wangjia");
        reviewService.submitResponsibleReview(responsibleReq());
        assertEquals(1, loginGet(OWNER).getTodos().size(), "只评一条任务，待办还在");

        // 忽略 → 待办消失（按批次按人持久）
        IdpReviewDTO.IgnoreEvalRequest ignore = new IdpReviewDTO.IgnoreEvalRequest();
        ignore.setPlanId(planId);
        ignore.setTriggerId(triggerId);
        reviewService.ignoreEvalTodo(ignore);
        assertEquals(0, loginGet(OWNER).getTodos().size(), "忽略后待办消失");
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_idp_eval_ignore WHERE trigger_id = "
                + triggerId + " AND user_id = " + OWNER));

        // 新触发（区间②按时复盘）→ 新待办又出现
        makePeriodOnTime(planId, 2);
        PaTestData.loginAs(SELF, "zhangbc");
        reviewService.submitSelfReview(planId, allInProgress(reviewService.reviewFill(planId, periodId(planId, 2))));
        IdpTodoVO.MyView owner2 = loginGet(OWNER);
        assertEquals(1, owner2.getTodos().size(), "新批次出新待办");
        assertNotEquals(triggerId, owner2.getTodos().get(0).getTriggerId(), "新待办是新批次");

        // 忽略新批次 → 又消失
        IdpReviewDTO.IgnoreEvalRequest ignore2 = new IdpReviewDTO.IgnoreEvalRequest();
        ignore2.setPlanId(planId);
        ignore2.setTriggerId(owner2.getTodos().get(0).getTriggerId());
        reviewService.ignoreEvalTodo(ignore2);
        assertEquals(0, loginGet(OWNER).getTodos().size());
    }

    @Test
    @DisplayName("待办：批次内负责的任务全评完 → 待办消失（不用忽略）")
    void todoDisappearsWhenAllEvaluated() {
        planId = planService.create(monthReq(1)).getId();
        advanceToExecuting(planId);
        makePeriodOnTime(planId, 1);

        PaTestData.loginAs(SELF, "zhangbc");
        reviewService.submitSelfReview(planId, allInProgress(reviewService.reviewFill(planId, periodId(planId, 1))));

        // 计划只有 1 条任务（merge 后一份任务集？）——夹具 merge 出 2 条任务的话逐条评完
        PaTestData.loginAs(OWNER, "wangjia");
        List<Long> taskIds = jdbc.queryForList(
                "SELECT id FROM uf_idp_task WHERE plan_id = ? ORDER BY sort", Long.class, planId);
        for (Long taskId : taskIds) {
            IdpReviewDTO.ResponsibleReviewRequest req = new IdpReviewDTO.ResponsibleReviewRequest();
            req.setPlanId(planId);
            req.setTriggerId(responsibleTriggerId(planId));
            IdpReviewDTO.ResponsibleReviewItem item = new IdpReviewDTO.ResponsibleReviewItem();
            item.setTaskId(taskId);
            item.setComment("逐条评");
            req.setItems(List.of(item));
            reviewService.submitResponsibleReview(req);
        }
        assertEquals(0, loginGet(OWNER).getTodos().size(), "全评完待办消失");
    }

    // ================================================================ 角色解耦 / 跨批次

    @Test
    @DisplayName("角色解耦：本人兼责任人 → 按钮照发、评价照提（不再被本人身份挡）")
    void selfAsOwnerCanEvaluate() {
        planId = planService.create(monthReq(1)).getId();
        advanceToExecuting(planId);
        makePeriodOnTime(planId, 1);
        // 把任务责任人改成本人
        jdbc.update("UPDATE uf_idp_task SET owner_ids = ? WHERE plan_id = ?",
                "[" + SELF + ",]", planId);

        PaTestData.loginAs(SELF, "zhangbc");
        reviewService.submitSelfReview(planId, allInProgress(reviewService.reviewFill(planId, periodId(planId, 1))));

        // 我的视角（maskSelf=true）：批次开着、本人有任务未评 → 按钮发
        IdpReviewVO.ReviewsView selfView = reviewService.reviews(planId, true);
        IdpReviewVO.PeriodReviews p1 = selfView.getPeriods().stream()
                .filter(p -> p.getPeriodNo() == 1).findFirst().orElseThrow();
        assertNotNull(p1.getTriggerId(), "批次 ID 下发");
        assertTrue(p1.getCanEvaluate(), "本人兼责任人照样给评价按钮");
        assertFalse(p1.getEvaluableTasks().isEmpty(), "可评任务集非空");

        // 提交也通（viewerRole=本人 不再拦）
        Long taskId = jdbc.queryForObject(
                "SELECT id FROM uf_idp_task WHERE plan_id = ? AND sort = 1", Long.class, planId);
        IdpReviewDTO.ResponsibleReviewRequest req = new IdpReviewDTO.ResponsibleReviewRequest();
        req.setPlanId(planId);
        req.setTriggerId(p1.getTriggerId());
        IdpReviewDTO.ResponsibleReviewItem item = new IdpReviewDTO.ResponsibleReviewItem();
        item.setTaskId(taskId);
        item.setComment("自己评自己");
        req.setItems(List.of(item));
        reviewService.submitResponsibleReview(req);
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_idp_review WHERE plan_id = " + planId
                + " AND reviewer_role = 2 AND reviewer_id = " + SELF));
    }

    @Test
    @DisplayName("跨批次：同任务在新批次可再评（提交过不可改，但新批次=新一轮）")
    void crossBatchReEvaluation() {
        planId = planService.create(monthReq(1)).getId();
        advanceToExecuting(planId);
        makePeriodOnTime(planId, 1);

        PaTestData.loginAs(SELF, "zhangbc");
        reviewService.submitSelfReview(planId, allInProgress(reviewService.reviewFill(planId, periodId(planId, 1))));
        PaTestData.loginAs(OWNER, "wangjia");
        reviewService.submitResponsibleReview(responsibleReq());
        // 同批次同任务再评 → 40901（responsibleReq 自选未评任务，这里固定它刚评过的那条）
        Long firstTaskId = jdbc.queryForObject(
                "SELECT i.task_id FROM uf_idp_review r JOIN uf_idp_review_item i ON i.review_id = r.id"
                        + " WHERE r.plan_id = ? AND r.reviewer_role = 2 AND r.reviewer_id = ?"
                        + " ORDER BY i.id LIMIT 1", Long.class, planId, OWNER);
        IdpReviewDTO.ResponsibleReviewRequest dupReq = new IdpReviewDTO.ResponsibleReviewRequest();
        dupReq.setPlanId(planId);
        dupReq.setTriggerId(responsibleTriggerId(planId));
        IdpReviewDTO.ResponsibleReviewItem dupItem = new IdpReviewDTO.ResponsibleReviewItem();
        dupItem.setTaskId(firstTaskId);
        dupItem.setComment("重复评");
        dupReq.setItems(List.of(dupItem));
        BusinessException dup = assertThrows(BusinessException.class,
                () -> reviewService.submitResponsibleReview(dupReq));
        assertEquals(40901, dup.getCode());

        // 新批次（区间②按时复盘）→ 同任务可再评
        makePeriodOnTime(planId, 2);
        PaTestData.loginAs(SELF, "zhangbc");
        reviewService.submitSelfReview(planId, allInProgress(reviewService.reviewFill(planId, periodId(planId, 2))));
        PaTestData.loginAs(OWNER, "wangjia");
        reviewService.submitResponsibleReview(responsibleReq());
        assertEquals(2, intOf("SELECT COUNT(*) FROM uf_idp_review WHERE plan_id = " + planId
                + " AND reviewer_role = 2"), "两个批次各一条评价头");
    }

    @Test
    @DisplayName("创建校验：evalMode 非 1/2 → 400；发起 log 记录评价方式")
    void createValidation() {
        IdpPlanDTO.CreateRequest bad = monthReq(1);
        bad.setEvalMode(3);
        BusinessException e = assertThrows(BusinessException.class, () -> planService.create(bad));
        assertEquals(400, e.getCode());

        // 合法：log 里带「评价方式=复盘结束后」
        planId = planService.create(monthReq(2)).getId();
        assertTrue(intOf("SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = " + planId
                + " AND action = '发起' AND detail LIKE '%评价方式=复盘结束后%'") == 1);
        assertEquals(2, evalModeOf(planId));
    }

    // ================================================================ 夹具

    private IdpTodoVO.MyView loginGet(long resourceId) {
        PaTestData.loginAs(resourceId, "u" + resourceId);
        return planService.myWorkspace();
    }

    private void advanceToExecuting(Long pid) {
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitPart1(pid, part1Req());
        PaTestData.loginAs(SELF, "zhangbc");
        fillService.submitDraft(pid, selfDraftReq());
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitDraft(pid, leaderDraftReq());
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.merge(pid, mergeReq());
        assertEquals(3, statusOf(pid));
    }

    private IdpPlanDTO.CreateRequest monthReq(int evalMode) {
        IdpPlanDTO.CreateRequest req = new IdpPlanDTO.CreateRequest();
        req.setResourceId(SELF);
        req.setPeriodType(1);
        req.setPeriodYear(2026);
        req.setReviewStrategy(1);
        req.setEvalMode(evalMode);
        req.setMonthNos(List.of(1, 3, 6));
        return req;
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

    private IdpReviewDTO.SelfReviewRequest allInProgress(IdpReviewVO.ReviewFillView fill) {
        IdpReviewDTO.SelfReviewRequest req = new IdpReviewDTO.SelfReviewRequest();
        req.setPeriodId(fill.getPeriodId());
        req.setContent("本月进展符合预期");
        List<IdpReviewDTO.SelfReviewItem> items = new ArrayList<>();
        for (IdpReviewVO.ReviewTaskRow t : fill.getTasks()) {
            IdpReviewDTO.SelfReviewItem item = new IdpReviewDTO.SelfReviewItem();
            item.setTaskId(t.getTaskId());
            item.setResult(0);
            items.add(item);
        }
        req.setItems(items);
        return req;
    }

    private IdpReviewDTO.SelfReviewRequest allDone(IdpReviewVO.ReviewFillView fill) {
        IdpReviewDTO.SelfReviewRequest req = allInProgress(fill);
        req.getItems().forEach(i -> i.setResult(1));
        return req;
    }

    private IdpReviewDTO.ResponsibleReviewRequest responsibleReq() {
        IdpReviewDTO.ResponsibleReviewRequest req = new IdpReviewDTO.ResponsibleReviewRequest();
        req.setPlanId(planId);
        req.setTriggerId(responsibleTriggerId(planId));
        // 夹具 merge 出 2 条任务（sort 1/2）：取未评的第一条
        List<Long> ownedTaskIds = jdbc.queryForList(
                "SELECT t.id FROM uf_idp_task t WHERE t.plan_id = ? ORDER BY t.sort", Long.class, planId);
        List<Long> evaluated = jdbc.queryForList(
                "SELECT i.task_id FROM uf_idp_review r JOIN uf_idp_review_item i ON i.review_id = r.id"
                        + " WHERE r.plan_id = ? AND r.reviewer_role = 2 AND r.reviewer_id = ?",
                Long.class, planId, OWNER);
        Long taskId = ownedTaskIds.stream().filter(t -> !evaluated.contains(t)).findFirst()
                .orElseThrow(() -> new AssertionError("夹具异常：没有可评的任务"));
        IdpReviewDTO.ResponsibleReviewItem item = new IdpReviewDTO.ResponsibleReviewItem();
        item.setTaskId(taskId);
        item.setComment("干得不错，继续保持");
        req.setItems(List.of(item));
        return req;
    }

    private Long responsibleTriggerId(Long pid) {
        return jdbc.queryForObject(
                "SELECT id FROM uf_idp_eval_trigger WHERE plan_id = ?"
                        + " ORDER BY trigger_time DESC LIMIT 1",
                Long.class, pid);
    }

    private Long periodId(Long pid, int periodNo) {
        return jdbc.queryForObject(
                "SELECT id FROM uf_idp_review_period WHERE plan_id = ? AND period_no = ?",
                Long.class, pid, periodNo);
    }

    /** 把某区间截止日推到明天（夹具周期 2026 年初，默认已逾期） */
    private void makePeriodOnTime(Long pid, int periodNo) {
        jdbc.update("UPDATE uf_idp_review_period SET review_deadline = ? WHERE id = ?",
                LocalDate.now().plusDays(1), periodId(pid, periodNo));
    }

    private int triggerCount(Long pid, int mode) {
        return intOf("SELECT COUNT(*) FROM uf_idp_eval_trigger WHERE plan_id = " + pid
                + " AND mode = " + mode);
    }

    private int triggerCountAll(Long pid) {
        return intOf("SELECT COUNT(*) FROM uf_idp_eval_trigger WHERE plan_id = " + pid);
    }

    private Long triggerPeriodOf(Long pid, int mode) {
        return jdbc.queryForObject(
                "SELECT period_id FROM uf_idp_eval_trigger WHERE plan_id = ? AND mode = ?",
                Long.class, pid, mode);
    }

    private int pushCount(long receiverId, String title) {
        return intOf("SELECT COUNT(*) FROM uf_push_msg WHERE receiver_id = " + receiverId
                + " AND title = '" + title + "'");
    }

    private int statusOf(Long pid) {
        return jdbc.queryForObject("SELECT status FROM uf_idp_plan WHERE id = ?", Integer.class, pid);
    }

    private int endTypeOf(Long pid) {
        return jdbc.queryForObject("SELECT end_type FROM uf_idp_plan WHERE id = ?", Integer.class, pid);
    }

    private int evalModeOf(Long pid) {
        return jdbc.queryForObject("SELECT eval_mode FROM uf_idp_plan WHERE id = ?", Integer.class, pid);
    }

    private int intOf(String sql) {
        Integer c = jdbc.queryForObject(sql, Integer.class);
        return c == null ? 0 : c;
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
}
