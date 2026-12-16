package com.company.ability.service;

import com.company.ability.context.DimensionContext;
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
 * IDP 个人工作台（我的发展页）测试：待办与提醒同源——
 * 每个状态流转的用例都断言「此时待办里有什么、办完后还剩什么」。
 *
 * <p>与 IdpFillFlowTest / IdpReviewFlowTest 同一套夹具（PaTestData），
 * 延续「闸门顺序与闸门内容」断言哲学。</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@DisplayName("IDP 个人工作台测试")
class IdpWorkspaceTest {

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
        IdpPlanVO.Detail d = planService.create(monthReq());
        planId = d.getId();
    }

    @AfterEach
    void tearDown() {
        DimensionContext.clear();
        PaTestData.logout();
    }

    // ================================================================ 待办：填写链路

    @Test
    @DisplayName("发起后：上级待办有「填第一部分」，本人待办为空且我的计划有这一条")
    void todoPart1ForLeader() {
        IdpTodoVO.MyView leader = loginGet(LEADER);
        assertTodoTypes(leader, IdpTodoVO.T_FILL_PART1);
        assertEquals(1, leader.getTodos().size());

        IdpTodoVO.MyView self = loginGet(SELF);
        assertTrue(self.getTodos().isEmpty());
        assertEquals(1, self.getMyPlans().size());
    }

    @Test
    @DisplayName("第一部分提交后：上级的填第一部分消失，双方各自有「填行动计划」")
    void todoDraftBoth() {
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitPart1(planId, part1Req());

        assertTodoTypes(loginGet(LEADER), IdpTodoVO.T_FILL_DRAFT);
        assertTodoTypes(loginGet(SELF), IdpTodoVO.T_FILL_DRAFT);
    }

    @Test
    @DisplayName("本人交草稿：本人待办消失上级仍有；上级也交：上级待合并本人空")
    void todoDraftThenMerge() {
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitPart1(planId, part1Req());
        PaTestData.loginAs(SELF, "zhangbc");
        fillService.submitDraft(planId, selfDraftReq());

        assertTrue(loginGet(SELF).getTodos().isEmpty());
        assertTodoTypes(loginGet(LEADER), IdpTodoVO.T_FILL_DRAFT);

        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitDraft(planId, leaderDraftReq());
        assertTodoTypes(loginGet(LEADER), IdpTodoVO.T_MERGE);
        assertTrue(loginGet(SELF).getTodos().isEmpty());
    }

    @Test
    @DisplayName("驳回重开：双方各自重新出现「填行动计划」，重新提交后按原状态流转")
    void todoDraftAfterReject() {
        advanceToMerging();
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.reject(planId, rejectReq("第一部分目标太虚"));

        // 驳回后：双方都出现填行动计划（log 计数口径：本轮都没交）
        assertTodoTypes(loginGet(LEADER), IdpTodoVO.T_FILL_DRAFT);
        assertTodoTypes(loginGet(SELF), IdpTodoVO.T_FILL_DRAFT);

        // 双方重新提交 → 又回到待合并
        PaTestData.loginAs(SELF, "zhangbc");
        fillService.submitDraft(planId, selfDraftReq());
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitDraft(planId, leaderDraftReq());
        assertTodoTypes(loginGet(LEADER), IdpTodoVO.T_MERGE);
    }

    // ================================================================ 待办：复盘链路

    @Test
    @DisplayName("合并生效：上级待办清空，本人有区间①复盘；复盘提交后消失")
    void todoReviewLifecycle() {
        advanceToExecuting();

        assertTrue(loginGet(LEADER).getTodos().isEmpty());
        IdpTodoVO.MyView self = loginGet(SELF);
        assertTodoTypes(self, IdpTodoVO.T_REVIEW);
        assertEquals(1, self.getTodos().size());
        assertEquals(1, self.getTodos().get(0).getPeriodNo());
        assertEquals(1, self.getMyPlans().size());
        assertEquals(0, self.getSubPlans().size());

        // 复盘提交 → 区间①待办消失（区间②任务全部完成时计划直接结束，不再生成新待办）
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewFillView fill = reviewService.reviewFill(planId, null);
        reviewService.submitSelfReview(planId, selfReviewReq(fill));
        assertTrue(loginGet(SELF).getTodos().isEmpty());
        // 计划已结束（区间②无结转任务 → 提前完成）
        assertEquals(4, jdbc.queryForObject(
                "SELECT status FROM uf_idp_plan WHERE id = ?", Integer.class, planId));
    }

    // ================================================================ 待办：评价链路

    @Test
    @DisplayName("执行中：区间复盘后责任人才有待办评价；评完后消失")
    void todoEvaluateForOwner() {
        advanceToExecuting();
        makePeriod1OnTime();
        // 未复盘：批次还不存在 → 无评价待办
        assertTrue(loginGet(OWNER).getTodos().isEmpty());

        // 本人提交区间①复盘 → 责任人出现评价待办。
        // 任务不全标完成（2026-12-16 封存定稿：计划结束后不能评价）——
        // 全部标完成会触发提前结束，责任人就没法评了
        PaTestData.loginAs(SELF, "zhangbc");
        IdpReviewVO.ReviewFillView fill = reviewService.reviewFill(planId, null);
        IdpReviewDTO.SelfReviewRequest req = selfReviewReq(fill);
        req.getItems().get(0).setResult(0);
        reviewService.submitSelfReview(planId, req);

        IdpTodoVO.MyView owner = loginGet(OWNER);
        assertTodoTypes(owner, IdpTodoVO.T_EVALUATE);
        assertEquals(1, owner.getTodos().size());
        assertEquals(1, owner.getTodos().get(0).getPeriodNo());

        // 责任人评完 → 消失
        PaTestData.loginAs(OWNER, "wangjia");
        reviewService.submitResponsibleReview(responsibleReq());
        assertTrue(loginGet(OWNER).getTodos().isEmpty());
    }

    // ================================================================ 列表

    @Test
    @DisplayName("列表：上级视角我的计划空/下属 1 条；本人视角反之；行字段齐")
    void listsByScope() {
        IdpTodoVO.MyView leader = loginGet(LEADER);
        assertEquals(0, leader.getMyPlans().size());
        assertEquals(1, leader.getSubPlans().size());
        assertEquals(SELF, leader.getSubPlans().get(0).getResourceId());
        assertEquals("张被测", leader.getSubPlans().get(0).getResourceName());
        assertEquals(LEADER, leader.getSubPlans().get(0).getLeaderResourceId());

        IdpTodoVO.MyView self = loginGet(SELF);
        assertEquals(1, self.getMyPlans().size());
        assertEquals(0, self.getSubPlans().size());
    }

    // ================================================================ 夹具

    private IdpTodoVO.MyView loginGet(long resourceId) {
        PaTestData.loginAs(resourceId, "u" + resourceId);
        return planService.myWorkspace();
    }

    private void assertTodoTypes(IdpTodoVO.MyView view, int... expectedTypes) {
        assertEquals(expectedTypes.length, view.getTodos().size(),
                () -> "待办条数不符：" + view.getTodos());
        for (int i = 0; i < expectedTypes.length; i++) {
            int idx = i;
            assertEquals(expectedTypes[i], view.getTodos().get(idx).getType(),
                    () -> "第 " + idx + " 条待办类型不符：" + view.getTodos().get(idx));
        }
    }

    private void advanceToMerging() {
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitPart1(planId, part1Req());
        PaTestData.loginAs(SELF, "zhangbc");
        fillService.submitDraft(planId, selfDraftReq());
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitDraft(planId, leaderDraftReq());
    }

    private void advanceToExecuting() {
        advanceToMerging();
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.merge(planId, mergeReq());
    }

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
        req.setItems(List.of(mergeItem("沟通能力", 1, "综合双方")));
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

    private IdpFillDTO.RejectRequest rejectReq(String reason) {
        IdpFillDTO.RejectRequest req = new IdpFillDTO.RejectRequest();
        req.setReason(reason);
        return req;
    }

    private IdpReviewDTO.SelfReviewRequest selfReviewReq(IdpReviewVO.ReviewFillView fill) {
        IdpReviewDTO.SelfReviewRequest req = new IdpReviewDTO.SelfReviewRequest();
        req.setPeriodId(fill.getPeriodId());
        req.setContent("本月进展符合预期");
        List<IdpReviewDTO.SelfReviewItem> items = new ArrayList<>();
        for (int i = 0; i < fill.getTasks().size(); i++) {
            IdpReviewDTO.SelfReviewItem item = new IdpReviewDTO.SelfReviewItem();
            item.setTaskId(fill.getTasks().get(i).getTaskId());
            item.setResult(1);
            item.setComment("达成");
            items.add(item);
        }
        req.setItems(items);
        return req;
    }

    private IdpReviewDTO.ResponsibleReviewRequest responsibleReq() {
        Long taskId = jdbc.queryForObject(
                "SELECT id FROM uf_idp_task WHERE plan_id = ? AND period_id = ? AND sort = 1",
                Long.class, planId, periodId(1));
        Long triggerId = jdbc.queryForObject(
                "SELECT id FROM uf_idp_eval_trigger WHERE plan_id = ? AND mode = 1"
                        + " ORDER BY trigger_time DESC LIMIT 1",
                Long.class, planId);
        IdpReviewDTO.ResponsibleReviewRequest req = new IdpReviewDTO.ResponsibleReviewRequest();
        req.setPlanId(planId);
        req.setTriggerId(triggerId);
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

    /** 把区间①截止日推到明天：夹具周期是 2026 年初，默认已过截止（逾期）；评价批次只在按时提交时开（模式 1），需要批次的用例先调这个 */
    private void makePeriod1OnTime() {
        jdbc.update("UPDATE uf_idp_review_period SET review_deadline = ? WHERE id = ?",
                LocalDate.now().plusDays(1), periodId(1));
    }

    private void seedPaItem() {
        if (paItemId > 0) {
            return;
        }
        // 岗位创建校验部门存在：reset() 只清不种，这里按 seedPeriod 的做法补上
        jdbc.update("INSERT INTO HrmDepartment (id, departmentname, departmentmark, canceled)"
                        + " VALUES (?, ?, ?, '0')",
                PaTestData.DEPT, "人力资源部", "人力资源部");
        long postId = data.seedPost(postService, modelService, "人事专员");
        long catId = data.category(modelService, postId, "通用能力");
        paItemId = data.item(modelService, postId, catId, "沟通能力", "50", 1, 0);
    }
}
