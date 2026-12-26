package com.company.ability.service;

import com.company.ability.context.DimensionContext;
import com.company.ability.exception.BusinessException;
import com.company.ability.idp.service.IdpPlanService;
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
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * IDP 第一批测试：发起（接口 1）/ 列表（2）/ 详情（3）/ 手动结束（9）/ 作废（10）。
 *
 * <p>重点与测评发起一致：「闸门顺序与闸门内容」——查重、越权、区间校验
 * 都要在写库前拒绝，失败用例断言错误码且不留任何计划行。</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@DisplayName("IDP 计划主链路测试")
class IdpPlanServiceTest {

    @Autowired
    private IdpPlanService planService;
    @Autowired
    private com.company.ability.idp.service.IdpOptionService optionService;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private com.company.ability.service.DimensionIntegrationService integrationService;

    private PaTestData data;

    /** 发起 HR（维度管理员） */
    private static final long HR = PaTestData.LEADER;

    @BeforeEach
    void setUp() {
        data = new PaTestData(jdbc, integrationService);
        data.reset();
        data.seedPeople();
        // HR 身份走 AdminService.isAdmin → uf_assess_admin（reset() 已清空），先补一行
        jdbc.update("INSERT INTO uf_assess_admin (loginid, lastname) VALUES ('hr-admin', 'IDP测试HR')");
        DimensionContext.set(PaTestData.DIM);
        PaTestData.loginAs(HR, "hr-admin");
    }

    @AfterEach
    void tearDown() {
        DimensionContext.clear();
        PaTestData.logout();
    }

    // ================================================================ 发起：三种策略

    @Test
    @DisplayName("发起·按月：勾选月份生成区间行，plan_name 三模板（年度）")
    void createByMonth() {
        IdpPlanDTO.CreateRequest req = baseReq(1, 1);
        req.setMonthNos(List.of(1, 3, 6));
        IdpPlanVO.Detail d = planService.create(req);

        assertEquals("2026张被测个人发展计划", d.getPlanName());
        assertEquals(3, d.getPeriods().size());
        // 区间 1 = 1 月窗口（周期内截断：周期是全年，即整月）
        assertEquals(LocalDate.of(2026, 1, 1), d.getPeriods().get(0).getPeriodStart());
        assertEquals(LocalDate.of(2026, 1, 31), d.getPeriods().get(0).getPeriodEnd());
        // 跳选：period_no 连续编号（1/2/3），月份不连续
        assertEquals(List.of(1, 2, 3),
                d.getPeriods().stream().map(IdpPlanVO.PeriodRow::getPeriodNo).toList());
        // 主表状态与进度
        assertEquals(0, d.getStatus());
        assertEquals(0, java.math.BigDecimal.ZERO.compareTo(d.getTotalProgress()));
        // log 落一条「发起」
        Integer logs = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = ? AND action = '发起'",
                Integer.class, d.getId());
        assertEquals(1, logs);
        // 推送上级
        Integer pushes = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_push_msg WHERE receiver_id = ?",
                Integer.class, PaTestData.LEADER);
        assertEquals(1, pushes);
    }

    @Test
    @DisplayName("发起·按月：季度 plan_name 模板 + 首月截断（周期从月中起）")
    void createByMonthQuarterTruncation() {
        IdpPlanDTO.CreateRequest req = baseReq(2, 2);
        req.setMonthNos(List.of(5, 6));
        req.setPeriodYear(2026);
        IdpPlanVO.Detail d = planService.create(req);

        assertEquals("2026Q2张被测个人发展计划", d.getPlanName());
        assertEquals(LocalDate.of(2026, 4, 1), d.getPeriodStart());
        assertEquals(LocalDate.of(2026, 6, 30), d.getPeriodEnd());
        // Q2 的 4/5/6 月全整月，窗口正常
        assertEquals(LocalDate.of(2026, 5, 1), d.getPeriods().get(0).getPeriodStart());
    }

    @Test
    @DisplayName("发起·按周：末周截断到周期截止日")
    void createByWeekLastWeekTruncated() {
        // 周期 3/1 ~ 3/10（10 天 = 2 周：第 1 周 3/1-3/7，第 2 周 3/8-3/10 截断）
        IdpPlanDTO.CreateRequest req = customBaseReq();
        req.setPeriodStart(LocalDate.of(2026, 3, 1));
        req.setPeriodEnd(LocalDate.of(2026, 3, 10));
        req.setReviewStrategy(2);
        req.setWeekNos(List.of(2));
        IdpPlanVO.Detail d = planService.create(req);

        assertEquals(1, d.getPeriods().size());
        assertEquals(LocalDate.of(2026, 3, 8), d.getPeriods().get(0).getPeriodStart());
        assertEquals(LocalDate.of(2026, 3, 10), d.getPeriods().get(0).getPeriodEnd(),
                "末周不足 7 天应截到周期截止日");
        assertTrue(d.getPlanName().contains("2026.03-2026.03"), d.getPlanName());
    }

    @Test
    @DisplayName("发起·自定义：衔接校验通过 + 乱序入参按起始日重排")
    void createCustomIntervals() {
        IdpPlanDTO.CreateRequest req = customBaseReq();
        req.setPeriodStart(LocalDate.of(2026, 3, 1));
        req.setPeriodEnd(LocalDate.of(2026, 3, 31));
        req.setReviewStrategy(3);
        req.setIntervals(List.of(interval(LocalDate.of(2026, 3, 11), LocalDate.of(2026, 3, 20)),
                interval(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 10))));
        IdpPlanVO.Detail d = planService.create(req);

        assertEquals(2, d.getPeriods().size());
        assertEquals(LocalDate.of(2026, 3, 1), d.getPeriods().get(0).getPeriodStart(),
                "乱序入参应按起始日重排");
        assertEquals(LocalDate.of(2026, 3, 10), d.getPeriods().get(0).getPeriodEnd());
        assertEquals(LocalDate.of(2026, 3, 11), d.getPeriods().get(1).getPeriodStart());
    }

    @Test
    @DisplayName("发起·自定义：区间不衔接拒绝且不留计划行")
    void rejectsNonContiguousCustomIntervals() {
        long before = countPlans();
        IdpPlanDTO.CreateRequest req = customBaseReq();
        req.setPeriodStart(LocalDate.of(2026, 3, 1));
        req.setPeriodEnd(LocalDate.of(2026, 3, 31));
        req.setReviewStrategy(3);
        req.setIntervals(List.of(interval(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 10)),
                interval(LocalDate.of(2026, 3, 12), LocalDate.of(2026, 3, 20))));

        BusinessException e = assertThrows(BusinessException.class, () -> planService.create(req));
        assertEquals(40905, e.getCode());
        assertTrue(e.getMessage().contains("2026-03-11"), "应提示正确衔接日：" + e.getMessage());
        assertEquals(before, countPlans(), "失败发起不能留计划行");
    }

    @Test
    @DisplayName("发起·按月：勾选周期外月份拒绝")
    void rejectsMonthOutOfPeriod() {
        IdpPlanDTO.CreateRequest req = baseReq(2, 3);
        req.setMonthNos(List.of(1));  // Q3 不含 1 月
        BusinessException e = assertThrows(BusinessException.class, () -> planService.create(req));
        assertEquals(40905, e.getCode());
    }

    // ================================================================ 发起：查重 / 人员闸门

    @Test
    @DisplayName("发起：同人同期重叠拒绝（含区间交叠）")
    void rejectsOverlappingPlan() {
        IdpPlanDTO.CreateRequest first = baseReq(2, 1);
        first.setMonthNos(List.of(1, 2, 3));
        planService.create(first);

        IdpPlanDTO.CreateRequest second = customBaseReq();
        second.setPeriodStart(LocalDate.of(2026, 3, 1));
        second.setPeriodEnd(LocalDate.of(2026, 3, 31));
        second.setReviewStrategy(2);
        second.setWeekNos(List.of(1));
        BusinessException e = assertThrows(BusinessException.class, () -> planService.create(second));
        assertEquals(40901, e.getCode());
        assertTrue(e.getMessage().contains("张被测"));
    }

    @Test
    @DisplayName("发起：同一人先作废后可重新发起")
    void allowsCreateAfterVoid() {
        IdpPlanDTO.CreateRequest first = baseReq(2, 4);
        first.setMonthNos(List.of(10, 11, 12));
        IdpPlanVO.Detail d = planService.create(first);

        planService.voidPlan(d.getId(), voidReq("发错了"));
        IdpPlanDTO.CreateRequest again = baseReq(2, 4);
        again.setMonthNos(List.of(10, 11, 12));
        IdpPlanVO.Detail d2 = assertDoesNotThrow(() -> planService.create(again));
        assertTrue(d2.getId() > d.getId());
    }

    @Test
    @DisplayName("发起：培养对象不在本维度拒绝（Q6）")
    void rejectsPersonOutsideDimension() {
        // 把张被测的分部改成未授权分部
        jdbc.update("UPDATE HrmResource SET subcompanyid1 = 999 WHERE id = ?", PaTestData.TARGET);
        IdpPlanDTO.CreateRequest req = baseReq(2, 1);
        req.setMonthNos(List.of(1, 2, 3));
        BusinessException e = assertThrows(BusinessException.class, () -> planService.create(req));
        assertEquals(40903, e.getCode());
        assertTrue(e.getMessage().contains("张被测"));
    }

    @Test
    @DisplayName("发起：泛微无直接上级且未显式传入拒绝")
    void rejectsMissingLeader() {
        jdbc.update("UPDATE HrmResource SET managerid = 0 WHERE id = ?", PaTestData.TARGET);
        IdpPlanDTO.CreateRequest req = baseReq(2, 1);
        req.setMonthNos(List.of(1, 2, 3));
        BusinessException e = assertThrows(BusinessException.class, () -> planService.create(req));
        assertTrue(e.getMessage().contains("直接上级"), e.getMessage());
    }

    // ================================================================ 发起：权限

    @Test
    @DisplayName("发起：非 HR（无维度授权且非管理员）拒绝")
    void rejectsNonHr() {
        PaTestData.login(PaTestData.RATER_A);  // 普通员工
        IdpPlanDTO.CreateRequest req = baseReq(2, 1);
        req.setMonthNos(List.of(1, 2, 3));
        BusinessException e = assertThrows(BusinessException.class, () -> planService.create(req));
        assertEquals(40903, e.getCode());
    }

    @Test
    @DisplayName("发起：维度管理员（非系统管理员）可通过")
    void allowsDimensionAdmin() {
        jdbc.update("INSERT INTO uf_assess_dimension_auth (dimension_id, auth_type, auth_id) VALUES (?, 2, ?)",
                PaTestData.DIM, PaTestData.RATER_A);
        PaTestData.login(PaTestData.RATER_A);
        IdpPlanDTO.CreateRequest req = baseReq(2, 1);
        req.setMonthNos(List.of(1, 2, 3));
        IdpPlanVO.Detail d = assertDoesNotThrow(() -> planService.create(req));
        assertTrue(d.getId() > 0);
    }

    // ================================================================ 列表 / 详情

    @Test
    @DisplayName("列表：scope=mine 只看本人、scope=all 需 HR、姓名补齐")
    void listScopes() {
        IdpPlanDTO.CreateRequest req = baseReq(2, 1);
        req.setMonthNos(List.of(1, 2, 3));
        IdpPlanVO.Detail d = planService.create(req);

        // 培养对象视角：mine 有一行
        PaTestData.login(PaTestData.TARGET);
        IdpPlanDTO.ListQuery q = new IdpPlanDTO.ListQuery();
        q.setScope("mine");
        PageHolder pages = new PageHolder(planService.list(q));
        assertEquals(1, pages.total());
        assertEquals("张被测", pages.first().getResourceName());
        assertEquals("李上级", pages.first().getLeaderName());

        // 上级视角：subordinate 有一行
        PaTestData.login(PaTestData.LEADER);
        IdpPlanDTO.ListQuery q2 = new IdpPlanDTO.ListQuery();
        q2.setScope("subordinate");
        assertEquals(1, new PageHolder(planService.list(q2)).total());

        // 无关人视角：mine 空
        PaTestData.login(PaTestData.RATER_A);
        IdpPlanDTO.ListQuery q3 = new IdpPlanDTO.ListQuery();
        q3.setScope("mine");
        assertEquals(0, new PageHolder(planService.list(q3)).total());

        // all：非 HR 拒绝
        IdpPlanDTO.ListQuery q4 = new IdpPlanDTO.ListQuery();
        q4.setScope("all");
        BusinessException e = assertThrows(BusinessException.class, () -> planService.list(q4));
        assertEquals(40903, e.getCode());

        // all：HR 可见
        PaTestData.loginAs(HR, "hr-admin");
        assertEquals(1, new PageHolder(planService.list(q4)).total());
    }

    @Test
    @DisplayName("列表筛选：培养对象姓名模糊 + 年度（2026-12-19 移动端人才发展列表补）")
    void listFiltersByNameAndYear() {
        IdpPlanDTO.CreateRequest req = baseReq(2, 1);
        req.setMonthNos(List.of(1, 2, 3));
        planService.create(req);

        PaTestData.loginAs(HR, "hr-admin");

        // 姓名精确命中
        IdpPlanDTO.ListQuery byName = new IdpPlanDTO.ListQuery();
        byName.setScope("all");
        byName.setResourceName("张被测");
        assertEquals(1, new PageHolder(planService.list(byName)).total());

        // 姓名模糊（子串）命中
        IdpPlanDTO.ListQuery byLike = new IdpPlanDTO.ListQuery();
        byLike.setScope("all");
        byLike.setResourceName("被测");
        assertEquals(1, new PageHolder(planService.list(byLike)).total());

        // 姓名不命中 → 空
        IdpPlanDTO.ListQuery byMiss = new IdpPlanDTO.ListQuery();
        byMiss.setScope("all");
        byMiss.setResourceName("王甲");
        assertEquals(0, new PageHolder(planService.list(byMiss)).total());

        // 空白字符串等同不过滤
        IdpPlanDTO.ListQuery byBlank = new IdpPlanDTO.ListQuery();
        byBlank.setScope("all");
        byBlank.setResourceName("   ");
        assertEquals(1, new PageHolder(planService.list(byBlank)).total());

        // 年度过滤：计划 periodYear=2026，改查 2025 → 空
        IdpPlanDTO.ListQuery byYear = new IdpPlanDTO.ListQuery();
        byYear.setScope("all");
        byYear.setPeriodYear(2025);
        assertEquals(0, new PageHolder(planService.list(byYear)).total());
        byYear.setPeriodYear(2026);
        assertEquals(1, new PageHolder(planService.list(byYear)).total());

        // 姓名+年度组合过滤仍命中
        IdpPlanDTO.ListQuery both = new IdpPlanDTO.ListQuery();
        both.setScope("all");
        both.setResourceName("张");
        both.setPeriodYear(2026);
        assertEquals(1, new PageHolder(planService.list(both)).total());
    }

    @Test
    @DisplayName("列表筛选：培养对象 ID 精确过滤（2026-12-19 PC 筛选改选人组件）")
    void listFiltersByResourceId() {
        IdpPlanDTO.CreateRequest req = baseReq(2, 1);
        req.setMonthNos(List.of(1, 2, 3));
        planService.create(req);

        PaTestData.loginAs(HR, "hr-admin");

        // 命中：本人 ID → 1
        IdpPlanDTO.ListQuery hit = new IdpPlanDTO.ListQuery();
        hit.setScope("all");
        hit.setResourceId(PaTestData.TARGET);
        assertEquals(1, new PageHolder(planService.list(hit)).total());

        // 不命中：他人 ID → 0
        IdpPlanDTO.ListQuery miss = new IdpPlanDTO.ListQuery();
        miss.setScope("all");
        miss.setResourceId(PaTestData.RATER_A);
        assertEquals(0, new PageHolder(planService.list(miss)).total());

        // 人 ID + 年度组合仍命中
        IdpPlanDTO.ListQuery both = new IdpPlanDTO.ListQuery();
        both.setScope("all");
        both.setResourceId(PaTestData.TARGET);
        both.setPeriodYear(2026);
        assertEquals(1, new PageHolder(planService.list(both)).total());
    }

    @Test
    @DisplayName("列表排序：年度倒序 → 培养对象姓名升序 → id 兜底（2026-12-23 用户定）")
    void listOrderByYearThenName() {
        // 同年两人用 张被测/赵乙（拼音 zhang<zhao 与 H2 码点 张<赵 同向，测试库排序确定性成立；
        // 生产 SQL Server lastname 列为 Chinese_PRC_CI_AS 拼音序）
        // 计划：张被测 2027 / 赵乙 2027 / 王甲 2026 / 张被测 2025 / 赵乙自定义 2024（period_year 空，取周期起始年）
        IdpPlanDTO.CreateRequest a = baseReq(1, null);
        a.setPeriodYear(2027);
        a.setMonthNos(List.of(1, 2, 3));
        long zhang2027 = planService.create(a).getId();

        IdpPlanDTO.CreateRequest b = baseReq(1, null);
        b.setResourceId(PaTestData.RATER_B);
        b.setLeaderResourceId(HR);
        b.setPeriodYear(2027);
        b.setMonthNos(List.of(1, 2, 3));
        long zhao2027 = planService.create(b).getId();

        IdpPlanDTO.CreateRequest c = baseReq(1, null);
        c.setResourceId(PaTestData.RATER_A);
        c.setLeaderResourceId(HR);
        c.setPeriodYear(2026);
        c.setMonthNos(List.of(1, 2, 3));
        long wang2026 = planService.create(c).getId();

        IdpPlanDTO.CreateRequest d = baseReq(1, null);
        d.setPeriodYear(2025);
        d.setMonthNos(List.of(1, 2, 3));
        long zhang2025 = planService.create(d).getId();

        IdpPlanDTO.CreateRequest e = customBaseReq();
        e.setResourceId(PaTestData.RATER_B);
        e.setLeaderResourceId(HR);
        e.setReviewStrategy(1);
        e.setMonthNos(List.of(1));
        e.setPeriodStart(LocalDate.of(2024, 1, 1));
        e.setPeriodEnd(LocalDate.of(2024, 12, 31));
        e.setEvalMode(1);
        long zhao2024 = planService.create(e).getId();

        IdpPlanDTO.ListQuery q = new IdpPlanDTO.ListQuery();
        q.setScope("all");
        List<IdpPlanVO.Row> rows = planService.list(q).getList();
        assertEquals(5, rows.size());
        // 年度倒序：2027（张被测/赵乙 姓名升序）→ 2026 王甲 → 2025 张被测 → 2024 赵乙（自定义周期取起始年）
        assertEquals(List.of(zhang2027, zhao2027, wang2026, zhang2025, zhao2024),
                rows.stream().map(IdpPlanVO.Row::getId).toList());
        assertEquals(List.of("张被测", "赵乙", "王甲", "张被测", "赵乙"),
                rows.stream().map(IdpPlanVO.Row::getResourceName).toList());
    }

    @Test
    @DisplayName("详情：责任人可见、无关人不可见")
    void detailVisibility() {
        IdpPlanDTO.CreateRequest req = baseReq(2, 1);
        req.setMonthNos(List.of(1, 2, 3));
        IdpPlanVO.Detail d = planService.create(req);

        // 无关人 404 前先不可见（没到批次任务，owner 判定查 uf_idp_task 空表）
        PaTestData.login(PaTestData.RATER_A);
        BusinessException e = assertThrows(BusinessException.class, () -> planService.detail(d.getId()));
        assertEquals(40903, e.getCode());

        // 上级可见
        PaTestData.login(PaTestData.LEADER);
        IdpPlanVO.Detail seen = planService.detail(d.getId());
        assertEquals(d.getId(), seen.getId());
        assertEquals("李上级", seen.getLeaderName());
    }

    @Test
    @DisplayName("详情：发起后区间行带出（执行前也能看区间表）")
    void detailShowsPeriods() {
        IdpPlanDTO.CreateRequest req = baseReq(2, 1);
        req.setMonthNos(List.of(2, 3));
        IdpPlanVO.Detail d = planService.create(req);
        PaTestData.login(PaTestData.TARGET);
        IdpPlanVO.Detail seen = planService.detail(d.getId());
        assertEquals(2, seen.getPeriods().size());
        assertNull(seen.getDetails(), "执行前不应有明细档案");
    }

    // ================================================================ 手动结束 / 作废

    @Test
    @DisplayName("手动结束：执行中才可结束、不重算进度（F11）")
    void finishRules() {
        IdpPlanDTO.CreateRequest req = baseReq(2, 1);
        req.setMonthNos(List.of(1, 2, 3));
        IdpPlanVO.Detail d = planService.create(req);

        // 待上级填写（status=0）不能手动结束
        BusinessException e = assertThrows(BusinessException.class,
                () -> planService.finish(d.getId(), finishReq("提前结束")));
        assertEquals(40902, e.getCode());

        // 模拟到执行中
        jdbc.update("UPDATE uf_idp_plan SET status = 3, total_progress = 33.33,"
                + " done_period_count = 1, total_period_count = 3 WHERE id = ?", d.getId());
        planService.finish(d.getId(), finishReq("业务方向调整，提前结束"));

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT status, end_type, end_reason, total_progress, finish_time FROM uf_idp_plan WHERE id = ?",
                d.getId());
        assertEquals(4, ((Number) row.get("status")).intValue());
        assertEquals(3, ((Number) row.get("end_type")).intValue(), "end_type=3 手动");
        assertEquals(0, new java.math.BigDecimal("33.33")
                .compareTo((java.math.BigDecimal) row.get("total_progress")),
                "手动结束不重算进度（F11）");
        assertNotNull(row.get("finish_time"));
        // 幂等：再结束一次拒绝
        BusinessException e2 = assertThrows(BusinessException.class,
                () -> planService.finish(d.getId(), finishReq("再结束一次")));
        assertEquals(40902, e2.getCode());
    }

    @Test
    @DisplayName("作废：已结束的计划不可作废，留痕带原因")
    void voidRules() {
        IdpPlanDTO.CreateRequest req = baseReq(2, 1);
        req.setMonthNos(List.of(1, 2, 3));
        IdpPlanVO.Detail d = planService.create(req);

        planService.voidPlan(d.getId(), voidReq("发起时选错人"));
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT status, end_type FROM uf_idp_plan WHERE id = ?", d.getId());
        assertEquals(5, ((Number) row.get("status")).intValue());
        assertNull(row.get("end_type"), "作废不填 end_type（作废≠结束）");

        // 已作废重复作废拒绝
        BusinessException e = assertThrows(BusinessException.class,
                () -> planService.voidPlan(d.getId(), voidReq("再作废")));
        assertEquals(40902, e.getCode());

        // 已结束（status=4）不可作废
        jdbc.update("UPDATE uf_idp_plan SET status = 4 WHERE id = ?", d.getId());
        BusinessException e2 = assertThrows(BusinessException.class,
                () -> planService.voidPlan(d.getId(), voidReq("结束了还想作废")));
        assertEquals(40902, e2.getCode());
    }

    @Test
    @DisplayName("作废：通知本人+上级各一条，内容含原因（撤回同款口径）")
    void voidNotifiesSelfAndLeader() {
        IdpPlanDTO.CreateRequest req = baseReq(2, 1);
        req.setMonthNos(List.of(1, 2, 3));
        IdpPlanVO.Detail d = planService.create(req);
        long selfBefore = countPush(PaTestData.TARGET);
        long leaderBefore = countPush(PaTestData.LEADER);

        planService.voidPlan(d.getId(), voidReq("发起时选错周期，作废重发"));

        assertEquals(selfBefore + 1, countPush(PaTestData.TARGET), "本人收到一条作废通知");
        assertEquals(leaderBefore + 1, countPush(PaTestData.LEADER), "上级收到一条作废通知");
        // 推送内容带原因，当事人点得进来
        Integer withReason = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_push_msg WHERE receiver_id IN (?, ?)"
                        + " AND title LIKE '%作废%' AND content LIKE '%发起时选错周期%'",
                Integer.class, PaTestData.TARGET, PaTestData.LEADER);
        assertEquals(2, withReason, "两条通知都含作废原因");
        // log 留痕
        Integer logs = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = ? AND action = '作废'"
                        + " AND detail LIKE '%发起时选错周期%'",
                Integer.class, d.getId());
        assertEquals(1, logs);
    }

    @Test
    @DisplayName("重新发起预填：仅已作废可调，回填原周期/策略/说明/区间")
    void relaunchDraftRules() {
        // 按月 + 两个月份 + 说明
        IdpPlanDTO.CreateRequest req = baseReq(2, 1);
        req.setMonthNos(List.of(1, 2, 3));
        req.setRemark("季度试点，重点补项目复盘");
        IdpPlanVO.Detail d = planService.create(req);
        planService.voidPlan(d.getId(), voidReq("发起时选错人"));

        IdpPlanDTO.RelaunchDraft draft = planService.relaunchDraft(d.getId());
        assertEquals(d.getId(), draft.getPlanId());
        assertEquals(PaTestData.TARGET, draft.getResourceId());
        assertEquals(2, draft.getPeriodType());
        assertEquals(2026, draft.getPeriodYear());
        assertEquals(1, draft.getPeriodNo());
        assertEquals(1, draft.getReviewStrategy());
        assertEquals(List.of(1, 2, 3), draft.getMonthNos());
        assertEquals("季度试点，重点补项目复盘", draft.getRemark(),
                "remark 截「说明=」后的纯说明，不是整条 log 文案");
        assertTrue(draft.getWarnings().isEmpty(), "人员在册且无在途计划，不应有 warning");

        // 跳选月份：勾的是月份号不是顺序号（period_no 是 1..N，跳选时错位）
        IdpPlanDTO.CreateRequest skip = baseReq(1, null);
        skip.setMonthNos(List.of(1, 5, 12));
        IdpPlanVO.Detail ds = planService.create(skip);
        planService.voidPlan(ds.getId(), voidReq("跳选重发"));
        IdpPlanDTO.RelaunchDraft sd = planService.relaunchDraft(ds.getId());
        assertEquals(List.of(1, 5, 12), sd.getMonthNos(),
                "跳选回填的是当初勾的月份号，不是区间行顺序号");

        // 未作废的计划不可取预填
        IdpPlanDTO.CreateRequest req2 = baseReq(2, 2);
        req2.setMonthNos(List.of(4, 5, 6));
        IdpPlanVO.Detail d2 = planService.create(req2);
        BusinessException e = assertThrows(BusinessException.class,
                () -> planService.relaunchDraft(d2.getId()));
        // 占用同一人员的时间段先清掉，给后面的自定义区间用例腾地方
        planService.voidPlan(d2.getId(), voidReq("给自定义用例腾位"));
        assertEquals(40902, e.getCode());

        // 自定义区间计划：按区间还原
        IdpPlanDTO.CreateRequest c = customBaseReq();
        c.setReviewStrategy(3);
        c.setIntervals(List.of(interval(LocalDate.of(2026, 2, 1), LocalDate.of(2026, 2, 28)),
                interval(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31))));
        IdpPlanVO.Detail dc = planService.create(c);
        planService.voidPlan(dc.getId(), voidReq("区间配错了"));
        IdpPlanDTO.RelaunchDraft cd = planService.relaunchDraft(dc.getId());
        assertEquals(3, cd.getPeriodType());
        assertEquals(2, cd.getIntervals().size());
        assertEquals(LocalDate.of(2026, 2, 1), cd.getIntervals().get(0).getStart());
        assertEquals(LocalDate.of(2026, 3, 31), cd.getIntervals().get(1).getEnd());
    }

    @Test
    @DisplayName("重新发起预填：人员已不在人员表时 resourceId 置空并进 warnings")
    void relaunchDraftMissingPerson() {
        IdpPlanDTO.CreateRequest req = baseReq(2, 1);
        req.setMonthNos(List.of(1, 2, 3));
        IdpPlanVO.Detail d = planService.create(req);
        jdbc.update("DELETE FROM hrmresource WHERE id = ?", PaTestData.TARGET);
        planService.voidPlan(d.getId(), voidReq("换人重发"));

        IdpPlanDTO.RelaunchDraft draft = planService.relaunchDraft(d.getId());
        assertNull(draft.getResourceId(), "人不在了就不预填，页面由 HR 重选");
        assertTrue(draft.getWarnings().stream().anyMatch(w -> w.contains("已不在人员表")),
                "warnings 提示培养对象已不在人员表");
    }

    @Test
    @DisplayName("催办：推本人+上级各一条，log 留痕含留言")
    void urgeNotifiesAndLogs() {
        IdpPlanDTO.CreateRequest req = baseReq(2, 1);
        req.setMonthNos(List.of(1, 2, 3));
        IdpPlanVO.Detail d = planService.create(req);
        long selfBefore = countPush(PaTestData.TARGET);
        long leaderBefore = countPush(PaTestData.LEADER);

        IdpPlanDTO.UrgeRequest urge = new IdpPlanDTO.UrgeRequest();
        urge.setMessage("请尽快完成填写");
        planService.urge(d.getId(), urge);

        assertEquals(selfBefore + 1, countPush(PaTestData.TARGET), "本人收到一条");
        assertEquals(leaderBefore + 1, countPush(PaTestData.LEADER), "上级收到一条");
        Integer logs = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = ? AND action = '催办'"
                        + " AND detail LIKE '%请尽快完成填写%'",
                Integer.class, d.getId());
        assertEquals(1, logs);
    }

    @Test
    @DisplayName("催办：1 小时内重复催办拒绝（幂等），1 小时前的可再催")
    void urgeRateLimited() {
        IdpPlanDTO.CreateRequest req = baseReq(2, 1);
        req.setMonthNos(List.of(1, 2, 3));
        IdpPlanVO.Detail d = planService.create(req);

        planService.urge(d.getId(), new IdpPlanDTO.UrgeRequest());
        BusinessException e = assertThrows(BusinessException.class,
                () -> planService.urge(d.getId(), new IdpPlanDTO.UrgeRequest()));
        assertEquals(40902, e.getCode());

        // 把已有催办 log 改到 2 小时前 → 可再催
        jdbc.update("UPDATE uf_idp_log SET create_time = ? WHERE plan_id = ? AND action = '催办'",
                java.time.LocalDateTime.now().minusHours(2), d.getId());
        assertDoesNotThrow(() -> planService.urge(d.getId(), new IdpPlanDTO.UrgeRequest()));
    }

    @Test
    @DisplayName("催办：已结束/已作废的计划拒绝，非 HR 拒绝")
    void urgeGuards() {
        IdpPlanDTO.CreateRequest req = baseReq(2, 1);
        req.setMonthNos(List.of(1, 2, 3));
        IdpPlanVO.Detail d = planService.create(req);

        // 已结束
        jdbc.update("UPDATE uf_idp_plan SET status = 4 WHERE id = ?", d.getId());
        BusinessException e = assertThrows(BusinessException.class,
                () -> planService.urge(d.getId(), new IdpPlanDTO.UrgeRequest()));
        assertEquals(40902, e.getCode());

        // 非 HR
        jdbc.update("UPDATE uf_idp_plan SET status = 0 WHERE id = ?", d.getId());
        PaTestData.login(PaTestData.TARGET);
        BusinessException e2 = assertThrows(BusinessException.class,
                () -> planService.urge(d.getId(), new IdpPlanDTO.UrgeRequest()));
        assertEquals(40903, e2.getCode());
    }

    @Test
    @DisplayName("手动结束/作废：非 HR 拒绝")
    void finishVoidRequiresHr() {
        IdpPlanDTO.CreateRequest req = baseReq(2, 1);
        req.setMonthNos(List.of(1, 2, 3));
        IdpPlanVO.Detail d = planService.create(req);

        PaTestData.login(PaTestData.TARGET);
        BusinessException e1 = assertThrows(BusinessException.class,
                () -> planService.finish(d.getId(), finishReq("我自己结束")));
        assertEquals(40903, e1.getCode());
        BusinessException e2 = assertThrows(BusinessException.class,
                () -> planService.voidPlan(d.getId(), voidReq("我自己作废")));
        assertEquals(40903, e2.getCode());
    }

    // ================================================================ 删除（仅已作废）

    @Test
    @DisplayName("删除：作废后真删计划及全部关联数据，不可恢复")
    void deleteRemovesPlanAndChildren() {
        IdpPlanDTO.CreateRequest req = baseReq(2, 1);
        req.setMonthNos(List.of(1, 2, 3));
        IdpPlanVO.Detail d = planService.create(req);
        planService.voidPlan(d.getId(), voidReq("彻底不要了"));

        planService.deletePlan(d.getId());

        for (String table : new String[]{"uf_idp_review_period",
                "uf_idp_plan_item", "uf_idp_detail", "uf_idp_draft", "uf_idp_draft_cache", "uf_idp_goal",
                "uf_idp_log", "uf_idp_task", "uf_idp_review"}) {
            Long n = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM " + table + " WHERE plan_id = ?",
                    Long.class, d.getId());
            assertEquals(0L, n, table + " 应无残留");
        }
        // review_item 挂在任务下，按任务号查（任务已删 → 子查询为空 = 无残留）
        Long reviewItems = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_review_item WHERE task_id IN"
                        + " (SELECT id FROM uf_idp_task WHERE plan_id = ?)",
                Long.class, d.getId());
        assertEquals(0L, reviewItems, "review_item 应无残留");
        assertEquals(0L, countPlans(), "plan 行已删");
    }

    @Test
    @DisplayName("删除：未作废未结束的计划拒绝，已结束/回收站中可删，非 HR 拒绝")
    void deleteGuards() {
        IdpPlanDTO.CreateRequest req = baseReq(2, 1);
        req.setMonthNos(List.of(1, 2, 3));
        IdpPlanVO.Detail d = planService.create(req);

        // 执行中的不能直接删，要先撤回
        BusinessException e = assertThrows(BusinessException.class,
                () -> planService.deletePlan(d.getId()));
        assertEquals(40902, e.getCode());

        // 非 HR（哪怕计划已作废）
        jdbc.update("UPDATE uf_idp_plan SET status = 5 WHERE id = ?", d.getId());
        PaTestData.login(PaTestData.TARGET);
        e = assertThrows(BusinessException.class,
                () -> planService.deletePlan(d.getId()));
        assertEquals(40903, e.getCode());

        PaTestData.loginAs(HR, "hr-admin");
        planService.deletePlan(d.getId());
        assertEquals(0L, countPlans());

        // 不存在的计划
        BusinessException e2 = assertThrows(BusinessException.class,
                () -> planService.deletePlan(99999L));
        assertEquals(40904, e2.getCode());
    }

    @Test
    @DisplayName("回收站：已结束可软删（数据保留、列表消失）、可恢复；执行中拒绝")
    void trashAndRestore() {
        IdpPlanDTO.CreateRequest req = baseReq(2, 1);
        req.setMonthNos(List.of(1, 2, 3));
        IdpPlanVO.Detail d = planService.create(req);

        // 执行中的不能进回收站
        BusinessException e = assertThrows(BusinessException.class,
                () -> planService.trashPlan(d.getId()));
        assertEquals(40902, e.getCode());

        // 结束后进回收站（手动结束仅执行中可用，先模拟到执行中）
        PaTestData.loginAs(HR, "hr-admin");
        jdbc.update("UPDATE uf_idp_plan SET status = 3 WHERE id = ?", d.getId());
        planService.finish(d.getId(), finishReq("周期完成"));
        planService.trashPlan(d.getId());
        assertEquals(1, intOf("SELECT deleted FROM uf_idp_plan WHERE id = " + d.getId()));
        // 数据原样保留（区间行还在）
        assertEquals(3L, countOf("SELECT COUNT(*) FROM uf_idp_review_period WHERE plan_id = "
                + d.getId()));
        // 默认列表看不见、回收站看得见
        IdpPlanDTO.ListQuery normal = new IdpPlanDTO.ListQuery();
        normal.setScope("all");
        assertEquals(0, planService.list(normal).getList().stream()
                .filter(r -> r.getId().equals(d.getId())).count());
        IdpPlanDTO.ListQuery trashQ = new IdpPlanDTO.ListQuery();
        trashQ.setScope("trash");
        assertEquals(1, planService.list(trashQ).getList().stream()
                .filter(r -> r.getId().equals(d.getId())).count());
        // 对外读口被拦（详情 40904）
        PaTestData.loginAs(HR, "hr-admin");
        BusinessException e2 = assertThrows(BusinessException.class,
                () -> planService.detail(d.getId()));
        assertEquals(40904, e2.getCode());

        // 回收站中的计划不占名额：同周期可重新发起
        IdpPlanDTO.CreateRequest again = baseReq(2, 1);
        again.setMonthNos(List.of(1, 2, 3));
        IdpPlanVO.Detail d2 = assertDoesNotThrow(() -> planService.create(again));
        assertTrue(d2.getId() > d.getId());

        // 恢复：新计划在途且同周期 → 撞车阻断（40901）
        PaTestData.loginAs(HR, "hr-admin");
        BusinessException e3 = assertThrows(BusinessException.class,
                () -> planService.restorePlan(d.getId()));
        assertEquals(40901, e3.getCode());
        assertTrue(e3.getMessage().contains("已有新的发展计划"));

        // 删掉新计划后可恢复（作废 + 物理删除，走原删除链路）
        planService.voidPlan(d2.getId(), voidReq("让位给旧计划"));
        planService.deletePlan(d2.getId());
        planService.restorePlan(d.getId());
        assertEquals(0, intOf("SELECT deleted FROM uf_idp_plan WHERE id = " + d.getId()));
        assertEquals(4, intOf("SELECT status FROM uf_idp_plan WHERE id = " + d.getId()));
    }

    @Test
    @DisplayName("回收站：物理删除清空全部数据（含复盘评价），不限量不限时")
    void trashPhysicalDelete() {
        IdpPlanDTO.CreateRequest req = baseReq(2, 1);
        req.setMonthNos(List.of(1, 2, 3));
        IdpPlanVO.Detail d = planService.create(req);
        PaTestData.loginAs(HR, "hr-admin");
        jdbc.update("UPDATE uf_idp_plan SET status = 3 WHERE id = ?", d.getId());
        planService.finish(d.getId(), finishReq("周期完成"));
        planService.trashPlan(d.getId());

        planService.deletePlan(d.getId());
        assertEquals(0L, countPlans());
        assertEquals(0L, countOf("SELECT COUNT(*) FROM uf_idp_review_period WHERE plan_id = "
                + d.getId()));
    }

    // ================================================================ 发起选人：上级带出

    @Test
    @DisplayName("发起选人：paItems 带出直接上级（与 create 快照同源 managerid）")
    void paItemsCarriesLeader() {
        // 种子：张被测(8101) 的 managerid = 李上级(8102)
        var info = optionService.paItems(PaTestData.TARGET);
        assertEquals(PaTestData.LEADER, info.getLeaderResourceId(), "带出的上级 = 泛微 managerid");
        assertEquals("李上级", info.getLeaderName());
        assertNull(info.getLeaderMessage(), "带出成功时无提示");

        // 上级自己没有上级 → leaderMessage 提示手选，不拦发起
        var self = optionService.paItems(PaTestData.LEADER);
        assertNull(self.getLeaderResourceId());
        assertTrue(self.getLeaderMessage() != null && self.getLeaderMessage().contains("未维护直接上级"),
                "缺组织关系给提示：" + self.getLeaderMessage());
    }

    // ================================================================ 夹具

    /** 年度 / 季度基础入参（periodType=1/2 时 periodYear=2026；策略默认按月，按周/自定义用例自行覆盖） */
    private IdpPlanDTO.CreateRequest baseReq(int periodType, Integer periodNo) {
        IdpPlanDTO.CreateRequest req = new IdpPlanDTO.CreateRequest();
        req.setResourceId(PaTestData.TARGET);
        req.setPeriodType(periodType);
        req.setPeriodYear(2026);
        req.setPeriodNo(periodNo);
        req.setReviewStrategy(1);
        req.setEvalMode(1);
        return req;
    }

    /** 自定义周期的基础入参（periodType=3，策略由调用方设置） */
    private IdpPlanDTO.CreateRequest customBaseReq() {
        IdpPlanDTO.CreateRequest req = new IdpPlanDTO.CreateRequest();
        req.setResourceId(PaTestData.TARGET);
        req.setPeriodType(3);
        req.setPeriodStart(LocalDate.of(2026, 1, 1));
        req.setPeriodEnd(LocalDate.of(2026, 12, 31));
        return req;
    }

    private IdpPlanDTO.IntervalDTO interval(LocalDate start, LocalDate end) {
        IdpPlanDTO.IntervalDTO dto = new IdpPlanDTO.IntervalDTO();
        dto.setStart(start);
        dto.setEnd(end);
        return dto;
    }

    private IdpPlanDTO.FinishRequest finishReq(String reason) {
        IdpPlanDTO.FinishRequest req = new IdpPlanDTO.FinishRequest();
        req.setReason(reason);
        return req;
    }

    private long countOf(String sql) {
        Long n = jdbc.queryForObject(sql, Long.class);
        return n == null ? 0 : n;
    }

    private IdpPlanDTO.VoidRequest voidReq(String reason) {
        IdpPlanDTO.VoidRequest req = new IdpPlanDTO.VoidRequest();
        req.setReason(reason);
        return req;
    }

    private long countPlans() {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM uf_idp_plan", Long.class);
        return n == null ? 0 : n;
    }

    private int intOf(String sql) {
        Integer n = jdbc.queryForObject(sql, Integer.class);
        return n == null ? 0 : n;
    }

    /** 某人收到的推送总数（催办用例对比前后差值） */
    private long countPush(long receiverId) {
        Long n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_push_msg WHERE receiver_id = ?", Long.class, receiverId);
        return n == null ? 0 : n;
    }

    /** list() 返回 PageResult 的小包装，简化断言 */
    private record PageHolder(com.company.ability.dto.PageResult<IdpPlanVO.Row> page) {
        long total() {
            return page.getTotal();
        }

        IdpPlanVO.Row first() {
            return page.getList().get(0);
        }
    }
}
