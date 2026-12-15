package com.company.ability.service;

import com.company.ability.context.DimensionContext;
import com.company.ability.idp.job.IdpScheduleJob;
import com.company.ability.idp.service.IdpFillService;
import com.company.ability.idp.service.IdpPlanService;
import com.company.ability.idp.service.dto.IdpFillDTO;
import com.company.ability.idp.service.dto.IdpPlanDTO;
import com.company.ability.idp.service.vo.IdpPlanVO;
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
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * IDP 第四批测试：定时任务 IdpScheduleJob（S1/S3/S5）。
 *
 * <p>不跑 @Scheduled（避免与其他测试互相干扰），直接调用扫描方法；
 * 每段验证「触发条件成立时的动作 + 幂等（二次扫描无变化）」。</p>
 *
 * <p>两态模型（2026-12-15，sql/82）起 S2 复盘置逾期、S4 周期到收口已删除——
 * 逾期由读侧按今天 vs review_deadline 实时算，计划收口只有手动关闭与末区间提交两个入口；
 * S1 改扫未复盘区间（status=0）。</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@DisplayName("IDP 定时任务测试")
class IdpScheduleJobTest {

    @Autowired
    private IdpScheduleJob job;
    @Autowired
    private IdpPlanService planService;
    @Autowired
    private IdpFillService fillService;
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

    /** 维度管理员（HR 通知收件人）——用 RATER_B，与 LEADER/OWNER 分开 */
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
        // 维度管理员名单：TYPE_RESOURCE=2（HR 通知收件人）
        jdbc.update("INSERT INTO uf_assess_dimension_auth (dimension_id, auth_type, auth_id)"
                + " VALUES (?, 2, ?)", PaTestData.DIM, HR);
    }

    @AfterEach
    void tearDown() {
        DimensionContext.clear();
        PaTestData.logout();
    }

    // ================================================================ S1 复盘提醒

    @Test
    @DisplayName("S1：未复盘区间到提醒日 → 本人+责任人各一条，remind_period_no 记号，重复扫描不重发")
    void s1RemindOnce() {
        advanceToExecuting();
        // 把区间①起始日改到 25 天前（提醒日=区间开始后第 25 日）
        jdbc.update("UPDATE uf_idp_review_period SET period_start = ? WHERE plan_id = ? AND period_no = 1",
                LocalDate.now().minusDays(25), planId);

        job.run();
        // 本人 1 条 + 责任人 1 条（区间①两条任务 owner 都是 OWNER）
        assertEquals(1, pushCount(SELF, "IDP 复盘提醒"));
        assertEquals(1, pushCount(OWNER, "IDP 复盘提醒"));
        assertEquals(1, intOf("SELECT remind_period_no FROM uf_idp_plan WHERE id = " + planId));
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = " + planId
                + " AND action = '复盘提醒'"));

        // 二次扫描：记号已写 → 不重发
        job.run();
        assertEquals(1, pushCount(SELF, "IDP 复盘提醒"));
        assertEquals(1, pushCount(OWNER, "IDP 复盘提醒"));
    }

    @Test
    @DisplayName("S1：未到提醒日不发（区间刚开始 5 天）")
    void s1NotBeforeRemindDay() {
        advanceToExecuting();
        jdbc.update("UPDATE uf_idp_review_period SET period_start = ? WHERE plan_id = ? AND period_no = 1",
                LocalDate.now().minusDays(5), planId);

        job.run();
        assertEquals(0, pushCount(SELF, "IDP 复盘提醒"));
        assertNull(jdbc.queryForObject(
                "SELECT remind_period_no FROM uf_idp_plan WHERE id = " + planId, Integer.class),
                "remind_period_no 未写");
    }

    @Test
    @DisplayName("S1：已复盘区间不再提醒（区间①提交后只剩②③未复盘，提醒落在最老未复盘区间）")
    void s1SkipsReviewedPeriods() {
        advanceToExecuting();
        // 区间①已复盘（提交过）
        jdbc.update("UPDATE uf_idp_review_period SET status = 1, overdue = 1"
                + " WHERE plan_id = " + planId + " AND period_no = 1");
        // 区间②起始改到 25 天前 → 只有未复盘的②会被提醒
        jdbc.update("UPDATE uf_idp_review_period SET period_start = ? WHERE plan_id = ? AND period_no = 2",
                LocalDate.now().minusDays(25), planId);

        job.run();
        assertEquals(1, pushCount(SELF, "IDP 复盘提醒"));
        assertEquals(2, intOf("SELECT remind_period_no FROM uf_idp_plan WHERE id = " + planId),
                "记号 = 区间②");
        assertTrue(intOf("SELECT detail_count FROM ("
                        + "SELECT COUNT(*) AS detail_count FROM uf_idp_log WHERE plan_id = " + planId
                        + " AND action = '复盘提醒' AND detail LIKE '%区间 2%') t") >= 1,
                "提醒的是区间②不是①");
    }

    // ================================================================ S3 任务逾期

    @Test
    @DisplayName("S3：plan_due_date 已过且 status=0 → 置 2 已逾期；已完成/逾期完成不动")
    void s3TaskOverdue() {
        advanceToExecuting();
        // 区间①两条任务 due_date 改昨天；再手动把一条置 3 逾期完成，验证不被覆盖
        jdbc.update("UPDATE uf_idp_task SET plan_due_date = ? WHERE plan_id = ?",
                LocalDate.now().minusDays(1), planId);
        jdbc.update("UPDATE uf_idp_task SET status = 3 WHERE plan_id = " + planId
                + " AND period_id = " + periodId(1) + " AND sort = 1");

        job.run();
        // sort=2 的进行中 → 2；sort=1 已逾期完成 → 保持 3
        assertEquals(2, intOf("SELECT status FROM uf_idp_task WHERE plan_id = " + planId
                + " AND period_id = " + periodId(1) + " AND sort = 2"));
        assertEquals(3, intOf("SELECT status FROM uf_idp_task WHERE plan_id = " + planId
                + " AND period_id = " + periodId(1) + " AND sort = 1"));
    }

    // ================================================================ S3 任务逾期（封存）

    @Test
    @DisplayName("S3 封存：已结束计划的未完成任务不被置逾期（任务冻结）")
    void s3SkipsSealedPlans() {
        advanceToExecuting();
        jdbc.update("UPDATE uf_idp_task SET plan_due_date = ? WHERE plan_id = ?",
                LocalDate.now().minusDays(1), planId);
        PaTestData.loginAs(HR, "hr-admin");
        IdpPlanDTO.FinishRequest finishReq = new IdpPlanDTO.FinishRequest();
        finishReq.setReason("封存测试");
        planService.finish(planId, finishReq);
        assertEquals(4, intOf("SELECT status FROM uf_idp_plan WHERE id = " + planId));

        job.run();
        // 封存计划的进行中任务保持 0，不被扫描置 2
        assertEquals(0, intOf("SELECT status FROM uf_idp_task WHERE plan_id = " + planId
                + " AND period_id = " + periodId(1) + " AND sort = 2"));
    }

    // ================================================================ S5 组织变动

    @Test
    @DisplayName("S5：本人离职 → 计划自动终止 end_type=4 + HR 收通知；已终止不再扫")
    void s5ResignTerminates() {
        advanceToExecuting();
        jdbc.update("UPDATE HrmResource SET status = 5 WHERE id = ?", SELF);

        job.run();
        assertEquals(4, statusOf(planId));
        assertEquals(4, intOf("SELECT end_type FROM uf_idp_plan WHERE id = " + planId));
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = " + planId
                + " AND action = '离职终止'"));
        assertEquals(1, pushCount(HR, "IDP 计划离职终止"));

        // 二次扫描：计划已 4，不重写
        job.run();
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = " + planId
                + " AND action = '离职终止'"));
    }

    @Test
    @DisplayName("S5：在职但部门/岗位变化 → 调岗告警写 log + HR 通知，不流转状态；同变化不重复告警")
    void s5TransferAlerts() {
        advanceToExecuting();
        jdbc.update("UPDATE HrmResource SET departmentid = 901 WHERE id = ?", SELF);

        job.run();
        assertEquals(3, statusOf(planId), "调岗告警不流转状态");
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = " + planId
                + " AND action = '调岗告警'"));
        assertEquals(1, pushCount(HR, "IDP 调岗待处理"));

        // 同一变化二次扫描：log 已有同 detail → 不重复推
        job.run();
        assertEquals(1, pushCount(HR, "IDP 调岗待处理"));
    }

    @Test
    @DisplayName("S5：在职但上级离职 → 上级离职标记走 log 留痕，不流转；本人调岗离职不再判定")
    void s5LeaderResignFlag() {
        advanceToExecuting();
        // 上级离职（不流转，T7 只挂告警）；本人仍在职 → 只触发上级告警
        jdbc.update("UPDATE HrmResource SET status = 5 WHERE id = ?", LEADER);

        job.run();
        assertEquals(3, statusOf(planId));
        // 上级离职：只挂告警不流转
        assertEquals(1, intOf("SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = " + planId
                + " AND action = '上级离职待处理'"));
        assertEquals(1, pushCount(HR, "IDP 上级离职待处理"));
    }

    // ================================================================ 夹具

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

    private void advanceToExecuting() {
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitPart1(planId, part1Req());
        PaTestData.loginAs(SELF, "zhangbc");
        IdpFillDTO.DraftRequest d = new IdpFillDTO.DraftRequest();
        IdpFillDTO.DraftItem di = new IdpFillDTO.DraftItem();
        di.setItemId(paItemId);
        di.setItemName("沟通能力");
        di.setTargetLevelName("优秀");
        di.setCategory(1);
        di.setContent("每日一讲");
        di.setMeasure("月度评分 ≥ 4 分");
        di.setDueDate(LocalDate.of(2026, 6, 30));
        di.setOwnerIds(List.of(OWNER));
        d.setItems(List.of(di));
        fillService.submitDraft(planId, d);
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitDraft(planId, d);
        IdpFillDTO.MergeRequest mr = new IdpFillDTO.MergeRequest();
        mr.setItems(List.of(
                mergeItem("沟通能力", 1, "综合双方：每日一讲 + 每周复盘会"),
                mergeItem("协作能力", 2, "加入跨部门项目")));
        mr.getItems().get(1).setItemId(0L);
        fillService.merge(planId, mr);
        assertEquals(3, statusOf(planId));
    }

    private Long periodId(int periodNo) {
        return jdbc.queryForObject(
                "SELECT id FROM uf_idp_review_period WHERE plan_id = ? AND period_no = ?",
                Long.class, planId, periodNo);
    }

    private int statusOf(Long planId) {
        return jdbc.queryForObject("SELECT status FROM uf_idp_plan WHERE id = ?", Integer.class, planId);
    }

    /** 收件人某标题的推送条数 */
    private int pushCount(long receiverId, String title) {
        Integer c = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_push_msg WHERE receiver_id = ? AND title = ?",
                Integer.class, receiverId, title);
        return c == null ? 0 : c;
    }

    private int intOf(String sql) {
        Integer c = jdbc.queryForObject(sql, Integer.class);
        return c == null ? 0 : c;
    }
}
