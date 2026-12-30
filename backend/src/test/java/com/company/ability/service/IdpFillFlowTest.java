package com.company.ability.service;

import com.company.ability.context.DimensionContext;
import com.company.ability.exception.BusinessException;
import com.company.ability.idp.service.IdpFillService;
import com.company.ability.idp.service.IdpPlanService;
import com.company.ability.idp.service.dto.IdpFillDTO;
import com.company.ability.idp.service.dto.IdpPlanDTO;
import com.company.ability.idp.service.vo.IdpFillVO;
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
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * IDP 第二批测试：填写流转（接口 4~8 + 就地保存 / 驳回 R9）。
 *
 * <p>与发起测试同一套断言哲学：「闸门顺序与闸门内容」——每个拒绝断言错误码、
 * 且不留半个快照行；正向用例断言状态机推进 + 留痕（log）+ 推送。
 * R8 撤回 2026-12-30 废除（合并前就地可编辑），原撤回用例同步下线。</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@DisplayName("IDP 填写流转测试")
class IdpFillFlowTest {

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
    /** 能力项（uf_pa_item.id，走 PaTestData 岗位夹具种出） */
    private long paItemId;

    /** 发起 HR（系统管理员）。刻意不与 LEADER 同人：40903「非上级」的用例需要这两个身份分得开 */
    private static final long HR = PaTestData.RATER_B;
    /** 培养对象 = 张被测，直接上级 = 李上级（同 PaTestData 常量） */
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

    // ================================================================ 接口 4：第一部分

    @Test
    @DisplayName("第一部分：上级提交后 0→1，goals/plan_items 落库，推送本人")
    void submitsPart1() {
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitPart1(planId, part1Req());

        assertEquals(1, statusOf(planId));
        assertEquals(2, count("SELECT COUNT(*) FROM uf_idp_goal WHERE plan_id = " + planId));
        assertEquals(1, count("SELECT COUNT(*) FROM uf_idp_plan_item WHERE plan_id = " + planId
                + " AND item_id = " + paItemId + " AND sort = 1"));
        assertEquals("沟通能力", jdbc.queryForObject(
                "SELECT item_name FROM uf_idp_plan_item WHERE plan_id = ? AND sort = 1",
                String.class, planId));
        assertEquals(1, count("SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = " + planId
                + " AND action = '提交第一部分'"));
        assertEquals(1, count("SELECT COUNT(*) FROM uf_push_msg WHERE receiver_id = " + SELF));
    }

    @Test
    @DisplayName("第一部分：仅限上级本人——本人/HR 提交都是 40903，状态不动")
    void part1RequiresLeader() {
        // 本人提交
        PaTestData.loginAs(SELF, "zhangbc");
        BusinessException e1 = assertThrows(BusinessException.class,
                () -> fillService.submitPart1(planId, part1Req()));
        assertEquals(40903, e1.getCode());
        // HR（系统管理员）也不行：T1/T3 明确「仅限上级」
        PaTestData.loginAs(HR, "hr-admin");
        BusinessException e2 = assertThrows(BusinessException.class,
                () -> fillService.submitPart1(planId, part1Req()));
        assertEquals(40903, e2.getCode());
        assertEquals(0, statusOf(planId));
        assertEquals(0, count("SELECT COUNT(*) FROM uf_idp_goal WHERE plan_id = " + planId));
    }

    @Test
    @DisplayName("第一部分：状态 1 不可重复提交（40902）")
    void part1RejectsWrongState() {
        advanceToBothFilling();
        PaTestData.loginAs(LEADER, "u" + LEADER);
        BusinessException e = assertThrows(BusinessException.class,
                () -> fillService.submitPart1(planId, part1Req()));
        assertEquals(40902, e.getCode());
    }

    @Test
    @DisplayName("第一部分：手填项必须带名称；选定项名称以 uf_pa_item 为准")
    void part1ItemNameRules() {
        PaTestData.loginAs(LEADER, "u" + LEADER);
        IdpFillDTO.Part1Request req = part1Req();
        req.getItems().get(0).setItemId(0L);
        req.getItems().get(0).setItemName(null);
        BusinessException e = assertThrows(BusinessException.class,
                () -> fillService.submitPart1(planId, req));
        assertEquals(400, e.getCode());
        assertTrue(e.getMessage().contains("手填能力项"));
    }

    @Test
    @DisplayName("第一部分：选定项缺目标等级→400（2026-12-16 必填；DB 列 NOT NULL 空值会 500）")
    void part1RejectsMissingTargetLevel() {
        PaTestData.loginAs(LEADER, "u" + LEADER);
        IdpFillDTO.Part1Request req = part1Req();
        req.getItems().get(0).setTargetLevelName(null);
        BusinessException e = assertThrows(BusinessException.class,
                () -> fillService.submitPart1(planId, req));
        assertEquals(400, e.getCode());
        assertTrue(e.getMessage().contains("目标等级"));
        assertEquals(0, statusOf(planId));
        assertEquals(0, count("SELECT COUNT(*) FROM uf_idp_plan_item WHERE plan_id = " + planId));
    }

    @Test
    @DisplayName("第一部分：同一能力项选两次→400 查重拦截（不落 DB 唯一索引 500）")
    void part1RejectsDuplicateItem() {
        PaTestData.loginAs(LEADER, "u" + LEADER);
        // 请求里同一 itemId 出现两次：DB 的 UX_idp_plan_item_item(plan_id, item_id) 会炸
        // DuplicateKeyException（500「服务暂不可用」），校验层应提前 400
        IdpFillDTO.Part1Item dup = new IdpFillDTO.Part1Item();
        dup.setItemId(paItemId);
        dup.setTargetLevelName("优秀");
        IdpFillDTO.Part1Request req = part1Req();
        req.setItems(List.of(req.getItems().get(0), dup));
        BusinessException e = assertThrows(BusinessException.class,
                () -> fillService.submitPart1(planId, req));
        assertEquals(400, e.getCode());
        assertTrue(e.getMessage().contains("重复"));
        assertEquals(0, statusOf(planId));
        assertEquals(0, count("SELECT COUNT(*) FROM uf_idp_plan_item WHERE plan_id = " + planId));
    }

    @Test
    @DisplayName("第一部分：手填项落 item_source=2、当前等级强制清空；测评项 source=1（Q-4 双通道）")
    void part1ManualItemSourcePersisted() {
        seedPaItem();
        PaTestData.loginAs(LEADER, "u" + LEADER);
        IdpFillDTO.Part1Request req = part1Req();
        IdpFillDTO.Part1Item manual = new IdpFillDTO.Part1Item();
        manual.setItemId(0L);
        manual.setItemSource(2);
        manual.setItemName("  跨部门项目推进  ");
        manual.setTargetLevelName("优秀");
        manual.setCurrentLevelName("3.2"); // 手填项带不出测评分数，服务端应强制清空
        req.setItems(List.of(req.getItems().get(0), manual));
        fillService.submitPart1(planId, req);
        assertEquals(1, statusOf(planId));
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT item_source, item_name, current_level_name, item_id FROM uf_idp_plan_item"
                        + " WHERE plan_id = ? AND item_id < 0", planId);
        assertEquals(2, ((Number) row.get("item_source")).intValue());
        assertEquals("跨部门项目推进", row.get("item_name")); // 去首尾空格
        assertNull(row.get("current_level_name"));
        // 手填项落负数自增 id（暂存/合并按 item_id 关联行，全 0 会互相覆盖）
        assertTrue(((Number) row.get("item_id")).longValue() < 0);
        Map<String, Object> picked = jdbc.queryForMap(
                "SELECT item_source FROM uf_idp_plan_item WHERE plan_id = ? AND item_id = ?", planId, paItemId);
        assertEquals(1, ((Number) picked.get("item_source")).intValue());
    }

    @Test
    @DisplayName("第一部分：手填名与测评候选列表同名→400 引导回列表选择（Q-4）")
    void part1ManualNameCollidesWithCandidates() {
        seedPaItem(); // 候选里有「沟通能力」
        wireTargetPost(); // TARGET 泛微岗位 →「人事专员」，候选按名字对齐
        PaTestData.loginAs(LEADER, "u" + LEADER);
        IdpFillDTO.Part1Request req = part1Req();
        req.getItems().get(0).setItemId(0L);
        req.getItems().get(0).setItemSource(2);
        req.getItems().get(0).setItemName("沟通能力");
        req.getItems().get(0).setTargetLevelName("优秀");
        BusinessException e = assertThrows(BusinessException.class,
                () -> fillService.submitPart1(planId, req));
        assertEquals(400, e.getCode());
        assertTrue(e.getMessage().contains("候选列表"));
        assertEquals(0, statusOf(planId));
    }

    @Test
    @DisplayName("第一部分：测评选+手填同名→400 跨来源防重（Q-4 名称防重跨来源同拦）")
    void part1CrossSourceNameCollision() {
        seedPaItem();
        PaTestData.loginAs(LEADER, "u" + LEADER);
        // 手填「沟通能力」+ 测评选「沟通能力」(paItemId) —— 名称对撞，即使来源不同也拦
        IdpFillDTO.Part1Item manual = new IdpFillDTO.Part1Item();
        manual.setItemId(0L);
        manual.setItemSource(2);
        manual.setItemName("沟通能力");
        manual.setTargetLevelName("优秀");
        manual.setCurrentLevelName(null);
        IdpFillDTO.Part1Request req = part1Req(); // 测评项名=沟通能力
        req.setItems(List.of(req.getItems().get(0), manual));
        BusinessException e = assertThrows(BusinessException.class,
                () -> fillService.submitPart1(planId, req));
        assertEquals(400, e.getCode());
        assertTrue(e.getMessage().contains("重复"));
        assertEquals(0, statusOf(planId));
    }

    @Test
    @DisplayName("第一部分：itemSource 缺省按 itemId 兼容历史调用（>0=测评 / 0=手填）")
    void part1SourceDefaultsCompat() {
        seedPaItem();
        PaTestData.loginAs(LEADER, "u" + LEADER);
        IdpFillDTO.Part1Request req = part1Req(); // 不传 itemSource，itemId>0 → 测评
        IdpFillDTO.Part1Item manual = new IdpFillDTO.Part1Item();
        manual.setItemId(0L); // 不传 itemSource，itemId=0 → 手填
        manual.setItemName("跨部门项目推进");
        manual.setTargetLevelName("优秀");
        req.setItems(List.of(req.getItems().get(0), manual));
        fillService.submitPart1(planId, req);
        assertEquals(1, statusOf(planId));
        assertEquals(1, count("SELECT COUNT(*) FROM uf_idp_plan_item WHERE plan_id = " + planId
                + " AND item_source = 2 AND item_id < 0"));
        assertEquals(1, count("SELECT COUNT(*) FROM uf_idp_plan_item WHERE plan_id = " + planId
                + " AND item_source = 1 AND item_id = " + paItemId));
    }

    @Test
    @DisplayName("第一部分：两条手填项落互不相同的负数 item_id（-1/-2…，下游按 id 关联才不串行）")
    void part1ManualItemsGetDistinctNegativeIds() {
        seedPaItem();
        PaTestData.loginAs(LEADER, "u" + LEADER);
        IdpFillDTO.Part1Request req = part1Req();
        IdpFillDTO.Part1Item m1 = new IdpFillDTO.Part1Item();
        m1.setItemId(0L);
        m1.setItemSource(2);
        m1.setItemName("跨部门项目推进");
        m1.setTargetLevelName("优秀");
        IdpFillDTO.Part1Item m2 = new IdpFillDTO.Part1Item();
        m2.setItemId(0L);
        m2.setItemSource(2);
        m2.setItemName("向上汇报");
        m2.setTargetLevelName("良好");
        req.setItems(List.of(req.getItems().get(0), m1, m2));
        fillService.submitPart1(planId, req);
        List<Long> ids = jdbc.queryForList(
                "SELECT item_id FROM uf_idp_plan_item WHERE plan_id = ? AND item_id < 0"
                        + " ORDER BY sort", Long.class, planId);
        assertEquals(2, ids.size());
        assertEquals(Set.of(-1L, -2L), Set.copyOf(ids));
    }

    // ================================================================ 接口 6：草稿提交

    @Test
    @DisplayName("草稿：双方提交后自动 1→2 并通知上级；各一行快照")
    void bothDraftsAutoAdvance() {
        advanceToBothFilling();
        PaTestData.loginAs(SELF, "zhangbc");
        fillService.submitDraft(planId, selfDraftReq());
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitDraft(planId, leaderDraftReq());

        assertEquals(2, statusOf(planId));
        assertEquals(2, count("SELECT COUNT(*) FROM uf_idp_draft WHERE plan_id = " + planId));
        assertEquals(1, count("SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = " + planId
                + " AND action = '待合并'"));
        assertEquals(1, count("SELECT COUNT(*) FROM uf_push_msg WHERE receiver_id = " + LEADER
                + " AND title = 'IDP 计划进展'"));
    }

    @Test
    @DisplayName("草稿：状态 0 时提交被拒（必须先有第一部分）")
    void draftRequiresState1() {
        PaTestData.loginAs(SELF, "zhangbc");
        BusinessException e = assertThrows(BusinessException.class,
                () -> fillService.submitDraft(planId, selfDraftReq()));
        assertEquals(40902, e.getCode());
    }

    @Test
    @DisplayName("草稿：重复提交覆盖更新（最终快照保留），不加行")
    void draftResubmitOverwrites() {
        advanceToBothFilling();
        PaTestData.loginAs(SELF, "zhangbc");
        fillService.submitDraft(planId, selfDraftReq());
        IdpFillDTO.DraftRequest second = selfDraftReq();
        second.getItems().get(0).setMeasure("修订后的衡量标准");
        fillService.submitDraft(planId, second);

        assertEquals(1, count("SELECT COUNT(*) FROM uf_idp_draft WHERE plan_id = " + planId
                + " AND author_role = 1"));
        assertTrue(jdbc.queryForObject(
                "SELECT detail_json FROM uf_idp_draft WHERE plan_id = ? AND author_role = 1",
                String.class, planId).contains("修订后的衡量标准"));
        // 单方提交不推进状态
        assertEquals(1, statusOf(planId));
    }

    @Test
    @DisplayName("草稿：完成时间不在计划周期内被拒（2026-12-17，防复盘期外截止日误判逾期）")
    void draftRejectsDueDateOutOfPeriod() {
        advanceToBothFilling();
        PaTestData.loginAs(SELF, "zhangbc");
        IdpFillDTO.DraftRequest req = selfDraftReq();
        req.getItems().get(0).setDueDate(LocalDate.of(2025, 12, 31)); // 周期 2026 全年
        BusinessException e = assertThrows(BusinessException.class,
                () -> fillService.submitDraft(planId, req));
        assertEquals(400, e.getCode());
        assertTrue(e.getMessage().contains("计划周期"));
        // 快照未落
        assertEquals(0, count("SELECT COUNT(*) FROM uf_idp_draft WHERE plan_id = " + planId
                + " AND author_role = 1"));
    }

    @Test
    @DisplayName("合并：终稿完成时间不在周期内被拒，不留明细行")
    void mergeRejectsDueDateOutOfPeriod() {
        advanceToMerging();
        PaTestData.loginAs(LEADER, "u" + LEADER);
        IdpFillDTO.MergeRequest req = mergeReq();
        req.getItems().get(0).setDueDate(LocalDate.of(2027, 1, 31)); // 周期 2026 全年
        BusinessException e = assertThrows(BusinessException.class, () -> fillService.merge(planId, req));
        assertEquals(400, e.getCode());
        assertTrue(e.getMessage().contains("计划周期"));
        assertEquals(0, count("SELECT COUNT(*) FROM uf_idp_detail WHERE plan_id = " + planId),
                "校验失败不留半个明细行");
    }

    // ================================================================ 接口 5：互不可见

    @Test
    @DisplayName("填写页：只返回调用者自己的草稿（互不可见 Q1）")
    void myDraftIsolation() {
        advanceToBothFilling();
        PaTestData.loginAs(SELF, "zhangbc");
        fillService.submitDraft(planId, selfDraftReq());

        // 本人视角：看得到自己的
        IdpFillVO.MyDraft mine = fillService.myDraft(planId);
        assertEquals(1, mine.getAuthorRole());
        assertEquals(1, mine.getItems().size());
        assertEquals("每日一讲", mine.getItems().get(0).getContent());
        assertEquals(1, mine.getItems().get(0).getOwners().size());
        assertEquals("王甲", mine.getItems().get(0).getOwners().get(0).getName());

        // 上级视角：自己没提交 → 空，且看不到本人的内容
        PaTestData.loginAs(LEADER, "u" + LEADER);
        IdpFillVO.MyDraft leaders = fillService.myDraft(planId);
        assertEquals(2, leaders.getAuthorRole());
        assertEquals(0, leaders.getItems().size());
    }

    @Test
    @DisplayName("填写页：非本人/上级的第三方不可进入填写页（40903）")
    void myDraftRejectsOthers() {
        // HR 恰好就是上级（夹具里 HR=LEADER）→ 走上级分支不报错；换一个无关人员断言
        PaTestData.loginAs(PaTestData.RATER_A, "wangjia");
        BusinessException e = assertThrows(BusinessException.class, () -> fillService.myDraft(planId));
        assertEquals(40903, e.getCode());
    }

    // ================================================================ 接口 6 附加：能力项级暂存（保存本项）

    @Test
    @DisplayName("暂存：半成品可存（不校验必填），myDraft 回显；不推进状态、不写 log、不动正式草稿")
    void cacheDraftItemAllowsHalfFilled() {
        advanceToBothFilling();
        PaTestData.loginAs(SELF, "zhangbc");
        IdpFillDTO.DraftCacheRequest req = new IdpFillDTO.DraftCacheRequest();
        req.setItemId(paItemId);
        // 故意只填类别，内容/衡量/时间/责任人全空 → 半成品也允许
        IdpFillDTO.DraftItem partial = new IdpFillDTO.DraftItem();
        partial.setItemId(paItemId);
        partial.setItemName("前端乱写的名字");
        partial.setTargetLevelName("前端乱写的等级");
        partial.setCategory(2);
        partial.setContent("");
        partial.setMeasure("");
        req.setItems(List.of(partial));

        LocalDateTime savedAt = fillService.cacheDraftItem(planId, req);
        assertNotNull(savedAt);

        assertEquals(1, statusOf(planId), "暂存不推进状态");
        assertEquals(0, count("SELECT COUNT(*) FROM uf_idp_draft WHERE plan_id = " + planId
                + " AND author_role = 1"), "暂存不写正式草稿");
        assertEquals(0, count("SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = " + planId
                + " AND action = '暂存'"), "暂存不写 log");
        // 名称/等级以 plan_item 快照为准（不接受前端改写）
        assertTrue(jdbc.queryForObject(
                "SELECT detail_json FROM uf_idp_draft_cache WHERE plan_id = ? AND author_role = 1",
                String.class, planId).contains("沟通能力"));
        assertFalse(jdbc.queryForObject(
                "SELECT detail_json FROM uf_idp_draft_cache WHERE plan_id = ? AND author_role = 1",
                String.class, planId).contains("前端乱写的等级"));

        IdpFillVO.MyDraft mine = fillService.myDraft(planId);
        assertEquals(1, mine.getCaches().size());
        assertEquals(paItemId, mine.getCaches().get(0).getItemId());
        assertNotNull(mine.getCaches().get(0).getUpdateTime());
        assertEquals(1, mine.getCaches().get(0).getItems().size());
        assertEquals(2, mine.getCaches().get(0).getItems().get(0).getCategory());
        assertEquals("沟通能力", mine.getCaches().get(0).getItems().get(0).getItemName());

        // 互不可见：上级看不到本人的暂存
        PaTestData.loginAs(LEADER, "u" + LEADER);
        assertEquals(0, fillService.myDraft(planId).getCaches().size());
    }

    @Test
    @DisplayName("暂存：按能力项各存各的，重复保存只覆盖该能力项")
    void cacheDraftItemIsolatesByItem() {
        advanceToBothFilling();
        long secondItemId = data.item(modelService, postIdOf(), categoryIdOf(), "协作能力", "50", 1, 0);
        // 第二个能力项挂进第一部分（能力项清单）
        jdbc.update("INSERT INTO uf_idp_plan_item (dimension_id, plan_id, sort, item_id, item_name,"
                        + " target_level_name) VALUES (?, ?, 2, ?, '协作能力', '优秀')",
                PaTestData.DIM, planId, secondItemId);
        PaTestData.loginAs(SELF, "zhangbc");

        fillService.cacheDraftItem(planId, cacheReq(paItemId, "A 稿"));
        fillService.cacheDraftItem(planId, cacheReq(secondItemId, "B 稿"));
        assertEquals(2, count("SELECT COUNT(*) FROM uf_idp_draft_cache WHERE plan_id = " + planId
                + " AND author_role = 1"), "两个能力项各一行");

        // 再存第一项：只覆盖第一项，第二项原样保留
        fillService.cacheDraftItem(planId, cacheReq(paItemId, "A 稿二版"));
        assertEquals(2, count("SELECT COUNT(*) FROM uf_idp_draft_cache WHERE plan_id = " + planId
                + " AND author_role = 1"));
        String jsonB = jdbc.queryForObject(
                "SELECT detail_json FROM uf_idp_draft_cache WHERE plan_id = ? AND author_role = 1 AND item_id = ?",
                String.class, planId, secondItemId);
        assertTrue(jsonB.contains("B 稿"));
        String jsonA = jdbc.queryForObject(
                "SELECT detail_json FROM uf_idp_draft_cache WHERE plan_id = ? AND author_role = 1 AND item_id = ?",
                String.class, planId, paItemId);
        assertTrue(jsonA.contains("A 稿二版"));
    }

    @Test
    @DisplayName("暂存：身份/状态/能力项归属/类别/责任人格式的闸门")
    void cacheDraftItemGates() {
        advanceToBothFilling();
        // 无关人员 → 40903
        PaTestData.loginAs(PaTestData.RATER_A, "wangjia");
        assertEquals(40903, assertThrows(BusinessException.class,
                () -> fillService.cacheDraftItem(planId, cacheReq(paItemId, "x"))).getCode());

        PaTestData.loginAs(SELF, "zhangbc");
        // 能力项不属于本计划 → 400
        assertEquals(400, assertThrows(BusinessException.class,
                () -> fillService.cacheDraftItem(planId, cacheReq(99999L, "x"))).getCode());
        // 类别非法 → 400
        IdpFillDTO.DraftCacheRequest badCat = cacheReq(paItemId, "x");
        badCat.getItems().get(0).setCategory(9);
        assertEquals(400, assertThrows(BusinessException.class,
                () -> fillService.cacheDraftItem(planId, badCat)).getCode());
        // 责任人非法（负数）→ 400
        IdpFillDTO.DraftCacheRequest badOwner = cacheReq(paItemId, "x");
        badOwner.getItems().get(0).setOwnerIds(List.of(-1L));
        assertEquals(400, assertThrows(BusinessException.class,
                () -> fillService.cacheDraftItem(planId, badOwner)).getCode());

        // 已正式提交（未撤回）→ 40902
        fillService.submitDraft(planId, selfDraftReq());
        assertEquals(40902, assertThrows(BusinessException.class,
                () -> fillService.cacheDraftItem(planId, cacheReq(paItemId, "x"))).getCode());

        // 状态 2/3 不可暂存（对方提交后进入待合并）→ 40902
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitDraft(planId, leaderDraftReq());
        assertEquals(2, statusOf(planId));
        assertEquals(40902, assertThrows(BusinessException.class,
                () -> fillService.cacheDraftItem(planId, cacheReq(paItemId, "x"))).getCode());
    }

    @Test
    @DisplayName("暂存：正式提交成功只清自己的暂存，对方暂存保留")
    void submitDraftClearsOwnCacheOnly() {
        advanceToBothFilling();
        PaTestData.loginAs(SELF, "zhangbc");
        fillService.cacheDraftItem(planId, cacheReq(paItemId, "本人半成品"));
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.cacheDraftItem(planId, cacheReq(paItemId, "上级半成品"));

        PaTestData.loginAs(SELF, "zhangbc");
        fillService.submitDraft(planId, selfDraftReq());
        assertEquals(0, count("SELECT COUNT(*) FROM uf_idp_draft_cache WHERE plan_id = " + planId
                + " AND author_role = 1"), "本人提交后自己的暂存清空");
        assertEquals(1, count("SELECT COUNT(*) FROM uf_idp_draft_cache WHERE plan_id = " + planId
                + " AND author_role = 2"), "上级暂存不受影响");
    }

    private IdpFillDTO.DraftCacheRequest cacheReq(Long itemId, String content) {
        IdpFillDTO.DraftCacheRequest req = new IdpFillDTO.DraftCacheRequest();
        req.setItemId(itemId);
        IdpFillDTO.DraftItem item = new IdpFillDTO.DraftItem();
        item.setItemId(itemId);
        item.setCategory(1);
        item.setContent(content);
        item.setMeasure("月度评分 ≥ 4 分");
        item.setDueDate(LocalDate.of(2026, 6, 30));
        item.setOwnerIds(List.of(OWNER_A));
        req.setItems(List.of(item));
        return req;
    }

    private Long postIdOf() {
        return jdbc.queryForObject("SELECT post_id FROM uf_pa_category WHERE category_name = '通用能力'",
                Long.class);
    }

    private Long categoryIdOf() {
        return jdbc.queryForObject("SELECT id FROM uf_pa_category WHERE category_name = '通用能力'",
                Long.class);
    }

    // ================================================================ 就地保存（2026-12-30，R8 撤回废除）

    @Test
    @DisplayName("就地保存：双方填写中已提交的一方，可改自己某能力项的行——写回正式快照并刷新提交时间")
    void saveDraftItemOverwritesItemRows() {
        advanceToBothFilling();
        PaTestData.loginAs(SELF, "zhangbc");
        fillService.submitDraft(planId, selfDraftReq());

        IdpFillVO.MyDraft before = fillService.myDraft(planId);
        assertEquals(1, before.getItems().size());

        // 同能力项整组换成 2 行
        IdpFillDTO.DraftCacheRequest save = new IdpFillDTO.DraftCacheRequest();
        save.setItemId(before.getItems().get(0).getItemId());
        IdpFillDTO.DraftItem row = new IdpFillDTO.DraftItem();
        row.setItemId(save.getItemId());
        row.setItemName(before.getItems().get(0).getItemName());
        row.setCategory(1);
        row.setContent("就地改过的内容");
        row.setMeasure("改过的衡量标准");
        row.setDueDate(LocalDate.of(2026, 6, 30));
        row.setOwnerIds(List.of(OWNER_A));
        save.setItems(List.of(row));
        LocalDateTime saved = fillService.saveDraftItem(planId, save);
        assertNotNull(saved);

        IdpFillVO.MyDraft after = fillService.myDraft(planId);
        assertEquals(1, after.getItems().size(), "同能力项整组覆盖，不是追加");
        assertEquals("就地改过的内容", after.getItems().get(0).getContent());
        // H2/H2 兼容模式下 TIMESTAMP 截断纳秒，比较到毫秒
        assertEquals(saved.truncatedTo(java.time.temporal.ChronoUnit.MILLIS),
                after.getSubmitTime().truncatedTo(java.time.temporal.ChronoUnit.MILLIS),
                "提交时间刷新为最后保存时间");
        // 状态不动、无留痕（就地保存不是流程动作）
        assertEquals(1, statusOf(planId));
        assertEquals(0, count("SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = " + planId
                + " AND action = '撤回草稿'"));
    }

    @Test
    @DisplayName("就地保存：只动指定能力项，其他能力项的行不丢")
    void saveDraftItemKeepsOtherItems() {
        advanceToBothFilling();
        PaTestData.loginAs(SELF, "zhangbc");
        // 两行不同类别（同能力项）：改成只覆盖其中一类，另一类行保留
        IdpFillDTO.DraftRequest twoCats = selfDraftReq();
        IdpFillDTO.DraftItem extra = new IdpFillDTO.DraftItem();
        IdpFillDTO.DraftItem base = twoCats.getItems().get(0);
        extra.setItemId(base.getItemId());
        extra.setItemName(base.getItemName());
        extra.setTargetLevelName(base.getTargetLevelName());
        extra.setCategory(2);
        extra.setContent("他人辅导的行动");
        extra.setMeasure("衡量");
        extra.setDueDate(LocalDate.of(2026, 6, 30));
        extra.setOwnerIds(List.of(OWNER_A));
        twoCats.setItems(List.of(base, extra));
        fillService.submitDraft(planId, twoCats);

        IdpFillVO.MyDraft before = fillService.myDraft(planId);
        assertEquals(2, before.getItems().size());

        // 只覆盖类别 2 的行
        IdpFillDTO.DraftCacheRequest save = new IdpFillDTO.DraftCacheRequest();
        save.setItemId(base.getItemId());
        IdpFillDTO.DraftItem row = new IdpFillDTO.DraftItem();
        row.setItemId(base.getItemId());
        row.setItemName(base.getItemName());
        row.setCategory(2);
        row.setContent("他人辅导改后");
        row.setMeasure("衡量");
        row.setDueDate(LocalDate.of(2026, 6, 30));
        row.setOwnerIds(List.of(OWNER_A));
        save.setItems(List.of(row));
        fillService.saveDraftItem(planId, save);

        IdpFillVO.MyDraft after = fillService.myDraft(planId);
        assertEquals(2, after.getItems().size(), "类别 1 的行保留");
        assertEquals("他人辅导改后", after.getItems().stream()
                .filter(i -> i.getCategory() == 2).findFirst().orElseThrow().getContent());
    }

    @Test
    @DisplayName("就地保存：待合并也可改；改完上级合并页看到的是最新内容")
    void saveDraftItemVisibleInMerging() {
        advanceToMerging();
        PaTestData.loginAs(SELF, "zhangbc");
        IdpFillVO.MyDraft mine = fillService.myDraft(planId);
        IdpFillDTO.DraftCacheRequest save = new IdpFillDTO.DraftCacheRequest();
        save.setItemId(mine.getItems().get(0).getItemId());
        IdpFillDTO.DraftItem row = new IdpFillDTO.DraftItem();
        row.setItemId(save.getItemId());
        row.setItemName(mine.getItems().get(0).getItemName());
        row.setCategory(1);
        row.setContent("待合并下就地改");
        row.setMeasure("衡量");
        row.setDueDate(LocalDate.of(2026, 6, 30));
        row.setOwnerIds(List.of(OWNER_A));
        save.setItems(List.of(row));
        fillService.saveDraftItem(planId, save);

        // 状态仍是 2，不退回 1
        assertEquals(2, statusOf(planId));
        // 上级合并页读到最新内容
        PaTestData.loginAs(LEADER, "u" + LEADER);
        IdpFillVO.MergeView view = fillService.mergeView(planId);
        assertTrue(view.getSelfItems().stream().anyMatch(i -> "待合并下就地改".equals(i.getContent())));
    }

    @Test
    @DisplayName("就地保存：没提交过的人先去填写（40902）；状态 3 执行中不可改")
    void saveDraftItemGated() {
        // ① 没提交过
        advanceToBothFilling();
        PaTestData.loginAs(SELF, "zhangbc");
        IdpFillDTO.DraftCacheRequest save = new IdpFillDTO.DraftCacheRequest();
        save.setItemId(paItemId);
        save.setItems(List.of());
        BusinessException e1 = assertThrows(BusinessException.class,
                () -> fillService.saveDraftItem(planId, save));
        assertEquals(40902, e1.getCode());

        // ② 合并生效（状态 3）后不可改
        PaTestData.loginAs(SELF, "zhangbc");
        fillService.submitDraft(planId, selfDraftReq());
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitDraft(planId, leaderDraftReq());
        fillService.merge(planId, mergeReq());
        PaTestData.loginAs(SELF, "zhangbc");
        BusinessException e2 = assertThrows(BusinessException.class,
                () -> fillService.saveDraftItem(planId, save));
        assertEquals(40902, e2.getCode());
    }

    // ================================================================ 驳回（R9）

    @Test
    @DisplayName("驳回：待合并 → 双方填写中，双方收提醒，快照保留供重填")
    void rejectReturnsToFilling() {
        advanceToMerging();
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.reject(planId, rejectReq("质量不达标，请补充衡量标准"));

        assertEquals(1, statusOf(planId));
        assertEquals(2, count("SELECT COUNT(*) FROM uf_idp_draft WHERE plan_id = " + planId),
                "驳回保留原草稿，双方在原稿基础上重填");
        assertEquals(1, count("SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = " + planId
                + " AND action = '驳回'"));
        assertEquals(2, count("SELECT COUNT(*) FROM uf_push_msg WHERE receiver_id = " + SELF
                + " AND title = 'IDP 计划进展'"),
                "第一部分完成 1 条 + 驳回提醒 1 条");
    }

    @Test
    @DisplayName("驳回：仅限上级；本人驳回 40903")
    void rejectRequiresLeader() {
        advanceToMerging();
        PaTestData.loginAs(SELF, "zhangbc");
        BusinessException e = assertThrows(BusinessException.class,
                () -> fillService.reject(planId, rejectReq("我要驳自己的回")));
        assertEquals(40903, e.getCode());
    }

    @Test
    @DisplayName("驳回回双方填写中：原快照保留，本人重新提交照常覆盖（R9 流转不受就地保存影响）")
    void rejectRoundFlowStillWorks() {
        advanceToBothFilling();
        PaTestData.loginAs(SELF, "zhangbc");
        fillService.submitDraft(planId, selfDraftReq());
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitDraft(planId, leaderDraftReq());
        // 驳回 → 新一轮
        fillService.reject(planId, rejectReq("重写"));
        assertEquals(1, statusOf(planId));
        PaTestData.loginAs(SELF, "zhangbc");
        // 原快照保留供重填（R9 口径不变）
        assertEquals(1, count("SELECT COUNT(*) FROM uf_idp_draft WHERE plan_id = " + planId
                + " AND author_role = 1"));
        fillService.submitDraft(planId, selfDraftReq());
        assertEquals(1, count("SELECT COUNT(*) FROM uf_idp_draft WHERE plan_id = " + planId
                + " AND author_role = 1"), "重复提交覆盖更新，不新增行");
    }

    // ================================================================ 接口 7：合并页

    @Test
    @DisplayName("合并页：仅上级 + 仅待合并；返回双方草稿对比")
    void mergeViewGated() {
        advanceToMerging();

        // 本人不行
        PaTestData.loginAs(SELF, "zhangbc");
        BusinessException e = assertThrows(BusinessException.class, () -> fillService.mergeView(planId));
        assertEquals(40903, e.getCode());

        // 状态不对不行
        PaTestData.loginAs(LEADER, "u" + LEADER);
        // 先驳回拉回 1
        fillService.reject(planId, rejectReq("再改改"));
        BusinessException e2 = assertThrows(BusinessException.class, () -> fillService.mergeView(planId));
        assertEquals(40902, e2.getCode());

        // 回到 2 后正常
        PaTestData.loginAs(SELF, "zhangbc");
        fillService.submitDraft(planId, selfDraftReq());
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitDraft(planId, leaderDraftReq());
        IdpFillVO.MergeView view = fillService.mergeView(planId);
        assertEquals(2, view.getSelfItems().size() + view.getLeaderItems().size());
        assertNotNull(view.getSelfSubmitTime());
        assertNotNull(view.getLeaderSubmitTime());
        // 页头基础信息（2026-12-16 体验补）：姓名现查、部门/岗位快照、周期原样
        assertNotNull(view.getPlanName());
        assertEquals("张被测", view.getResourceName());
        assertEquals("李上级", view.getLeaderName());
        assertNotNull(view.getDepartmentName());
        assertNotNull(view.getPeriodStart());
    }

    // ================================================================ 接口 8：合并

    @Test
    @DisplayName("合并：2→3，明细全量落库 + 区间①批次复制 + merged_time + 通知本人")
    void mergeGeneratesDetailsAndTasks() {
        advanceToMerging();
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.merge(planId, mergeReq());

        assertEquals(3, statusOf(planId));
        assertEquals(2, count("SELECT COUNT(*) FROM uf_idp_detail WHERE plan_id = " + planId));
        Long firstPeriodId = jdbc.queryForObject(
                "SELECT MIN(id) FROM uf_idp_review_period WHERE plan_id = ?", Long.class, planId);
        assertEquals(2, count("SELECT COUNT(*) FROM uf_idp_task WHERE plan_id = " + planId
                + " AND period_id = " + firstPeriodId));
        // 批次快照 = 明细内容
        Map<String, Object> task = jdbc.queryForMap(
                "SELECT item_name, category, owner_ids, plan_due_date, status FROM uf_idp_task"
                        + " WHERE plan_id = ? AND sort = 1", planId);
        assertEquals("沟通能力", task.get("item_name"));
        assertEquals("[" + OWNER_A + ",]", task.get("owner_ids"));
        assertEquals(LocalDate.of(2026, 6, 30), ((java.sql.Date) task.get("plan_due_date")).toLocalDate());
        // merged_time 落库
        assertNotNull(jdbc.queryForObject(
                "SELECT merged_time FROM uf_idp_plan WHERE id = ?", java.sql.Timestamp.class, planId));
        // 通知本人：第一部分完成 1 条 + 合并生效 1 条
        assertEquals(2, count("SELECT COUNT(*) FROM uf_push_msg WHERE receiver_id = " + SELF
                + " AND title = 'IDP 计划进展'"));
    }

    @Test
    @DisplayName("合并：责任人格式校验（至少 1 人）")
    void mergeValidatesOwners() {
        advanceToMerging();
        PaTestData.loginAs(LEADER, "u" + LEADER);
        IdpFillDTO.MergeRequest req = mergeReq();
        req.getItems().get(0).setOwnerIds(List.of());
        BusinessException e = assertThrows(BusinessException.class, () -> fillService.merge(planId, req));
        assertEquals(400, e.getCode());
        assertTrue(e.getMessage().contains("责任人"));
        assertEquals(0, count("SELECT COUNT(*) FROM uf_idp_detail WHERE plan_id = " + planId),
                "校验失败不留半个明细行");
    }

    @Test
    @DisplayName("合并：仅限上级（本人/HR 都 40903）；上级在状态 1 时合并 40902")
    void mergeGates() {
        advanceToBothFilling();
        // 本人不是上级 → 40903
        PaTestData.loginAs(SELF, "zhangbc");
        BusinessException e = assertThrows(BusinessException.class,
                () -> fillService.merge(planId, mergeReq()));
        assertEquals(40903, e.getCode());

        // HR 也不是上级 → 40903
        PaTestData.loginAs(HR, "hr-admin");
        BusinessException e2 = assertThrows(BusinessException.class,
                () -> fillService.merge(planId, mergeReq()));
        assertEquals(40903, e2.getCode());

        // 上级本人，但状态还是 1（未到待合并）→ 40902
        PaTestData.loginAs(LEADER, "u" + LEADER);
        BusinessException e3 = assertThrows(BusinessException.class,
                () -> fillService.merge(planId, mergeReq()));
        assertEquals(40902, e3.getCode());
    }

    @Test
    @DisplayName("合并后明细在详情可见；详情批次任务统计挂区间行")
    void detailShowsMergedData() {
        advanceToMerging();
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.merge(planId, mergeReq());

        PaTestData.loginAs(SELF, "zhangbc");
        IdpPlanVO.Detail d = planService.detail(planId);
        assertEquals(2, d.getDetails().size());
        assertEquals(1, d.getDetails().get(0).getOwners().size());
        assertNotNull(d.getPeriods().get(0).getTaskTotal());
        assertEquals(2, d.getPeriods().get(0).getTaskTotal());
        assertEquals(0, d.getPeriods().get(0).getTaskDone());
    }

    // ================================================================ 夹具

    private static final long OWNER_A = PaTestData.RATER_A;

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

    private IdpFillDTO.Part1Request part1Req() {
        IdpFillDTO.Part1Request req = new IdpFillDTO.Part1Request();
        req.setGoals(List.of("上半年完成核心模块独立交付", "客户满意度不低于 4 分"));
        IdpFillDTO.Part1Item item = new IdpFillDTO.Part1Item();
        item.setItemId(paItemId);
        item.setCurrentLevelName("待提升");
        item.setTargetLevelName("优秀");
        req.setItems(List.of(item));
        return req;
    }

    /** 种能力项：走 PaTestData 岗位夹具（岗位+类别+能力项），返回真实 itemId */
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

    /** 把培养对象（TARGET）的泛微岗位指向「人事专员」，使 loadCandidateNames 能按名字对齐候选（Q-1 口径） */
    private void wireTargetPost() {
        jdbc.update("MERGE INTO HrmJobTitles (id, jobtitlemark) KEY(id) VALUES (?, ?)",
                900L, "人事专员");
        jdbc.update("UPDATE HrmResource SET jobtitle = 900 WHERE id = ?", PaTestData.TARGET);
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
        item.setOwnerIds(List.of(OWNER_A));
        return item;
    }

    private IdpFillDTO.RejectRequest rejectReq(String reason) {
        IdpFillDTO.RejectRequest req = new IdpFillDTO.RejectRequest();
        req.setReason(reason);
        return req;
    }

    private IdpFillDTO.MergeRequest mergeReq() {
        IdpFillDTO.MergeRequest req = new IdpFillDTO.MergeRequest();
        IdpFillDTO.MergeItem a = mergeItem("沟通能力", 1, "综合双方：每日一讲 + 每周复盘会");
        IdpFillDTO.MergeItem b = mergeItem("协作能力", 2, "加入跨部门项目");
        b.setItemId(0L);
        req.setItems(List.of(a, b));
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
        item.setOwnerIds(List.of(OWNER_A));
        return item;
    }

    /** 状态 0→1：上级提交第一部分（能力项在 setUp 已种） */
    private void advanceToBothFilling() {
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitPart1(planId, part1Req());
    }

    /** 状态 1→2：双方各提交一份草稿 */
    private void advanceToMerging() {
        advanceToBothFilling();
        PaTestData.loginAs(SELF, "zhangbc");
        fillService.submitDraft(planId, selfDraftReq());
        PaTestData.loginAs(LEADER, "u" + LEADER);
        fillService.submitDraft(planId, leaderDraftReq());
    }

    private int statusOf(Long planId) {
        return jdbc.queryForObject("SELECT status FROM uf_idp_plan WHERE id = ?", Integer.class, planId);
    }

    private int count(String sql) {
        Integer c = jdbc.queryForObject(sql, Integer.class);
        return c == null ? 0 : c;
    }
}
