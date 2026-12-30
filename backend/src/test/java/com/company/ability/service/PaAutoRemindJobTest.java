package com.company.ability.service;

import com.company.ability.context.DimensionContext;
import com.company.ability.dto.PaFillDTO;
import com.company.ability.dto.PaTaskDTO;
import com.company.ability.support.PaTestData;
import com.company.ability.task.PaAutoRemindJob;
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

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 年度自动催办定时任务测试（sql/88）。
 *
 * <p>不跑 @Scheduled（与既有定时测试同一纪律），直接调扫描方法。
 * 核心验证四件事：开关开着才催、年度关闭不催、24h 防重不重发、
 * 计数与消息走的是与手动催办同一条链路。</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@DisplayName("年度自动催办定时任务测试")
class PaAutoRemindJobTest {

    @Autowired
    private PaAutoRemindJob job;
    @Autowired
    private PaTaskService taskService;
    @Autowired
    private PaPostService postService;
    @Autowired
    private PaModelService modelService;
    @Autowired
    private PaFillService fillService;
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

        PaTaskDTO.CreateRequest req = new PaTaskDTO.CreateRequest();
        req.setYear(PaTestData.YEAR);
        req.setResourceId(PaTestData.TARGET);
        req.setPostId(postId);
        req.setRater360ResourceIds(List.of(PaTestData.RATER_A));
        PaTaskVO.CreateResult created = taskService.create(req);
        taskId = created.getTaskId();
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

    @Test
    @DisplayName("开关关闭：不催任何人")
    void noRemindWhenSwitchOff() {
        int pushedBefore = pushCount();
        job.run();

        assertEquals(pushedBefore, pushCount(), "auto_remind=0 的年度不该被扫到");
    }

    @Test
    @DisplayName("开关打开：给全部未提交的评价人发催办，计数进 remind_count")
    void remindsAllPendingWhenOn() {
        openSwitch();
        int pushedBefore = pushCount();

        job.run();

        // 三人都未提交 → 全催
        assertEquals(3, pushCount() - pushedBefore);
        assertEquals(1, remindCount(selfToken));
        assertEquals(1, remindCount(leaderToken));
        assertEquals(1, remindCount(raterToken));

        // 幂等（24h 防重）：马上再跑一轮，谁也不会再收到
        int afterFirst = pushCount();
        job.run();
        assertEquals(afterFirst, pushCount(), "24h 内催过的人不再重发");
        assertEquals(1, remindCount(selfToken));
    }

    @Test
    @DisplayName("已提交的人不催：手动催办与自动催同一口径（只催 status=0）")
    void skipsSubmitted() {
        PaTestData.login(PaTestData.LEADER);
        fillService.submit(leaderToken, submitBothLive("上级意见"));
        openSwitch();
        int pushedBefore = pushCount();

        job.run();

        assertEquals(2, pushCount() - pushedBefore, "只催自评 + 360 两位未交者");
        assertEquals(0, remindCount(leaderToken), "已提交的人不被记一次催办");
    }

    @Test
    @DisplayName("手动催过的 24h 内不再自动催（两个入口共用 last_remind_time 防重）")
    void dedupWithManualRemind() {
        openSwitch();
        // 模拟「360 刚被手动催过」的库态（手动催办链路另有测试覆盖）
        jdbc.update("UPDATE uf_assess_task_rater SET last_remind_time = SYSDATETIME(), remind_count = 1" +
                " WHERE access_token = ?", raterToken);
        int pushedBefore = pushCount();

        job.run();

        assertEquals(2, pushCount() - pushedBefore, "360 刚被手动催过，只催自评 + 上级");
        assertEquals(1, remindCount(raterToken), "360 的计数保持手动那次，不再 +1");
    }

    @Test
    @DisplayName("年度已关闭：即使开关还开着也不催")
    void noRemindWhenPeriodClosed() {
        openSwitch();
        jdbc.update("UPDATE uf_assess_period SET status = 1 WHERE id = ?", periodId);
        int pushedBefore = pushCount();

        job.run();

        assertEquals(pushedBefore, pushCount(), "关闭年度 = 数据定稿，不再催");
    }

    // ================================================================ 辅助

    private void openSwitch() {
        jdbc.update("UPDATE uf_assess_period SET auto_remind = 1 WHERE id = ?", periodId);
    }

    private int remindCount(String token) {
        Integer n = jdbc.queryForObject(
                "SELECT remind_count FROM uf_assess_task_rater WHERE access_token = ?", Integer.class, token);
        return n == null ? 0 : n;
    }

    private int pushCount() {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM uf_push_msg", Integer.class);
        return n == null ? 0 : n;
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

    private long levelOf(long itemId, String levelName) {
        return jdbc.queryForObject("SELECT id FROM uf_pa_item_level WHERE item_id = ? AND level_name = ?",
                Long.class, itemId, levelName);
    }
}
