package com.company.ability.service;

import com.company.ability.context.DimensionContext;
import com.company.ability.exception.BusinessException;
import com.company.ability.idp.service.IdpFillService;
import com.company.ability.idp.service.IdpOptionService;
import com.company.ability.idp.service.IdpPlanService;
import com.company.ability.idp.service.IdpReviewService;
import com.company.ability.idp.service.dto.IdpFillDTO;
import com.company.ability.idp.service.dto.IdpPlanDTO;
import com.company.ability.idp.service.dto.IdpReviewDTO;
import com.company.ability.idp.service.vo.IdpFillVO;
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
 * 个人链路「只跟人有关，不跟维度有关」（2026-12-19 用户定稿）。
 *
 * <p>背景：上级浏览器里存着别的维度号时，从待办点进「填写第一部分」报「计划不存在」
 * （计划查询按 X-Dimension-Id 过滤、待办却按人算，两边口径不一致）。修法：
 * 个人链路按计划 ID 找到计划后把本次请求维度切到计划自己的维度；待办 / 我的计划 /
 * 下属的计划 / 待评价只按登录人取数；HR 管理列表（全部计划 / 回收站）仍按当前维度隔离。</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@DisplayName("IDP 个人链路不依赖当前维度测试")
class IdpPersonalDimensionFreeTest {

    @Autowired
    private IdpPlanService planService;
    @Autowired
    private IdpFillService fillService;
    @Autowired
    private IdpReviewService reviewService;
    @Autowired
    private IdpOptionService optionService;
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
    /** 浏览器里存着的「别的维度」（不是计划所属维度） */
    private static final long WRONG_DIM = 99L;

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

    // ================================================================ 核心：当前维度与计划维度不一致

    @Test
    @DisplayName("当前维度是别的维度：上级详情 / 填第一部分 / 草稿 / 合并全通；最终状态推进到执行中")
    void personalChainWorksUnderWrongDimension() {
        // 浏览器当前维度 = 别的维度（计划在 DIM）
        DimensionContext.set(WRONG_DIM);

        PaTestData.loginAs(LEADER, "u" + LEADER);
        IdpPlanVO.Detail detail = assertDoesNotThrow(() -> planService.detail(planId),
                "维度不一致也应能看详情");
        assertEquals(planId, detail.getId());
        fillService.submitPart1(planId, part1Req());

        // 双方填写：本人与上级都提交草稿
        PaTestData.loginAs(SELF, "zhangbc");
        DimensionContext.set(WRONG_DIM);
        IdpFillVO.MyDraft draft = assertDoesNotThrow(() -> fillService.myDraft(planId));
        assertEquals(1, draft.getAuthorRole());
        fillService.submitDraft(planId, selfDraftReq());

        PaTestData.loginAs(LEADER, "u" + LEADER);
        DimensionContext.set(WRONG_DIM);
        fillService.submitDraft(planId, leaderDraftReq());

        // 上级合并
        DimensionContext.set(WRONG_DIM);
        fillService.merge(planId, mergeReq());
        assertEquals(3, statusOf(planId));
        // 合并后本人待办里出现「区间复盘」（同样按人不按维度）
        DimensionContext.set(WRONG_DIM);
        PaTestData.loginAs(SELF, "zhangbc");
        IdpTodoVO.MyView self = planService.myWorkspace();
        assertTrue(self.getTodos().stream().anyMatch(t -> t.getType() == IdpTodoVO.T_REVIEW));
    }

    @Test
    @DisplayName("当前维度是别的维度：本人复盘 + 责任人待评/提交评价全通")
    void reviewAndEvalWorkUnderWrongDimension() {
        advanceToExecuting();
        makePeriod1OnTime();

        PaTestData.loginAs(SELF, "zhangbc");
        DimensionContext.set(WRONG_DIM);
        IdpReviewVO.ReviewFillView fill = assertDoesNotThrow(() -> reviewService.reviewFill(planId, null));
        reviewService.submitSelfReview(planId, selfReviewReq(fill));

        // 责任人：任务列表按人不按维度
        PaTestData.loginAs(OWNER, "wangjia");
        DimensionContext.set(WRONG_DIM);
        List<IdpReviewVO.ResponsibleTaskRow> tasks = assertDoesNotThrow(() -> reviewService.responsibleTasks());
        assertEquals(1, tasks.size());
        assertEquals(planId, tasks.get(0).getPlanId());

        IdpReviewDTO.ResponsibleReviewRequest req = responsibleReq();
        assertDoesNotThrow(() -> reviewService.submitResponsibleReview(req));
    }

    @Test
    @DisplayName("无关人员（非本人/上级/责任人/HR）仍被拒 40903——放松的只是维度，不是权限")
    void unrelatedStillForbiddenUnderWrongDimension() {
        DimensionContext.set(WRONG_DIM);
        PaTestData.loginAs(PaTestData.RATER_B, "zhaoyi");
        BusinessException e = assertThrows(BusinessException.class, () -> planService.detail(planId));
        assertEquals(40903, e.getCode());
    }

    // ================================================================ 待办 / 我的计划 / 下属的计划 / 待评价

    @Test
    @DisplayName("待办、我的计划、下属的计划：按登录人算，当前维度不一致照样列出")
    void workspaceListsIgnoreCurrentDimension() {
        // 上级：下属计划 1 条 + 填第一部分待办
        DimensionContext.set(WRONG_DIM);
        PaTestData.loginAs(LEADER, "u" + LEADER);
        IdpTodoVO.MyView leader = planService.myWorkspace();
        assertEquals(1, leader.getSubPlans().size());
        assertEquals(planId, leader.getSubPlans().get(0).getId());
        assertEquals(1, leader.getTodos().size());
        assertEquals(IdpTodoVO.T_FILL_PART1, leader.getTodos().get(0).getType());

        // 本人：我的计划 1 条
        DimensionContext.set(WRONG_DIM);
        PaTestData.loginAs(SELF, "zhangbc");
        IdpTodoVO.MyView self = planService.myWorkspace();
        assertEquals(1, self.getMyPlans().size());
        assertEquals(planId, self.getMyPlans().get(0).getId());
    }

    @Test
    @DisplayName("列表 scope=mine / subordinate 不按当前维度过滤；all / trash 仍按当前维度隔离")
    void listScopeDimensionRules() {
        // mine / subordinate：别的维度照样列出
        DimensionContext.set(WRONG_DIM);
        PaTestData.loginAs(LEADER, "u" + LEADER);
        IdpPlanDTO.ListQuery sub = new IdpPlanDTO.ListQuery();
        sub.setScope("subordinate");
        assertEquals(1, planService.list(sub).getList().size());

        PaTestData.loginAs(SELF, "zhangbc");
        DimensionContext.set(WRONG_DIM);
        IdpPlanDTO.ListQuery mine = new IdpPlanDTO.ListQuery();
        mine.setScope("mine");
        assertEquals(1, planService.list(mine).getList().size());

        // all：HR 管理视图仍按当前维度隔离——别的维度管理员看不到本维度的计划
        jdbc.update("INSERT INTO uf_assess_dimension (id, dimension_name, dimension_code, status, sort, deleted)"
                + " VALUES (?, '另一维度', 'OTHER', 1, 1, 0)", WRONG_DIM);
        jdbc.update("INSERT INTO uf_assess_dimension_auth (dimension_id, auth_type, auth_id) VALUES (?, 2, ?)",
                WRONG_DIM, OWNER);
        PaTestData.loginAs(OWNER, "wangjia");
        DimensionContext.set(WRONG_DIM);
        IdpPlanDTO.ListQuery allOther = new IdpPlanDTO.ListQuery();
        allOther.setScope("all");
        assertEquals(0, planService.list(allOther).getList().size(), "别的维度 HR 看不到本维度计划");

        // 本维度 HR 看得到
        DimensionContext.set(PaTestData.DIM);
        PaTestData.loginAs(HR, "hr-admin");
        IdpPlanDTO.ListQuery allOwn = new IdpPlanDTO.ListQuery();
        allOwn.setScope("all");
        assertEquals(1, planService.list(allOwn).getList().size());
    }

    // ================================================================ 填第一部分页的按计划取数

    @Test
    @DisplayName("按计划取数：维度不一致时能力项候选 / 岗位下拉 / 岗位模型照样取到")
    void planScopedOptionsWorkUnderWrongDimension() {
        DimensionContext.set(WRONG_DIM);
        PaTestData.loginAs(LEADER, "u" + LEADER);

        var items = assertDoesNotThrow(() -> optionService.paItemsForPlan(planId));
        assertEquals(PaTestData.TARGET, items.getResourceId());
        assertTrue(items.getItems() != null);

        assertDoesNotThrow(() -> optionService.postsForPlan(planId, PaTestData.DEPT, false));
        assertDoesNotThrow(() -> optionService.postsForPlan(planId, null, true));
    }

    // ================================================================ 夹具

    private int statusOf(Long id) {
        Integer s = jdbc.queryForObject("SELECT status FROM uf_idp_plan WHERE id = ?", Integer.class, id);
        return s == null ? -1 : s;
    }

    private void advanceToExecuting() {
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitPart1(planId, part1Req());
        PaTestData.loginAs(SELF, "zhangbc");
        fillService.submitDraft(planId, selfDraftReq());
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitDraft(planId, leaderDraftReq());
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
        IdpFillDTO.MergeItem item = new IdpFillDTO.MergeItem();
        item.setItemId(paItemId);
        item.setItemName("沟通能力");
        item.setTargetLevelName("优秀");
        item.setCategory(1);
        item.setContent("综合双方");
        item.setMeasure("月度评分 ≥ 4 分");
        item.setDueDate(LocalDate.of(2026, 6, 30));
        item.setOwnerIds(List.of(OWNER));
        req.setItems(List.of(item));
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
            // 保留一项进行中：不触发提前结束，责任人还有得评
            item.setResult(i == 0 ? 0 : 1);
            item.setComment("达成");
            items.add(item);
        }
        req.setItems(items);
        return req;
    }

    private IdpReviewDTO.ResponsibleReviewRequest responsibleReq() {
        Long taskId = jdbc.queryForObject(
                "SELECT id FROM uf_idp_task WHERE plan_id = ? ORDER BY sort LIMIT 1", Long.class, planId);
        Long triggerId = jdbc.queryForObject(
                "SELECT id FROM uf_idp_eval_trigger WHERE plan_id = ? AND mode = 1"
                        + " ORDER BY trigger_time DESC LIMIT 1", Long.class, planId);
        IdpReviewDTO.ResponsibleReviewRequest req = new IdpReviewDTO.ResponsibleReviewRequest();
        req.setPlanId(planId);
        req.setTriggerId(triggerId);
        IdpReviewDTO.ResponsibleReviewItem item = new IdpReviewDTO.ResponsibleReviewItem();
        item.setTaskId(taskId);
        item.setComment("干得不错，继续保持");
        req.setItems(List.of(item));
        return req;
    }

    private void makePeriod1OnTime() {
        jdbc.update("UPDATE uf_idp_review_period SET review_deadline = ? WHERE plan_id = ? AND period_no = 1",
                LocalDate.now().plusDays(1), planId);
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