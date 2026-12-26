package com.company.ability.service;

import com.company.ability.context.DimensionContext;
import com.company.ability.dto.PaTaskDTO;
import com.company.ability.exception.BusinessException;
import com.company.ability.support.PaTestData;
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

import static org.junit.jupiter.api.Assertions.*;

/**
 * 发起测评草稿测试（sql/87，2026-12-26）。
 *
 * <p>草稿三口径各锁一条用例：<b>一人一份覆盖保存</b>（UNIQUE(dimension_id, creator_id)
 * + 先删后插）、<b>按人隔离</b>（别人的草稿看不见、删不到）、
 * <b>年度关闭即过期</b>（读接口返回 null 并删行——年度翻篇不许拖旧名单）。
 * 另有「发起成功清草稿」走 create 全链路验证。</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@DisplayName("发起测评草稿测试")
class PaTaskDraftTest {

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
    private long itemWith360;

    @BeforeEach
    void setUp() {
        data = new PaTestData(jdbc, integrationService);
        data.reset();
        periodId = data.seedPeriod(postService, 0);
        data.seedPeople();
        postId = data.seedPost(postService, modelService, "人事专员");
        long cat = data.category(modelService, postId, "通用能力");
        data.item(modelService, postId, cat, "沟通能力", "50", 1, 0);
        itemWith360 = data.item(modelService, postId, cat, "协作能力", "50", 1, 1);
        data.bands(modelService, postId);
        DimensionContext.set(PaTestData.DIM);
    }

    @AfterEach
    void tearDown() {
        DimensionContext.clear();
        PaTestData.logout();
    }

    private PaTaskDTO.DraftSaveRequest draftReq(int year, String payload) {
        PaTaskDTO.DraftSaveRequest req = new PaTaskDTO.DraftSaveRequest();
        req.setYear(year);
        req.setPayloadJson(payload);
        return req;
    }

    private long countDrafts() {
        Long n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_pa_task_draft WHERE dimension_id = ?", Long.class, PaTestData.DIM);
        return n == null ? 0 : n;
    }

    // ================================================================ 保存与读取

    @Test
    @DisplayName("未登录保存草稿被拒（草稿是登录人的东西，不能落成无主行）")
    void saveRequiresLogin() {
        PaTestData.logout();
        assertThrows(BusinessException.class, () -> taskService.saveDraft(draftReq(PaTestData.YEAR, "{}")));
        assertEquals(0, countDrafts());
    }

    @Test
    @DisplayName("保存 + 读取：一人一份，重复保存整份覆盖")
    void saveAndOverwrite() {
        PaTestData.login(PaTestData.TARGET);
        taskService.saveDraft(draftReq(PaTestData.YEAR, "{\"step\":1}"));
        taskService.saveDraft(draftReq(PaTestData.YEAR, "{\"step\":2}"));

        assertEquals(1, countDrafts());
        PaTaskVO.DraftInfo info = taskService.currentDraft();
        assertNotNull(info);
        assertEquals(PaTestData.YEAR, info.getYear());
        assertTrue(info.getPayloadJson().contains("\"step\":2"));
    }

    @Test
    @DisplayName("草稿按人隔离：A 的草稿 B 读不到、也删不到")
    void draftIsolatedByCreator() {
        PaTestData.login(PaTestData.TARGET);
        taskService.saveDraft(draftReq(PaTestData.YEAR, "{\"who\":\"target\"}"));

        PaTestData.login(PaTestData.RATER_A);
        assertNull(taskService.currentDraft());
        taskService.deleteDraft();
        assertEquals(1, countDrafts());

        PaTestData.login(PaTestData.TARGET);
        assertNotNull(taskService.currentDraft());
    }

    @Test
    @DisplayName("显式删除：删后读取为 null；没有草稿时删除也成功（幂等）")
    void deleteDraftIdempotent() {
        PaTestData.login(PaTestData.TARGET);
        taskService.saveDraft(draftReq(PaTestData.YEAR, "{}"));
        taskService.deleteDraft();
        assertNull(taskService.currentDraft());
        assertDoesNotThrow(() -> taskService.deleteDraft());
        assertEquals(0, countDrafts());
    }

    // ================================================================ 年度过期

    @Test
    @DisplayName("年度关闭后草稿过期：读取返回 null 且行被清理（不许拖旧名单进新年份）")
    void draftExpiresWhenPeriodClosed() {
        PaTestData.login(PaTestData.TARGET);
        taskService.saveDraft(draftReq(PaTestData.YEAR, "{\"stale\":true}"));

        jdbc.update("UPDATE uf_assess_period SET status = 1 WHERE id = ?", periodId);
        assertNull(taskService.currentDraft());
        assertEquals(0, countDrafts());
    }

    @Test
    @DisplayName("草稿年度不存在（被删/换了维度）同样过期清理")
    void draftExpiresWhenPeriodMissing() {
        PaTestData.login(PaTestData.TARGET);
        taskService.saveDraft(draftReq(2099, "{}"));
        assertNull(taskService.currentDraft());
        assertEquals(0, countDrafts());
    }

    // ================================================================ 发起成功清草稿

    @Test
    @DisplayName("发起成功后草稿被清掉（含 relaunch——它内部走同一个 create）")
    void createClearsDraft() {
        PaTestData.login(PaTestData.TARGET);
        taskService.saveDraft(draftReq(PaTestData.YEAR, "{\"pending\":true}"));

        PaTaskDTO.CreateRequest req = new PaTaskDTO.CreateRequest();
        req.setYear(PaTestData.YEAR);
        req.setResourceId(PaTestData.TARGET);
        req.setPostId(postId);
        req.setRater360Items(java.util.List.of(
                new PaTaskDTO.Rater360Item() {{ setItemId(itemWith360); setResourceIds(java.util.List.of(PaTestData.RATER_A, PaTestData.RATER_B)); }}
        ));
        PaTaskVO.CreateResult result = taskService.create(req);
        assertNotNull(result.getTaskId());
        assertEquals(0, countDrafts());
    }

    @Test
    @DisplayName("维度上下文缺失（宽松模式）时保存仍显式落 dimension_id（CLAUDE.md 红线：insert set）")
    void saveSetsDimensionExplicitlyWithoutContext() {
        PaTestData.login(PaTestData.TARGET);
        // 拦截器在无维度上下文时跳过注入（宽松模式）——显式 set 必须兜住，否则 NOT NULL 列 500
        DimensionContext.clear();
        taskService.saveDraft(draftReq(PaTestData.YEAR, "{\"noCtx\":true}"));
        Long n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_pa_task_draft WHERE dimension_id = ? AND creator_id = ?",
                Long.class, PaTestData.DIM, PaTestData.TARGET);
        assertEquals(1, n == null ? 0 : n);
    }
}
