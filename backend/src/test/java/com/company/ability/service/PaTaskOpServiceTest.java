package com.company.ability.service;

import com.company.ability.context.DimensionContext;
import com.company.ability.dto.PaTaskOpDTO;
import com.company.ability.dto.PaFillDTO;
import com.company.ability.dto.PaTaskDTO;
import com.company.ability.exception.BusinessException;
import com.company.ability.support.PaTestData;
import com.company.ability.vo.PaFillPageVO;
import com.company.ability.vo.PaTaskVO;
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
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 任务运营测试（方案 17 §7.2）：撤回 / 催办 / 重算 / 删除 / 列表 / 我的评价。
 *
 * <p>撤回是这里最危险的动作 —— 它删评级、清分数、作废链接。用例要同时锁住两件事：
 * <b>回退得干净</b>（没有残留评级或分数），以及<b>不该撤的时候撤不掉</b>
 * （已完成要 force、年度已关闭不许撤、撤回后不许重算）。</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@DisplayName("测评任务运营测试")
class PaTaskOpServiceTest {

    @Autowired
    private PaTaskOpService opService;
    @Autowired
    private PaFillService fillService;
    @Autowired
    private PaTaskService taskService;
    @Autowired
    private PaPostService postService;
    @Autowired
    private PaModelService modelService;
    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DimensionIntegrationService integrationService;

    private PaTestData data;
    private long periodId;
    private long postId;
    private long itemLeaderOnly;
    private long item360Too;

    private long taskId;
    private long sheetId;
    private String selfToken;
    private String leaderToken;
    private String raterToken;

    @BeforeEach
    void setUp() {
        data = new PaTestData(jdbc, integrationService);
        data.reset();
        periodId = data.seedPeriod(postService, 0);
        data.seedPeople();
        postId = data.seedPost(postService, modelService, "人事专员");
        long cat = data.category(modelService, postId, "通用能力");
        itemLeaderOnly = data.item(modelService, postId, cat, "沟通能力", "50", 1, 0);
        item360Too = data.item(modelService, postId, cat, "协作能力", "50", 1, 1);
        data.bands(modelService, postId);
        DimensionContext.set(PaTestData.DIM);
        // 运营操作只要求「已登录」；维度/管理员身份由 DimensionContextFilter 在接口层把关
        PaTestData.login(PaTestData.TARGET);

        PaTaskVO.CreateResult created = taskService.create(createReq(PaTestData.TARGET, PaTestData.RATER_A));
        taskId = created.getTaskId();
        sheetId = created.getSheetId();
        for (PaTaskVO.RaterLink link : created.getRaters()) {
            switch (link.getRaterType()) {
                case "SELF" -> selfToken = link.getAccessToken();
                case "LEADER" -> leaderToken = link.getAccessToken();
                default -> raterToken = link.getAccessToken();
            }
        }
    }

    @AfterEach
    void tearDown() {
        DimensionContext.clear();
        PaTestData.logout();
    }

    // ================================================================ 撤回

    @Test
    @DisplayName("撤回：删评级、清分数、作废链接、只通知已提交者")
    void voidRollsEverythingBack() {
        submitAll();
        assertEquals(0, new BigDecimal("5").compareTo(sheetScore()), "撤回前是算过分的任务");
        int noticesBefore = pushCount();

        PaTaskVO.VoidResult r = opService.voidTask(taskId, voidReq("360 名单漏选了人", true));

        assertFalse(r.getAlreadyVoided());
        assertTrue(r.getFullRollback());
        assertEquals(5, r.getVoidedRatingCount().intValue(), "上级 2 + 360 1 + 自评 2");
        assertEquals(3, r.getVoidedRaterCount().intValue(), "三条链接全部作废");
        assertNull(r.getSheetAfter().getTotalScore(), "撤回后页面回到无分数");
        assertNull(r.getSheetAfter().getBandName());
        assertEquals(0, r.getSheetAfter().getStatus().intValue());

        assertEquals(0, count("SELECT COUNT(*) FROM uf_pa_rating WHERE sheet_id = " + sheetId));
        assertEquals(0, count("SELECT COUNT(*) FROM uf_assess_task_rater WHERE task_id = " + taskId
                + " AND status <> 3"), "所有评价人都必须作废");
        assertEquals(4, taskStatus());
        // 页面行得分必须一起清空：只重置页面头会留下「没分数但有明细」的不一致状态
        assertEquals(0, count("SELECT COUNT(*) FROM uf_pa_sheet_item WHERE sheet_id = " + sheetId
                + " AND (item_score IS NOT NULL OR leader_score IS NOT NULL"
                + " OR rater360_score IS NOT NULL OR self_score IS NOT NULL)"));

        assertTrue(r.getNoticeWritten());
        assertEquals(3, r.getNotifiedRaterCount().intValue(), "三条都交过，都要通知");
        assertEquals(3, pushCount() - noticesBefore, "每个已提交者一条撤回通知");
    }

    @Test
    @DisplayName("撤回：幂等，重复撤回归还 alreadyVoided 且不再动数据")
    void voidIsIdempotent() {
        submitAll();
        opService.voidTask(taskId, voidReq("第一次撤回", true));
        int notices = pushCount();

        PaTaskVO.VoidResult r = opService.voidTask(taskId, voidReq("第二次撤回", true));

        assertTrue(r.getAlreadyVoided());
        assertFalse(r.getFullRollback());
        assertEquals(0, r.getNotifiedRaterCount().intValue());
        assertEquals(notices, pushCount(), "不重复发通知");
    }

    @Test
    @DisplayName("撤回：已完成的任务必须传 force，避免误撤已出分的报告")
    void voidDoneTaskNeedsForce() {
        submitAll();

        BusinessException e = assertThrows(BusinessException.class,
                () -> opService.voidTask(taskId, voidReq("误点撤回按钮", false)));
        assertEquals(40206, e.getCode());
        assertEquals(2, taskStatus(), "被拒时什么都不该变");
        assertEquals(0, new BigDecimal("5").compareTo(sheetScore()));

        PaTaskVO.VoidResult r = opService.voidTask(taskId, voidReq("确认撤回重发", true));
        assertTrue(r.getFullRollback());
        assertEquals(4, taskStatus());
    }

    @Test
    @DisplayName("撤回：年度已关闭后不许撤回（数据已冻结）")
    void voidBlockedByClosedPeriod() {
        jdbc.update("UPDATE uf_assess_period SET status = 1 WHERE id = ?", periodId);

        BusinessException e = assertThrows(BusinessException.class,
                () -> opService.voidTask(taskId, voidReq("年度关了还要撤", true)));
        assertEquals(40203, e.getCode());
        assertEquals(0, taskStatus());
        assertEquals(0, count("SELECT COUNT(*) FROM uf_push_msg WHERE title LIKE '%作废%'"));
    }

    @Test
    @DisplayName("撤回：已取消的任务拒绝撤回，提示直接删除")
    void voidRejectsCancelledTask() {
        jdbc.update("UPDATE uf_assess_task SET status = 3 WHERE id = ?", taskId);

        BusinessException e = assertThrows(BusinessException.class,
                () -> opService.voidTask(taskId, voidReq("取消的任务撤什么", false)));
        assertEquals(40208, e.getCode());
        assertTrue(e.getMessage().contains("删除"), e.getMessage());
    }

    @Test
    @DisplayName("撤回后重发：复用同一页面，旧链接落地只看到撤回页")
    void reissueAfterVoid() {
        submitAll();
        opService.voidTask(taskId, voidReq("名单要重选", true));

        PaTaskVO.CreateResult r2 = taskService.create(
                createReq(PaTestData.TARGET, PaTestData.RATER_A, PaTestData.RATER_B));

        assertEquals(sheetId, r2.getSheetId(), "同一人同一年度复用同一页");
        assertEquals(1, count("SELECT COUNT(*) FROM uf_pa_sheet"), "不该多出第二份同年报告");
        assertNotEquals(taskId, r2.getTaskId());
        assertEquals(4, r2.getRaters().size(), "自评 + 上级 + 两位 360");
        assertEquals(0, count("SELECT COUNT(*) FROM uf_pa_rating"), "新一轮从零开始");
        assertNull(sheetScore());

        // 旧链接：要给「被撤回了」而不是「链接不属于你」——评价人得知道发生了什么
        PaFillPageVO old = fillService.page(leaderToken);
        assertEquals("VOIDED", old.getStatus());
        assertNull(old.getItems(), "撤回后不返回任何能力项");
    }

    // ================================================================ 单人作废重评

    @Test
    @DisplayName("单人作废：只清这个人的评级与状态，其他已提交者不动")
    void voidRaterLeavesOthersAlone() {
        submitAll();
        int noticesBefore = pushCount();
        long leaderRatingsBefore = count("SELECT COUNT(*) FROM uf_pa_rating WHERE sheet_id = " + sheetId
                + " AND rater_type = 'LEADER'");

        PaTaskVO.TaskDetail d = opService.detail(taskId);
        long rater360RowId = d.getRaters().stream()
                .filter(p -> "RATER360".equals(p.getRaterType()))
                .findFirst().orElseThrow().getRaterId();

        PaTaskVO.RaterVoidResult r = opService.voidRater(taskId, rater360RowId, raterVoidReq("360 评级选错档位"));

        assertEquals(1, r.getVoidedRatingCount().intValue(), "360 只评了 1 项");
        assertEquals(4, count("SELECT COUNT(*) FROM uf_pa_rating WHERE sheet_id = " + sheetId),
                "上级 2 条 + 自评 2 条 = 4 条全部保留，删掉的只有 360 那 1 条");
        assertEquals(leaderRatingsBefore,
                count("SELECT COUNT(*) FROM uf_pa_rating WHERE sheet_id = " + sheetId
                        + " AND rater_type = 'LEADER'"), "上级评级一条不动");
        assertEquals(0, count("SELECT COUNT(*) FROM uf_assess_task_rater WHERE id = " + rater360RowId
                + " AND status = 1"), "该行必须回到待评");
        assertEquals(2, count("SELECT COUNT(*) FROM uf_assess_task_rater WHERE task_id = " + taskId
                + " AND status = 1"), "其他两人（自评 + 上级）仍已提交");
        assertEquals(0, taskStatus(), "已完成任务退回进行中");
        assertNull(sheetScore(), "总得分清空");
        assertEquals(0, count("SELECT COUNT(*) FROM uf_pa_sheet_item WHERE sheet_id = " + sheetId
                + " AND item_score IS NOT NULL"), "明细行得分一并清空");

        assertTrue(r.getNoticeWritten());
        assertEquals(1, pushCount() - noticesBefore, "通知只发给被作废的人");
    }

    @Test
    @DisplayName("单人作废：旧链接失效、新链接可正常填写")
    void voidRaterRegeneratesToken() {
        submitOthersOnly();
        PaTaskVO.TaskDetail d = opService.detail(taskId);
        long rater360RowId = d.getRaters().stream()
                .filter(p -> "RATER360".equals(p.getRaterType()))
                .findFirst().orElseThrow().getRaterId();

        opService.voidRater(taskId, rater360RowId, raterVoidReq("评级有误需要重评"));

        String newToken = jdbc.queryForObject(
                "SELECT access_token FROM uf_assess_task_rater WHERE id = ?", String.class, rater360RowId);
        assertNotEquals(raterToken, newToken, "必须换新 token");

        // 旧 token 已被新 token 覆盖（行还在、token 换了），落在「链接无效」——
        // 与任务级撤回不同：那条是行还在、status=3，能看到撤回提示页
        BusinessException oldTok = assertThrows(BusinessException.class,
                () -> fillService.page(raterToken));
        assertEquals(40401, oldTok.getCode());
        PaFillPageVO fresh = fillService.page(newToken);
        assertEquals("FILLING", fresh.getStatus(), "新链接应可填写");
        PaTestData.login(PaTestData.RATER_A);
        fillService.submit(newToken, submitOne(item360Too, "优秀", "重评意见"));
        assertEquals(1, count("SELECT COUNT(*) FROM uf_pa_rating WHERE sheet_id = " + sheetId
                + " AND rater_resource_id = " + PaTestData.RATER_A + " AND rater_type = 'RATER360'"),
                "新链接提交成功");
    }

    @Test
    @DisplayName("单人作废后重交：全员齐备自动重算出分，任务回到已完成")
    void voidRaterThenResubmitRecalculates() {
        submitAll();
        PaTaskVO.TaskDetail d = opService.detail(taskId);
        long rater360RowId = d.getRaters().stream()
                .filter(p -> "RATER360".equals(p.getRaterType()))
                .findFirst().orElseThrow().getRaterId();

        opService.voidRater(taskId, rater360RowId, raterVoidReq("360 意见不客观"));
        assertEquals(0, taskStatus(), "退回进行中");

        String newToken = jdbc.queryForObject(
                "SELECT access_token FROM uf_assess_task_rater WHERE id = ?", String.class, rater360RowId);
        PaTestData.login(PaTestData.RATER_A);
        PaTaskVO.SubmitResult sub = fillService.submit(newToken, submitOne(item360Too, "待提升", "重评意见"));

        assertTrue(sub.getCalculated(), "全员齐备应自动算分");
        assertEquals(2, taskStatus(), "自动收口回已完成");
        assertNotNull(sheetScore());
        String comment = jdbc.queryForObject(
                "SELECT comment_text FROM uf_pa_sheet WHERE id = ?", String.class, sheetId);
        assertTrue(comment != null && comment.contains("重评意见"), "评语快照按重评后的内容重新合并");
        assertFalse(comment.contains("360 意见"), "被作废的旧评语不留在合并快照里");
    }

    @Test
    @DisplayName("单人作废：待评状态拒绝、任务已撤回拒绝")
    void voidRaterRejectsInvalidStates() {
        PaTaskVO.TaskDetail d = opService.detail(taskId);
        long rater360RowId = d.getRaters().stream()
                .filter(p -> "RATER360".equals(p.getRaterType()))
                .findFirst().orElseThrow().getRaterId();

        BusinessException e = assertThrows(BusinessException.class,
                () -> opService.voidRater(taskId, rater360RowId, raterVoidReq("还没提交作废什么")));
        assertEquals(40208, e.getCode());
        assertTrue(e.getMessage().contains("尚未提交"), e.getMessage());

        opService.voidTask(taskId, voidReq("整单撤回后再试", true));
        BusinessException e2 = assertThrows(BusinessException.class,
                () -> opService.voidRater(taskId, rater360RowId, raterVoidReq("已撤回任务上作废")));
        assertEquals(40208, e2.getCode());
        assertTrue(e2.getMessage().contains("已撤回"), e2.getMessage());
    }

    @Test
    @DisplayName("单人作废：报告已封存拒绝（先解除封存）")
    void voidRaterRejectsSealed() {
        submitAll();
        jdbc.update("UPDATE uf_pa_sheet SET seal_status = 1 WHERE id = ?", sheetId);
        PaTaskVO.TaskDetail d = opService.detail(taskId);
        long rater360RowId = d.getRaters().stream()
                .filter(p -> "RATER360".equals(p.getRaterType()))
                .findFirst().orElseThrow().getRaterId();

        BusinessException e = assertThrows(BusinessException.class,
                () -> opService.voidRater(taskId, rater360RowId, raterVoidReq("封存状态还想作废")));
        assertEquals(40209, e.getCode());
        assertTrue(e.getMessage().contains("封存"), e.getMessage());
        assertEquals(2, taskStatus(), "被拒时任务状态不动");
        assertEquals(1, count("SELECT COUNT(*) FROM uf_pa_rating WHERE sheet_id = " + sheetId
                + " AND rater_type = 'RATER360'"), "被拒时评级不动");
    }

    @Test
    @DisplayName("删除：报告已封存拒绝（先解除封存）")
    void deleteRaterRejectsSealed() {
        submitAll();
        jdbc.update("UPDATE uf_pa_sheet SET seal_status = 1 WHERE id = ?", sheetId);
        long rater360RowId = rater360RowId();

        BusinessException e = assertThrows(BusinessException.class,
                () -> opService.deleteRater(taskId, rater360RowId));
        assertEquals(40209, e.getCode());
        assertTrue(e.getMessage().contains("封存"), e.getMessage());
        assertEquals(2, taskStatus(), "被拒时任务状态不动");
        assertEquals(1, count("SELECT COUNT(*) FROM uf_pa_rating WHERE sheet_id = " + sheetId
                + " AND rater_type = 'RATER360'"), "被拒时评级不动");
        assertEquals(1, count("SELECT COUNT(*) FROM uf_assess_task_rater WHERE id = " + rater360RowId),
                "被拒时评价人行不动");
    }

    @Test
    @DisplayName("删除：已作废的评价人不再删一遍；任务已撤回拒绝")
    void deleteRaterRejectsInvalidStates() {
        // 已作废行：撤回后所有评价人 status=3，页面已提示撤回，行也该留给整单回溯
        opService.voidTask(taskId, voidReq("整单撤回", true));
        PaTaskVO.TaskDetail d = opService.detail(taskId);
        long someRowId = d.getRaters().stream().findFirst().orElseThrow().getRaterId();
        BusinessException e = assertThrows(BusinessException.class,
                () -> opService.deleteRater(taskId, someRowId));
        assertEquals(40208, e.getCode());
        assertTrue(e.getMessage().contains("已撤回"), e.getMessage());
        assertEquals(1, count("SELECT COUNT(*) FROM uf_assess_task_rater WHERE id = " + someRowId),
                "已作废行不被删除");
    }

    @Test
    @DisplayName("删除：自评与直接上级是固定角色，拒绝删除（只有 360 可删）")
    void deleteRaterRejectsSelfAndLeader() {
        PaTaskVO.TaskDetail d = opService.detail(taskId);
        long selfRowId = d.getRaters().stream()
                .filter(p -> "SELF".equals(p.getRaterType())).findFirst().orElseThrow().getRaterId();
        long leaderRowId = d.getRaters().stream()
                .filter(p -> "LEADER".equals(p.getRaterType())).findFirst().orElseThrow().getRaterId();

        BusinessException eSelf = assertThrows(BusinessException.class,
                () -> opService.deleteRater(taskId, selfRowId));
        assertEquals(40207, eSelf.getCode());
        assertTrue(eSelf.getMessage().contains("固定角色"), eSelf.getMessage());
        BusinessException eLeader = assertThrows(BusinessException.class,
                () -> opService.deleteRater(taskId, leaderRowId));
        assertEquals(40207, eLeader.getCode());

        assertEquals(3, count("SELECT COUNT(*) FROM uf_assess_task_rater WHERE task_id = " + taskId),
                "三条评价人都还在");
        assertEquals(0, taskStatus(), "任务状态不动");
    }

    // ================================================================ 补加 360 测评人

    /** 该岗位唯一的 360 能力项 id */
    private long item360Id() {
        return item360Too;
    }

    @Test
    @DisplayName("补加：按项指派建行、人数快照加一、邀请消息写入")
    void addRaterCreatesRowAndInvites() {
        int noticesBefore = pushCount();
        PaTaskOpDTO.RaterAddRequest req = new PaTaskOpDTO.RaterAddRequest();
        req.setResourceId(PaTestData.RATER_B);
        req.setItemIds(List.of(item360Id()));

        PaTaskVO.RaterAddResult r = opService.addRater(taskId, req);

        assertEquals(1, r.getItemCount().intValue(), "只指派了 1 项");
        assertTrue(r.getRaterId() > 0);
        assertNotNull(r.getAccessToken());
        assertTrue(r.getPath().endsWith(r.getAccessToken()));
        assertEquals(1, count("SELECT COUNT(*) FROM uf_assess_task_rater WHERE task_id = " + taskId
                + " AND rater_resource_id = " + PaTestData.RATER_B + " AND rater_type = 'RATER360'"),
                "新评价人行已建立");
        assertEquals(1, count("SELECT COUNT(*) FROM uf_assess_task_rater_item WHERE rater_id = "
                + r.getRaterId() + " AND item_id = " + item360Id()), "按项指派行已落库");
        assertEquals(2, jdbc.queryForObject(
                "SELECT client_count FROM uf_assess_task WHERE id = ?", Integer.class, taskId),
                "360 人数快照从 1（RATER_A）加到 2（+RATER_B）");
        assertEquals(1, pushCount() - noticesBefore, "邀请消息已写入");
        // 新链接可直接打开填写页（填写页按登录身份校验，换 RATER_B 自己的账号）
        PaTestData.login(PaTestData.RATER_B);
        PaFillPageVO page = fillService.page(r.getAccessToken());
        assertEquals("FILLING", page.getStatus());
    }

    @Test
    @DisplayName("补加：被测人本人、重复人员、空项列表、非 360 项均拒绝")
    void addRaterRejectsInvalid() {
        PaTaskOpDTO.RaterAddRequest self = new PaTaskOpDTO.RaterAddRequest();
        self.setResourceId(PaTestData.TARGET);
        self.setItemIds(List.of(item360Id()));
        BusinessException eSelf = assertThrows(BusinessException.class, () -> opService.addRater(taskId, self));
        assertTrue(eSelf.getMessage().contains("本人"), eSelf.getMessage());

        PaTaskOpDTO.RaterAddRequest dup = new PaTaskOpDTO.RaterAddRequest();
        dup.setResourceId(PaTestData.RATER_A);
        dup.setItemIds(List.of(item360Id()));
        BusinessException eDup = assertThrows(BusinessException.class, () -> opService.addRater(taskId, dup));
        assertTrue(eDup.getMessage().contains("重复添加"), eDup.getMessage());

        PaTaskOpDTO.RaterAddRequest noItem = new PaTaskOpDTO.RaterAddRequest();
        noItem.setResourceId(PaTestData.RATER_B);
        noItem.setItemIds(List.of());
        BusinessException eEmpty = assertThrows(BusinessException.class, () -> opService.addRater(taskId, noItem));
        assertTrue(eEmpty.getMessage().contains("至少勾选"), eEmpty.getMessage());

        // 上级专属项不能指派给 360（该岗位的 360 项只有协作能力一项）
        PaTaskOpDTO.RaterAddRequest wrongItem = new PaTaskOpDTO.RaterAddRequest();
        wrongItem.setResourceId(PaTestData.RATER_B);
        wrongItem.setItemIds(List.of(itemLeaderOnly));
        BusinessException eItem = assertThrows(BusinessException.class, () -> opService.addRater(taskId, wrongItem));
        assertTrue(eItem.getMessage().contains("360 能力项"), eItem.getMessage());

        assertEquals(0, count("SELECT COUNT(*) FROM uf_assess_task_rater WHERE task_id = " + taskId
                + " AND rater_resource_id = " + PaTestData.RATER_B), "全部被拒，没建任何行");
    }

    // ================================================================ 发起时「直接上级勾成 360」自动合并（2026-12-29）

    @Test
    @DisplayName("发起：直接上级勾成 360 自动合并 —— 不出第二条链接，结果里带合并说明")
    void createMergesLeaderIntoLeaderLink() {
        // 撤掉 setUp 建的任务，带着「上级 + 360」的名单发起（旧口径：这批人评全部 360 项）
        opService.voidTask(taskId, voidReq("名单重选", false));
        PaTaskVO.CreateResult result = taskService.create(
                createReq(PaTestData.TARGET, PaTestData.RATER_A, PaTestData.LEADER));

        // 上级没有 360 链接，只剩上级评价那一条；360 人数里也不含他
        assertEquals(0, count("SELECT COUNT(*) FROM uf_assess_task_rater WHERE task_id = "
                + result.getTaskId() + " AND rater_resource_id = " + PaTestData.LEADER
                + " AND rater_type = 'RATER360'"), "直接上级不应有第二条（360）链接");
        assertEquals(1, count("SELECT COUNT(*) FROM uf_assess_task_rater WHERE task_id = "
                + result.getTaskId() + " AND rater_resource_id = " + PaTestData.LEADER
                + " AND rater_type = 'LEADER'"), "上级评价链接仍在");
        assertEquals(1, result.getRater360Count(), "360 人数合并后只剩 RATER_A");
        assertTrue(result.getLeaderMergedNotice().contains("李上级"), result.getLeaderMergedNotice());
    }

    @Test
    @DisplayName("发起：本人与直接上级都在 360 名单时，只合并上级、本人照旧报错")
    void createRejectsSelfButMergesLeader() {
        // 顺序保持：自评笔误仍然先挡（40306），上级的那份被静默合并不影响本人校验
        BusinessException e = assertThrows(BusinessException.class,
                () -> taskService.create(createReq(PaTestData.TARGET, PaTestData.TARGET, PaTestData.LEADER)));
        assertEquals(40306, e.getCode());
        assertTrue(e.getMessage().contains("被测人本人不能作为 360 测评人"), e.getMessage());
    }

    @Test
    @DisplayName("补加：已完成任务加人退回进行中；封存拒绝")
    void addRaterOnDoneAndSealed() {
        submitAll();
        assertEquals(2, taskStatus());

        PaTaskOpDTO.RaterAddRequest req = new PaTaskOpDTO.RaterAddRequest();
        req.setResourceId(PaTestData.RATER_B);
        req.setItemIds(List.of(item360Id()));
        opService.addRater(taskId, req);

        assertEquals(0, taskStatus(), "新增了待评人，任务退回进行中");
        assertNull(sheetScore(), "总得分清空，等新评价人提交后重算");
        assertEquals(1, count("SELECT COUNT(*) FROM uf_assess_task_rater WHERE task_id = " + taskId
                + " AND status = 0 AND rater_type = 'RATER360'"), "新人是唯一的待评 360");

        // 封存后不再允许加人
        opService.voidTask(taskId, voidReq("重新整理名单", true));
        PaTaskVO.CreateResult created2 = taskService.create(createReq(PaTestData.TARGET, PaTestData.RATER_A));
        long taskId2 = created2.getTaskId();
        jdbc.update("UPDATE uf_pa_sheet SET seal_status = 1 WHERE id = ?", created2.getSheetId());
        BusinessException e = assertThrows(BusinessException.class, () -> opService.addRater(taskId2, req));
        assertEquals(40209, e.getCode());
    }

    private PaTaskOpDTO.RaterVoidRequest raterVoidReq(String reason) {
        PaTaskOpDTO.RaterVoidRequest req = new PaTaskOpDTO.RaterVoidRequest();
        req.setReason(reason);
        return req;
    }

    // ================================================================ 删除评价人

    private long rater360RowId() {
        PaTaskVO.TaskDetail d = opService.detail(taskId);
        return d.getRaters().stream()
                .filter(p -> "RATER360".equals(p.getRaterType()))
                .findFirst().orElseThrow().getRaterId();
    }

    @Test
    @DisplayName("删除：待评评价人行连按项指派行一起物理删除，其他人不动")
    void deleteRaterRemovesPendingRowCleanly() {
        long rater360RowId = rater360RowId();
        int itemsBefore = count("SELECT COUNT(*) FROM uf_assess_task_rater_item WHERE rater_id = " + rater360RowId);
        assertTrue(itemsBefore > 0, "360 应有按项指派行");
        assertEquals(0, taskStatus(), "进行中任务");
        int pushesBefore = pushCount();

        PaTaskVO.RaterDeleteResult r = opService.deleteRater(taskId, rater360RowId);

        assertEquals(0, r.getDeletedRatingCount().intValue(), "没提交过，无评级可清");
        assertEquals(PaTestData.RATER_A, r.getRaterResourceId().longValue());
        assertEquals(0, count("SELECT COUNT(*) FROM uf_assess_task_rater WHERE id = " + rater360RowId),
                "评价人行必须物理删除");
        assertEquals(0, count("SELECT COUNT(*) FROM uf_assess_task_rater_item WHERE rater_id = " + rater360RowId),
                "按项指派行一并删除");
        assertEquals(2, count("SELECT COUNT(*) FROM uf_assess_task_rater WHERE task_id = " + taskId),
                "只剩自评 + 上级两人");
        assertEquals(0, taskStatus(), "任务仍是进行中（不该多出已完成之类的状态变化）");
        assertEquals(pushesBefore, pushCount(), "静默操作，不发任何通知");
        assertNotNull(r.getSheetAfter());
    }

    @Test
    @DisplayName("删除：已提交者的评级一并清掉，页面按剩余评级立即重算收口")
    void deleteRaterClearsSubmittedRatings() {
        // 全员已交后删 360：分母少一人且再无待评人，结论直接按剩余评级重算 ——
        // 不退回「评价中」空转（他不会再有重新提交来触发收口）
        submitAll();
        long rater360RowId = rater360RowId();

        PaTaskVO.RaterDeleteResult r = opService.deleteRater(taskId, rater360RowId);

        assertEquals(1, r.getDeletedRatingCount().intValue(), "360 只提交过 1 项评级");
        assertEquals(0, count("SELECT COUNT(*) FROM uf_pa_rating WHERE sheet_id = " + sheetId
                + " AND rater_resource_id = " + PaTestData.RATER_A + " AND rater_type = 'RATER360'"),
                "该人的评级必须清掉");
        assertEquals(4, count("SELECT COUNT(*) FROM uf_pa_rating WHERE sheet_id = " + sheetId),
                "上级 2 + 自评 2 = 4 条保留");
        assertEquals(2, r.getTaskStatusBefore().intValue(), "删除前任务已完成");
        assertEquals(2, taskStatus(), "剩余待评人为 0，删除后立即重算收口（仍是已完成）");
        assertNotNull(sheetScore(), "总得分按剩余评级重算");
        assertEquals(0, count("SELECT COUNT(*) FROM uf_pa_sheet_item WHERE sheet_id = " + sheetId
                + " AND item_score IS NULL"), "明细行得分已按剩余评级重填");
    }

    @Test
    @DisplayName("删除后：分母少一人且再无待评人 → 立即重算收口；旧 token 链接无效")
    void deleteRaterThenRemainingRatersFinishTask() {
        // 全员已交 → 已完成 → 删掉 360：行没了，他不会再有「重新提交」来触发 finish，
        // 必须删除动作自己收口，否则任务永远停在评价中
        submitAll();
        long rater360RowId = rater360RowId();
        opService.deleteRater(taskId, rater360RowId);

        assertEquals(2, taskStatus(), "剩余非自评待评人为 0，删除后立即重算收口回已完成");
        assertNotNull(sheetScore(), "总得分按剩余评级重算");

        // 评价人行已物理删除，旧 token 不指向任何行 → 链接无效（不能再用它提交）
        BusinessException oldTok = assertThrows(BusinessException.class,
                () -> fillService.page(raterToken));
        assertEquals(40401, oldTok.getCode());
    }

    // ================================================================ 催办

    @Test
    @DisplayName("催办：只催未提交的人，逐轮递增，已提交者不被记一次催办")
    void remindOnlyPending() {
        PaTestData.login(PaTestData.LEADER);
        fillService.submit(leaderToken, submitBothLive("上级意见"));
        int pushedBefore = pushCount();

        PaTaskVO.RemindResult r = opService.remind(taskId, null);

        assertEquals(2, r.getPendingRaterCount().intValue(), "自评 + 360");
        assertEquals(2, r.getPushedCount().intValue());
        assertEquals(1, r.getRound().intValue());
        assertEquals(2, pushCount() - pushedBefore);

        assertEquals(0, remindCount(leaderToken), "已提交的人不该被记一次催办");
        assertEquals(1, remindCount(selfToken));
        assertEquals(1, remindCount(raterToken));

        assertEquals(2, opService.remind(taskId, null).getRound().intValue(), "第二轮");
    }

    @Test
    @DisplayName("催办：指定人时只催这几个，别的人的催办次数不能涨")
    void remindGivenRaters() {
        PaTaskOpDTO.RemindRequest req = new PaTaskOpDTO.RemindRequest();
        req.setRaterResourceIds(List.of(PaTestData.RATER_A));

        PaTaskVO.RemindResult r = opService.remind(taskId, req);

        assertEquals(1, r.getPendingRaterCount().intValue());
        assertEquals(1, r.getPushedCount().intValue());
        assertEquals(1, remindCount(raterToken));
        assertEquals(0, remindCount(selfToken), "没点名的人不能被记一次催办");
        assertEquals(0, remindCount(leaderToken));
    }

    @Test
    @DisplayName("催办：没有待评人时明确告知「无需催办」")
    void remindWhenNobodyPending() {
        submitAll();
        // 全员已交但任务仍是进行中（历史数据/手工改过状态）：这是「无需催办」唯一的真实成因
        jdbc.update("UPDATE uf_assess_task SET status = 0 WHERE id = ?", taskId);
        int pushedBefore = pushCount();

        PaTaskVO.RemindResult r = opService.remind(taskId, null);

        assertEquals(0, r.getPushedCount().intValue());
        assertTrue(r.getMessage().contains("无需催办"), r.getMessage());
        assertEquals(pushedBefore, pushCount(), "不发任何消息");
    }

    @Test
    @DisplayName("催办：已完成任务催的是自评补交；撤回/取消后的任务不能催")
    void remindAfterDoneAndRejectsVoided() {
        // 上级 + 360 交齐收口，只剩自评未交（口径 #13：自评不阻断出分）
        submitOthersOnly();
        assertEquals(2, taskStatus());

        int pushedBefore = pushCount();
        PaTaskVO.RemindResult r = opService.remind(taskId, null);

        assertEquals(1, r.getPendingRaterCount().intValue(), "已完成任务里待评的只剩自评");
        assertEquals(1, r.getPushedCount().intValue());
        assertTrue(r.getMessage().contains("自评"), r.getMessage());
        assertEquals(1, remindCount(selfToken));
        assertEquals(pushedBefore + 1, pushCount());

        // 撤回 / 取消不能催（已完成任务撤回需 force）
        PaTaskOpDTO.VoidRequest v = voidReq("测试撤回", true);
        opService.voidTask(taskId, v);
        BusinessException e = assertThrows(BusinessException.class, () -> opService.remind(taskId, null));
        assertEquals(40208, e.getCode());
        assertTrue(e.getMessage().contains("进行中"), e.getMessage());
    }

    // ================================================================ 重算

    @Test
    @DisplayName("重算：全员齐备时按当前评级重算，不动任务状态")
    void retryRecalculates() {
        submitAll();

        PaTaskVO.RetryResult r = opService.retry(taskId);

        assertEquals(taskId, r.getTaskId());
        assertEquals(2, r.getTaskStatus().intValue());
        assertEquals(0, new BigDecimal("5").compareTo(r.getTotalScore()), "两项都是 5 分");
        assertEquals("优秀", r.getBandName());
    }

    @Test
    @DisplayName("重算：有人未提交时拒绝（未提交前算出来的分数没有意义）")
    void retryRejectsIncomplete() {
        BusinessException e = assertThrows(BusinessException.class, () -> opService.retry(taskId));
        assertEquals(40208, e.getCode());
        assertTrue(e.getMessage().contains("未提交"), e.getMessage());
        assertNull(sheetScore());
    }

    @Test
    @DisplayName("重算：自评未交不阻断（口径 #13，与自动算分同一口径）")
    void retryIgnoresPendingSelf() {
        submitOthersOnly();

        assertEquals(2, taskStatus(), "非自评齐备就该自动收口");
        PaTaskVO.RetryResult r = opService.retry(taskId);
        assertNotNull(r.getTotalScore());
        assertEquals(1, count("SELECT COUNT(*) FROM uf_assess_task_rater WHERE task_id = " + taskId
                + " AND rater_type = 'SELF' AND status = 0"), "自评仍待交，但不影响出分");
    }

    @Test
    @DisplayName("重算：已撤回的任务拒绝重算（评级已删，重算只会把页面写空）")
    void retryRejectsVoided() {
        submitAll();
        opService.voidTask(taskId, voidReq("撤回后不该重算", true));

        BusinessException e = assertThrows(BusinessException.class, () -> opService.retry(taskId));
        assertEquals(40208, e.getCode());
        assertTrue(e.getMessage().contains("已撤回"), e.getMessage());
        assertNull(sheetScore(), "被拒时页面不该被写成空分数");
    }

    // ================================================================ 删除

    @Test
    @DisplayName("删除：无其它任务引用时，任务、评价人与测评报告页一并删除")
    void deleteCascadesSheetWhenUnreferenced() {
        submitAll();
        opService.voidTask(taskId, voidReq("删掉这条任务", true));

        PaTaskVO.DeleteResult r = opService.delete(taskId);

        assertEquals(3, r.getDeletedRaterCount().intValue());
        assertFalse(r.getSheetKept(), "没有其它任务引用，测评页应随任务删除");
        assertEquals(sheetId, r.getSheetId());
        assertEquals(0, count("SELECT COUNT(*) FROM uf_assess_task WHERE id = " + taskId));
        assertEquals(0, count("SELECT COUNT(*) FROM uf_pa_sheet WHERE id = " + sheetId));
        assertEquals(0, count("SELECT COUNT(*) FROM uf_pa_sheet_item WHERE sheet_id = " + sheetId));
        assertEquals(0, count("SELECT COUNT(*) FROM uf_pa_rating WHERE sheet_id = " + sheetId));
    }

    @Test
    @DisplayName("删除：测评页仍被其它任务引用时保留（人+年页面是共享的）")
    void deleteKeepsSheetWhenReferencedByOtherTask() {
        submitAll();
        // 同一人同一年度复用同一页（见「重新发起」用例），这条任务还引用着 sheetId
        long otherTaskId = createTaskFor(PaTestData.TARGET);
        assertEquals(sheetId, jdbc.queryForObject(
                "SELECT sheet_id FROM uf_assess_task WHERE id = ?", Long.class, otherTaskId));

        opService.voidTask(taskId, voidReq("撤回后删除", true));
        PaTaskVO.DeleteResult r = opService.delete(taskId);

        assertTrue(r.getSheetKept(), "另一条任务还在引用，页面必须保留");
        assertEquals(1, count("SELECT COUNT(*) FROM uf_pa_sheet WHERE id = " + sheetId));

        // 第二条任务也撤回删除后，页面才随最后一条任务一起清掉
        opService.voidTask(otherTaskId, voidReq("第二条也删", true));
        PaTaskVO.DeleteResult r2 = opService.delete(otherTaskId);
        assertFalse(r2.getSheetKept(), "最后一条任务删除后，页面无人引用，应一并删除");
        assertEquals(0, count("SELECT COUNT(*) FROM uf_pa_sheet WHERE id = " + sheetId));
    }

    @Test
    @DisplayName("删除：进行中的任务不能删，必须先撤回")
    void deleteRejectsRunning() {
        BusinessException e = assertThrows(BusinessException.class, () -> opService.delete(taskId));
        assertEquals(40208, e.getCode());
        assertTrue(e.getMessage().contains("已撤回"), e.getMessage());
        assertEquals(1, count("SELECT COUNT(*) FROM uf_assess_task WHERE id = " + taskId));
    }

    // ================================================================ 列表 / 详情

    @Test
    @DisplayName("列表：默认隐藏已撤回任务，带上面包屑字段（岗位/得分/等级说明）")
    void listHidesVoidedByDefault() {
        submitAll();
        // 第二个任务必须换人：同一人同一年度共用一个页面，重新装配会把这页分数清掉
        long otherTaskId = createTaskFor(PaTestData.RATER_A, PaTestData.RATER_B);
        opService.voidTask(otherTaskId, voidReq("删掉第二条", true));

        PaTaskOpDTO.TaskQuery q = new PaTaskOpDTO.TaskQuery();
        Map<String, Object> page = opService.list(q);

        assertEquals(1, page.get("total"));
        PaTaskVO.TaskItem item = firstItem(page);
        assertEquals(taskId, item.getTaskId());
        assertEquals("张被测", item.getTargetName());
        assertEquals("人力资源部", item.getDeptName());
        assertEquals("人事专员", item.getPostName());
        assertEquals(2, item.getItemCount().intValue());
        assertEquals(1, item.getRater360Count().intValue());
        assertEquals("已完成", item.getStatusName());
        assertEquals(0, new BigDecimal("5").compareTo(item.getTotalScore()));
        assertEquals("优秀", item.getBandName());
        assertFalse(item.getSelfPending());
        assertEquals(3, item.getRaterTotal().intValue());
        assertEquals(3, item.getSubmittedCount().intValue());
    }

    @Test
    @DisplayName("列表：自评未交时标出「自评未交」（不阻断出分但要让 HR 看见）")
    void listMarksSelfPending() {
        submitOthersOnly();

        PaTaskOpDTO.TaskQuery q = new PaTaskOpDTO.TaskQuery();
        q.setStatus(2);
        PaTaskVO.TaskItem item = firstItem(opService.list(q));

        assertTrue(item.getSelfPending(), "自评没交，列表要标出来");
        assertEquals(2, item.getSubmittedCount().intValue());
        assertEquals(3, item.getRaterTotal().intValue());
    }

    @Test
    @DisplayName("列表：按状态筛「已撤回」时能看到撤回原因")
    void listVoidedWithReason() {
        submitAll();
        opService.voidTask(taskId, voidReq("名单选错了需要重发", true));

        PaTaskOpDTO.TaskQuery q = new PaTaskOpDTO.TaskQuery();
        q.setStatus(4);
        PaTaskVO.TaskItem item = firstItem(opService.list(q));

        assertEquals("已撤回", item.getStatusName());
        assertEquals("名单选错了需要重发", item.getVoidReason());
    }

    @Test
    @DisplayName("列表：关键字按被测人姓名过滤，查无此人返回空页")
    void listFiltersByKeyword() {
        submitAll();

        PaTaskOpDTO.TaskQuery hit = new PaTaskOpDTO.TaskQuery();
        hit.setKeyword("张被");
        assertEquals(1, hitResult(hit));

        PaTaskOpDTO.TaskQuery miss = new PaTaskOpDTO.TaskQuery();
        miss.setKeyword("查无此人");
        assertEquals(0, hitResult(miss));
    }

    /**
     * 列表默认排序（2026-12-29）：这页是盯进度催办的，进行中的任务排前面，
     * 已完成的沉底；同状态组内按发起倒序（新发的在前）。
     */
    @Test
    @DisplayName("列表排序：进行中在前、已完成沉底，组内按发起倒序")
    void listOrdersRunningFirstDoneLast() {
        submitAll(); // 第一条任务：已完成
        long runningTaskId = createTaskFor(PaTestData.RATER_A, PaTestData.RATER_B); // 第二条：不提交，进行中

        PaTaskOpDTO.TaskQuery q = new PaTaskOpDTO.TaskQuery();
        @SuppressWarnings("unchecked")
        List<PaTaskVO.TaskItem> items = (List<PaTaskVO.TaskItem>) opService.list(q).get("items");

        assertEquals(2, items.size());
        assertEquals(runningTaskId, items.get(0).getTaskId(), "进行中的要排最前——这是催办时最先要看的");
        assertEquals(taskId, items.get(1).getTaskId(), "已完成的沉底");
        assertEquals(0, items.get(0).getStatus());
        assertEquals(2, items.get(1).getStatus());
    }

    /** 全部进行中时，新发的在前（发起倒序） */
    @Test
    @DisplayName("列表排序：同为进行中时按发起倒序，新发的在前")
    void listOrdersNewestFirstWithinSameStatus() {
        long newerTaskId = createTaskFor(PaTestData.RATER_A, PaTestData.RATER_B); // 都不提交，都进行中

        PaTaskOpDTO.TaskQuery q = new PaTaskOpDTO.TaskQuery();
        @SuppressWarnings("unchecked")
        List<PaTaskVO.TaskItem> items = (List<PaTaskVO.TaskItem>) opService.list(q).get("items");

        assertEquals(2, items.size());
        assertEquals(newerTaskId, items.get(0).getTaskId());
        assertEquals(taskId, items.get(1).getTaskId());
    }

    /**
     * 进行中组内按完成进度升序（2026-12-29）：最该催的（进度最低的）浮到最前。
     * 注意这条同时推翻了上一条的「同状态发起倒序」——进度排序优先于时间排序，
     * 只有进度完全相同时才回落到 t.id DESC。所以这里用「先提交、后发起」制造
     * 进度与时间的反例：老任务 1/3 进度反而排在新任务 0% 之后。
     */
    @Test
    @DisplayName("列表排序：进行中组内完成进度低的在前（时间倒序只作同进度兜底）")
    void listOrdersLowestProgressFirstAmongRunning() {
        // 第一条任务（老）：自评提交 → 进度 1/3
        PaTestData.login(PaTestData.TARGET);
        fillService.submit(selfToken, submitBothLive(null));
        // 第二条任务（新）：不提交 → 进度 0%
        long newerTaskId = createTaskFor(PaTestData.RATER_A, PaTestData.RATER_B);

        PaTaskOpDTO.TaskQuery q = new PaTaskOpDTO.TaskQuery();
        @SuppressWarnings("unchecked")
        List<PaTaskVO.TaskItem> items = (List<PaTaskVO.TaskItem>) opService.list(q).get("items");

        assertEquals(2, items.size());
        assertEquals(newerTaskId, items.get(0).getTaskId(), "0% 的新任务排在 1/3 的老任务前面");
        assertEquals(taskId, items.get(1).getTaskId());
        assertEquals(0, items.get(0).getSubmittedCount());
        assertEquals(1, items.get(1).getSubmittedCount());
    }

    /** 被测人精确过滤（2026-12-29）：自动补全点选某人，只看他的任务 */
    @Test
    @DisplayName("列表过滤：按被测人 resourceId 精确过滤")
    void listFiltersByResourceId() {
        submitAll();
        long otherTaskId = createTaskFor(PaTestData.RATER_A, PaTestData.RATER_B);

        PaTaskOpDTO.TaskQuery hit = new PaTaskOpDTO.TaskQuery();
        hit.setResourceId(PaTestData.TARGET);
        @SuppressWarnings("unchecked")
        List<PaTaskVO.TaskItem> items = (List<PaTaskVO.TaskItem>) opService.list(hit).get("items");
        assertEquals(1, items.size());
        assertEquals(taskId, items.get(0).getTaskId());

        PaTaskOpDTO.TaskQuery other = new PaTaskOpDTO.TaskQuery();
        other.setResourceId(PaTestData.RATER_A);
        assertEquals(1, hitResult(other), "换个人只出那个人的任务");

        PaTaskOpDTO.TaskQuery miss = new PaTaskOpDTO.TaskQuery();
        miss.setResourceId(999999L);
        assertEquals(0, hitResult(miss));
    }

    @Test
    @DisplayName("详情：评价人按 自评→上级→360 排序，带状态与草稿标记")
    void detailListsRatersInOrder() {
        PaTestData.login(PaTestData.LEADER);
        fillService.saveDraft(leaderToken, draftOne(itemLeaderOnly, "优秀"));

        PaTaskVO.TaskDetail detail = opService.detail(taskId);

        assertEquals(List.of("SELF", "LEADER", "RATER360"),
                detail.getRaters().stream().map(PaTaskVO.RaterProgress::getRaterType).toList());
        PaTaskVO.RaterProgress leader = detail.getRaters().get(1);
        assertEquals("直接上级", leader.getRaterTypeName());
        assertEquals("待评价", leader.getStatusName());
        assertTrue(leader.getHasDraft());
        assertEquals(0, leader.getRemindCount().intValue());
        assertEquals(0, detail.getTask().getSubmittedCount().intValue());
    }

    // ================================================================ 我的评价

    @Test
    @DisplayName("我的评价：只按登录身份过滤，已撤回的不出现")
    void myTasksFilteredByLogin() {
        long otherTaskId = createTaskFor(PaTestData.RATER_A, PaTestData.RATER_B);

        PaTestData.login(PaTestData.RATER_A);
        List<PaTaskVO.MyTaskItem> mine = opService.myTasks(null);
        assertEquals(2, mine.size(), "自己那条的自评 + 别人那条的 360");
        assertEquals(2, mine.stream().map(PaTaskVO.MyTaskItem::getTaskId).distinct().count());
        assertEquals("待评价", mine.get(0).getStatusText());
        assertTrue(mine.stream().allMatch(m -> m.getPath().startsWith("/pa/assess-fill/")),
                "「我的评价」跳到的是新填写页");
        assertTrue(mine.stream().allMatch(m -> m.getYear() == PaTestData.YEAR));

        PaTestData.login(PaTestData.RATER_B);
        assertEquals(1, opService.myTasks(null).size());

        // 撤回第二条后，它从所有评价人的待办里消失
        opService.voidTask(otherTaskId, voidReq("这条不评了", false));
        assertEquals(0, opService.myTasks(null).size());
    }

    @Test
    @DisplayName("我的评价：已提交但别人未交显示「等待其他评价人」，全员齐备显示「已完成」")
    void myTasksStatusText() {
        PaTestData.login(PaTestData.LEADER);
        fillService.submit(leaderToken, submitBothLive("上级意见"));
        assertEquals("已提交 · 等待其他评价人", opService.myTasks(null).get(0).getStatusText());

        PaTestData.login(PaTestData.RATER_A);
        fillService.submit(raterToken, submitOne(item360Too, "优秀", "360 意见"));
        assertEquals("已完成", opService.myTasks(null).get(0).getStatusText());
    }

    @Test
    @DisplayName("我的评价：任务已完成但自评未交，自评人看到「待自评补交」而不是「已完成」")
    void myTasksSelfLateStatusText() {
        submitOthersOnly();
        PaTestData.login(PaTestData.TARGET);
        assertEquals("待自评补交", opService.myTasks(null).get(0).getStatusText());

        // 补交后回到「已完成」
        fillService.submit(selfToken, submitBothLive(null));
        assertEquals("已完成", opService.myTasks(null).get(0).getStatusText());
    }

    @Test
    @DisplayName("我的评价：未登录直接拒绝，不接受任何 resourceId 参数")
    void myTasksRequiresLogin() {
        PaTestData.logout();

        BusinessException e = assertThrows(BusinessException.class, () -> opService.myTasks(null));
        assertEquals(40207, e.getCode());
    }

    // ================================================================ 待办催办（2027-01）

    /**
     * 基础聚合：一条进行中任务，RATER_A（360）没提交 → 一行王甲，
     * 待办项里是被测人张被测。自评/上级同场欠着也应各自成行。
     */
    @Test
    @DisplayName("待办催办：按评价人聚合未提交的被测人，欠得多的在前")
    void pendingUrgeGroupsByRater() {
        // setUp 已建任务：TARGET 自评 / LEADER 上级 / RATER_A 360 都没交 → 三人各一行
        // 夹具部门 801 默认不挂分部（subcompanyid1 为 NULL），维度反查要经部门→分部，补挂
        jdbc.update("UPDATE HrmDepartment SET subcompanyid1 = ? WHERE id = ?", PaTestData.SUBCOMPANY, PaTestData.DEPT);
        List<PaTaskVO.PendingUrgeItem> items = opService.pendingUrge(new PaTaskOpDTO.PendingUrgeQuery());
        assertEquals(3, items.size());

        // 都只欠同一人、同属本维度 → 维度段内按姓名码点：张被测 / 李上级 / 王甲
        assertEquals("张被测", items.get(0).getRaterName());
        assertEquals("李上级", items.get(1).getRaterName());
        assertEquals("王甲", items.get(2).getRaterName());
        // 维度列（2027-01-02）：分部 800 授权给本维度 → 全员维度名都是「默认维度」
        items.forEach(it -> assertEquals("默认维度", it.getDimensionName()));
        items.forEach(it -> {
            assertEquals(1, it.getPendingCount());
            assertEquals(List.of("张被测"), it.getPendingTargets());
        });
    }

    /** 提交后从列表消失：RATER_A 交了就只剩自评 + 上级两行 */
    @Test
    @DisplayName("待办催办：评价人提交后不再出现")
    void pendingUrgeDropsSubmitted() {
        PaTestData.login(PaTestData.RATER_A);
        fillService.submit(raterToken, submitOne(item360Too, "优秀", "360 意见"));

        List<PaTaskVO.PendingUrgeItem> items = opService.pendingUrge(new PaTaskOpDTO.PendingUrgeQuery());
        assertEquals(2, items.size());
        assertTrue(items.stream().noneMatch(it -> "王甲".equals(it.getRaterName())),
                "已提交的评价人不该出现在催办列表");
    }

    /** 欠两个被测人的评价人排最前：一人一行，待办项合并去重 */
    @Test
    @DisplayName("待办催办：欠多个被测人时合并展示，欠得多的排最前")
    void pendingUrgeMergesAndSortsByCount() {
        // 再发第二条任务：被测人是 RATER_B（赵乙），RATER_A 又是他的 360 ——
        // 被测人不能选 LEADER（直接上级不能是本人），挑一位没人欠过的当被测人
        long otherTaskId = createTaskFor(PaTestData.RATER_B, PaTestData.RATER_A);

        List<PaTaskVO.PendingUrgeItem> items = opService.pendingUrge(new PaTaskOpDTO.PendingUrgeQuery());
        // 全员同公司（测试分部）→ 公司分组内欠 2 人的并列最前（姓名码点序：李 < 王）；
        // 张被测/赵乙各自只欠自己 1 人
        assertEquals(4, items.size());
        assertEquals("李上级", items.get(0).getRaterName());
        assertEquals("王甲", items.get(1).getRaterName());
        assertEquals(2, items.get(1).getPendingCount());
        // 王甲的待办项里两个被测人都在（跨任务合并去重）
        assertTrue(items.get(1).getPendingTargets().contains("张被测"));
        assertTrue(items.get(1).getPendingTargets().contains("赵乙"));
        assertEquals(1, items.get(2).getPendingCount());
        assertEquals(1, items.get(3).getPendingCount());
        assertEquals(otherTaskId > 0, true);
    }

    /**
     * 维度排序（2027-01-02 用户定）：本维度的人排最前，其他维度的按维度名排在其后，
     * 分部没被任何维度授权（纯外公司来评）的最后。组内仍是欠得多在前。
     */
    @Test
    @DisplayName("待办催办：本维度的人最前，其他维度按名排，无维度最后")
    void pendingUrgeSortsByDimension() {
        // 种子分部 800 已授权给 DIM=1（seedSubcompanyAuth）→ 全员默认属于本维度；
        // 把王甲挪到分部 802（授权给维度 99「乙维度」），赵乙挪到分部 803（无任何维度授权）
        jdbc.update("INSERT INTO HrmSubCompany (id, subcompanyname, supsubcomid, canceled) VALUES (802, '乙分部', 0, '0')");
        jdbc.update("INSERT INTO HrmSubCompany (id, subcompanyname, supsubcomid, canceled) VALUES (803, '无主分部', 0, '0')");
        jdbc.update("INSERT INTO HrmDepartment (id, departmentname, supdepid, subcompanyid1, canceled) VALUES (901, '乙分部部门', NULL, 802, '0')");
        jdbc.update("INSERT INTO HrmDepartment (id, departmentname, supdepid, subcompanyid1, canceled) VALUES (902, '无主部门', NULL, 803, '0')");
        jdbc.update("INSERT INTO uf_assess_dimension (id, dimension_name, dimension_code, status, sort, deleted)"
                + " VALUES (99, '乙维度', 'DIMB', 1, 0, 0)");
        jdbc.update("INSERT INTO uf_assess_dimension_auth (dimension_id, auth_type, auth_id) VALUES (99, 1, 802)");
        jdbc.update("UPDATE HrmResource SET departmentid = 901 WHERE id = ?", PaTestData.RATER_A);
        jdbc.update("UPDATE HrmResource SET departmentid = 902 WHERE id = ?", PaTestData.RATER_B);
        jdbc.update("UPDATE HrmDepartment SET subcompanyid1 = ? WHERE id = ?", PaTestData.SUBCOMPANY, PaTestData.DEPT);

        List<PaTaskVO.PendingUrgeItem> items = opService.pendingUrge(new PaTaskOpDTO.PendingUrgeQuery());
        assertEquals(3, items.size());
        // 第一段：本维度（默认维度）的人 —— 张被测、李上级（同欠数按姓名码点 张24352 < 李26446）
        assertEquals("张被测", items.get(0).getRaterName());
        assertEquals("李上级", items.get(1).getRaterName());
        // 第二段：其他维度（乙维度）—— 王甲
        assertEquals("乙维度", items.get(2).getDimensionName());
        assertEquals("王甲", items.get(2).getRaterName());
        // 赵乙不是评价人（评价人是王甲），不该出现在列表里
        assertTrue(items.stream().noneMatch(it -> "赵乙".equals(it.getRaterName())),
                "赵乙不是评价人，不该出现在列表里");
    }

    /**
     * 授权子树语义（2026-10-22 起）：授权分部**含全部下级子分部**，排除分部（auth_type=3）
     * 同样含下级、从授权范围里挖掉。上一版反查只做 auth_id 精确匹配，
     * 挂在被授权分部下级的人全查成 null（页面大量显示「—」），本用例锁住正确语义。
     */
    @Test
    @DisplayName("待办催办：维度反查含授权分部的下级子分部，排除分部挖掉")
    void pendingUrgeDimensionCoversSubtreeAndExclusion() {
        // 组织：800 测试分部（授权给本维度）
        //   └─ 802 中达科技 —— 授权子树应含它 → 王甲（部门挂在 802）维度 = 默认维度
        //       └─ 803 中达软件 —— 被本维度**排除**（auth_type=3）→ 李上级（部门挂 803）维度 = null
        //   └─ 804 独立子公司 —— 无任何授权 → 赵乙（不是评价人，不进列表；仅验证数据不串）
        jdbc.update("INSERT INTO HrmSubCompany (id, subcompanyname, supsubcomid, canceled) VALUES (802, '中达科技', 800, '0')");
        jdbc.update("INSERT INTO HrmSubCompany (id, subcompanyname, supsubcomid, canceled) VALUES (803, '中达软件', 802, '0')");
        jdbc.update("INSERT INTO HrmSubCompany (id, subcompanyname, supsubcomid, canceled) VALUES (804, '独立子公司', 0, '0')");
        jdbc.update("INSERT INTO HrmDepartment (id, departmentname, supdepid, subcompanyid1, canceled) VALUES (901, '科技部', NULL, 802, '0')");
        jdbc.update("INSERT INTO HrmDepartment (id, departmentname, supdepid, subcompanyid1, canceled) VALUES (902, '软件部', NULL, 803, '0')");
        jdbc.update("INSERT INTO uf_assess_dimension_auth (dimension_id, auth_type, auth_id) VALUES (?, 3, 803)",
                PaTestData.DIM);
        jdbc.update("UPDATE HrmDepartment SET subcompanyid1 = ? WHERE id = ?", PaTestData.SUBCOMPANY, PaTestData.DEPT);
        jdbc.update("UPDATE HrmResource SET departmentid = 901 WHERE id = ?", PaTestData.RATER_A);
        jdbc.update("UPDATE HrmResource SET departmentid = 902 WHERE id = ?", PaTestData.LEADER);

        List<PaTaskVO.PendingUrgeItem> items = opService.pendingUrge(new PaTaskOpDTO.PendingUrgeQuery());
        // 三位评价人：张被测（分部 800 直挂）、王甲（802 子分部）、李上级（803 被排除）
        assertEquals(3, items.size());
        java.util.Map<String, String> dimByName = new java.util.HashMap<>();
        items.forEach(it -> dimByName.put(it.getRaterName(), it.getDimensionName()));
        assertEquals("默认维度", dimByName.get("张被测"), "直挂授权分部");
        assertEquals("默认维度", dimByName.get("王甲"), "授权分部的下级子分部（802）同样归本维度");
        assertNull(dimByName.get("李上级"), "被排除的分部（803，含下级语义）不属于本维度");
    }

    /** 任务撤回后不在催办范围（tr.status=3、t.status=4 都滤掉） */
    @Test
    @DisplayName("待办催办：已撤回任务的评价不进列表")
    void pendingUrgeExcludesVoidedTasks() {
        PaTaskOpDTO.VoidRequest req = new PaTaskOpDTO.VoidRequest();
        req.setReason("测试撤回：数据建错了重发");
        req.setForce(false);
        opService.voidTask(taskId, req);

        assertTrue(opService.pendingUrge(new PaTaskOpDTO.PendingUrgeQuery()).isEmpty(),
                "全撤回后没有进行中任务，催办列表应为空");
    }

    /** 年度关闭后不再催（口径与「我的测评」一致：关闭 = 定稿） */
    @Test
    @DisplayName("待办催办：年度已关闭不进列表")
    void pendingUrgeExcludesClosedPeriod() {
        jdbc.update("UPDATE uf_assess_period SET status = 1 WHERE id = ?", periodId);
        assertTrue(opService.pendingUrge(new PaTaskOpDTO.PendingUrgeQuery()).isEmpty());
    }

    /** 维度隔离：别的维度的欠账不出现在本维度列表里 */
    @Test
    @DisplayName("待办催办：按当前维度隔离")
    void pendingUrgeIsDimensionScoped() {
        long otherDimTaskId = createTaskInOtherDimension();
        assertTrue(otherDimTaskId > 0);
        List<PaTaskVO.PendingUrgeItem> items = opService.pendingUrge(new PaTaskOpDTO.PendingUrgeQuery());
        assertTrue(items.stream().allMatch(it -> List.of("张被测", "李上级", "王甲").contains(it.getRaterName())),
                "只应有本维度种子人员出现");
    }

    /** 部门过滤：精确匹配评价人 departmentid */
    @Test
    @DisplayName("待办催办：按部门节点过滤")
    void pendingUrgeFiltersByDepartment() {
        // 种子人员都在 DEPT=801；把王甲挪到另一个部门后按原部门查就不该有他
        jdbc.update("INSERT INTO HrmDepartment (id, departmentname, supdepid, subcompanyid1) VALUES (900, '其他部', NULL, 800)");
        jdbc.update("UPDATE HrmResource SET departmentid = 900 WHERE id = ?", PaTestData.RATER_A);

        PaTaskOpDTO.PendingUrgeQuery q = new PaTaskOpDTO.PendingUrgeQuery();
        q.setDepartmentId(PaTestData.DEPT);
        List<PaTaskVO.PendingUrgeItem> items = opService.pendingUrge(q);
        assertTrue(items.stream().noneMatch(it -> "王甲".equals(it.getRaterName())),
                "换了部门的人不该出现在原部门过滤结果里");
        assertEquals(2, items.size());

        q.setDepartmentId(900L);
        items = opService.pendingUrge(q);
        assertEquals(1, items.size());
        assertEquals("王甲", items.get(0).getRaterName());
    }

    /** 公司过滤：按分部子树展开圈部门 */
    @Test
    @DisplayName("待办催办：按公司节点过滤（分部子树展开）")
    void pendingUrgeFiltersBySubcompany() {
        // 种子部门 801 建表时没挂分部（subcompanyid1 为 NULL），补上：分部 800 → 部门 801
        jdbc.update("UPDATE HrmDepartment SET subcompanyid1 = ? WHERE id = ?", PaTestData.SUBCOMPANY, PaTestData.DEPT);
        // 另建一个平级分部+部门，把王甲挪过去
        jdbc.update("INSERT INTO HrmSubCompany (id, subcompanyname, supsubcomid) VALUES (801, '别的公司', NULL)");
        jdbc.update("INSERT INTO HrmDepartment (id, departmentname, supdepid, subcompanyid1) VALUES (900, '别家公司部', NULL, 801)");
        jdbc.update("UPDATE HrmResource SET departmentid = 900 WHERE id = ?", PaTestData.RATER_A);

        PaTaskOpDTO.PendingUrgeQuery q = new PaTaskOpDTO.PendingUrgeQuery();
        q.setSubcompanyId(PaTestData.SUBCOMPANY);
        List<PaTaskVO.PendingUrgeItem> items = opService.pendingUrge(q);
        assertEquals(2, items.size());
        assertTrue(items.stream().noneMatch(it -> "王甲".equals(it.getRaterName())));

        q.setSubcompanyId(801L);
        items = opService.pendingUrge(q);
        assertEquals(1, items.size());
        assertEquals("王甲", items.get(0).getRaterName());
    }

    /**
     * 跨维度辅助：把现有任务改挂到另一维度再查（比完整走 create 简单 ——
     * 催办查询只看 t.dimension_id，其余列不影响口径）。
     */
    private long createTaskInOtherDimension() {
        jdbc.update("INSERT INTO uf_assess_dimension (id, dimension_name) VALUES (99, '测试维度B')");
        jdbc.update("UPDATE uf_assess_task SET dimension_id = 99 WHERE id = ?", taskId);
        return taskId;
    }

    @Test
    @DisplayName("任务不存在：按不存在处理，不泄漏跨维度任务")
    void unknownTask() {
        BusinessException e = assertThrows(BusinessException.class, () -> opService.detail(999999L));
        assertEquals(40201, e.getCode());
        assertEquals("任务不存在", e.getMessage());
    }

    // ================================================================ 辅助

    /** 全员提交：自评先交 —— 任务一旦完成就冻结，后面谁也提交不了 */
    private void submitAll() {
        PaTestData.login(PaTestData.TARGET);
        fillService.submit(selfToken, submitBothLive(null));
        submitOthersOnly();
    }

    /** 上级 + 360 提交，自评留空（不阻断出分，口径 #13） */
    private void submitOthersOnly() {
        PaTestData.login(PaTestData.LEADER);
        fillService.submit(leaderToken, submitBothLive("上级意见"));
        PaTestData.login(PaTestData.RATER_A);
        fillService.submit(raterToken, submitOne(item360Too, "优秀", "360 意见"));
    }

    private PaFillDTO.SubmitRequest submitBothLive(String comment) {
        PaFillDTO.Rating a = new PaFillDTO.Rating();
        a.setItemId(itemLeaderOnly);
        a.setLevelId(levelOf(itemLeaderOnly, "优秀"));
        PaFillDTO.Rating b = new PaFillDTO.Rating();
        b.setItemId(item360Too);
        b.setLevelId(levelOf(item360Too, "优秀"));
        PaFillDTO.SubmitRequest req = new PaFillDTO.SubmitRequest();
        req.setRatings(List.of(a, b));
        req.setComment(comment);
        return req;
    }

    private PaFillDTO.SubmitRequest submitOne(long itemId, String levelName, String comment) {
        PaFillDTO.Rating r = new PaFillDTO.Rating();
        r.setItemId(itemId);
        r.setLevelId(levelOf(itemId, levelName));
        PaFillDTO.SubmitRequest req = new PaFillDTO.SubmitRequest();
        req.setRatings(List.of(r));
        req.setComment(comment);
        return req;
    }

    private long levelOf(long itemId, String levelName) {
        return jdbc.queryForObject("SELECT id FROM uf_pa_item_level WHERE item_id = ? AND level_name = ?",
                Long.class, itemId, levelName);
    }

    private PaFillDTO.DraftRequest draftOne(long itemId, String levelName) {
        PaFillDTO.Rating r = new PaFillDTO.Rating();
        r.setItemId(itemId);
        r.setLevelId(levelOf(itemId, levelName));
        PaFillDTO.DraftRequest req = new PaFillDTO.DraftRequest();
        req.setVersion(0);
        req.setRatings(List.of(r));
        return req;
    }

    private PaTaskDTO.CreateRequest createReq(long resourceId, long... rater360) {
        PaTaskDTO.CreateRequest req = new PaTaskDTO.CreateRequest();
        req.setYear(PaTestData.YEAR);
        req.setResourceId(resourceId);
        req.setPostId(postId);
        req.setRater360ResourceIds(java.util.Arrays.stream(rater360).boxed().toList());
        return req;
    }

    /** 换一个人再发起一条：需要先补「直接上级」 */
    private long createTaskFor(long resourceId, long... rater360) {
        jdbc.update("UPDATE HrmResource SET managerid = ? WHERE id = ?", PaTestData.LEADER, resourceId);
        return taskService.create(createReq(resourceId, rater360)).getTaskId();
    }

    private PaTaskOpDTO.VoidRequest voidReq(String reason, boolean force) {
        PaTaskOpDTO.VoidRequest req = new PaTaskOpDTO.VoidRequest();
        req.setReason(reason);
        req.setForce(force);
        return req;
    }

    private int hitResult(PaTaskOpDTO.TaskQuery q) {
        return ((Number) opService.list(q).get("total")).intValue();
    }

    private BigDecimal sheetScore() {
        return jdbc.queryForObject("SELECT total_score FROM uf_pa_sheet WHERE id = ?", BigDecimal.class, sheetId);
    }

    private int taskStatus() {
        Integer n = jdbc.queryForObject("SELECT status FROM uf_assess_task WHERE id = ?", Integer.class, taskId);
        return n == null ? -1 : n;
    }

    private int remindCount(String token) {
        Integer n = jdbc.queryForObject(
                "SELECT remind_count FROM uf_assess_task_rater WHERE access_token = ?", Integer.class, token);
        return n == null ? 0 : n;
    }

    private int pushCount() {
        return count("SELECT COUNT(*) FROM uf_push_msg");
    }

    private int count(String sql) {
        Integer n = jdbc.queryForObject(sql, Integer.class);
        return n == null ? 0 : n;
    }

    @SuppressWarnings("unchecked")
    private static PaTaskVO.TaskItem firstItem(Map<String, Object> page) {
        List<PaTaskVO.TaskItem> items = (List<PaTaskVO.TaskItem>) page.get("items");
        assertFalse(items.isEmpty(), "列表应有至少一条任务");
        return items.get(0);
    }
}
