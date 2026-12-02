package com.company.ability.service;

import com.company.ability.context.DimensionContext;
import com.company.ability.dto.PaExcelRaw;
import com.company.ability.entity.PaImportSession;
import com.company.ability.exception.PaImportCancelledException;
import com.company.ability.mapper.PaImportSessionMapper;
import com.company.ability.support.PaTestData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 取消能不能真把逐表循环打断。
 *
 * <p>{@link PaImportCancelTest} 验的是「标记与状态」，但那种验法有个盲区：
 * 标记打上了、逐表循环里却没查，测试照样全绿 —— 用户看到的就是点取消没反应。
 * 这里把模型客户端换成 mock，让它在被调用的同时<b>模拟用户点取消</b>，
 * 再断言循环确实停在第一张表、并且后续状态没有被写回。</p>
 *
 * <p>为什么 mock 而不是真调网关：真调一次 20 秒起、还会受网关抖动影响，
 * 而这条用例要证明的是「循环里查了标记」这个控制流，与模型返回什么无关。</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@DisplayName("导入取消能打断逐表识别")
class PaImportCancelInterruptTest {

    private static final long DIM = 1L;
    private static final long RESOURCE = 9301L;
    private static final long SUB = 80L;

    @Autowired
    private PaImportService importService;
    @Autowired
    private PaImportSessionMapper sessionMapper;
    @Autowired
    private PaImportCancels cancels;
    @Autowired
    private JdbcTemplate jdbc;

    /** 模型客户端整个换掉：available() 必须返回 true，否则逐表识别根本不会走到 */
    @MockBean
    private PaImportStructureAi structureAi;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM uf_pa_import_session");
        jdbc.update("DELETE FROM uf_assess_dimension_auth");
        jdbc.update("DELETE FROM uf_assess_admin");
        jdbc.update("DELETE FROM HrmSubCompany");
        jdbc.update("DELETE FROM HrmResource");
        jdbc.update("INSERT INTO HrmSubCompany (id, subcompanyname, supsubcomid) VALUES (?, '甲分部', NULL)", SUB);
        jdbc.update("INSERT INTO HrmResource (id, loginid, lastname, departmentid, subcompanyid1, status)"
                + " VALUES (?, 'cancel_int', '测试-取消', 801, ?, 1)", RESOURCE, SUB);
        jdbc.update("INSERT INTO uf_assess_dimension_auth (dimension_id, auth_type, auth_id) VALUES (?, 1, ?)",
                DIM, SUB);
        DimensionContext.set(DIM);
        PaTestData.login(RESOURCE);
    }

    @AfterEach
    void tearDown() {
        DimensionContext.clear();
        PaTestData.logout();
    }

    @Test
    @DisplayName("第一张表识别时被取消 → 循环停在第一张，会话不再被写回")
    void detectStopsAtFirstSheetWhenCancelled() {
        String key = sessionOfThreeSheets();

        // 模型被调用的那一刻，用户点了取消 —— 用 answer 模拟「读表期间点取消」的真实时序
        when(structureAi.detect(any())).thenAnswer(inv -> {
            cancels.cancel(key);
            return null; // 返回值无所谓：取消检查在它之前就该把流程打断
        });

        PaImportCancels.enter(key);
        try {
            // 逐表循环里查标记 → 抛取消异常，而不是继续读第 2、3 张
            assertThrows(PaImportCancelledException.class,
                    () -> importService.runDetect(key, List.of("表A", "表B", "表C")));
        } finally {
            PaImportCancels.exit();
            cancels.done(key);
        }

        // 会话状态要停在「忙」，而不是被 fail() 写成一个假的失败原因：
        // 取消不是错误，写失败会让人以为文件有问题
        assertEquals("CHECKING", statusOf(key), "取消不该把会话写成 FAILED");
        assertNull(errorOf(key), "取消不该留下错误信息，实际：" + errorOf(key));
    }

    @Test
    @DisplayName("取消标记撤掉后能正常跑完，不会一直卡在取消态")
    void runsNormallyAfterFlagRemoved() {
        String key = sessionOfThreeSheets();
        when(structureAi.detect(any())).thenReturn(null);

        // 标记加完又撤（上一轮取消的残留）：这次不该被打断
        cancels.cancel(key);
        cancels.done(key);

        PaImportCancels.enter(key);
        try {
            // 模型全返回 null → 没有产出 → fail()，这是正常的业务失败路径，
            // 说明流程真的跑到了最后而不是被取消打断
            assertDoesNotThrow(() -> importService.runDetect(key, List.of("表A")));
        } finally {
            PaImportCancels.exit();
        }
        assertEquals("FAILED", statusOf(key), "没有产出时应按业务失败处理");
    }

    // ==================== 夹具 ====================

    private String sessionOfThreeSheets() {
        String key = UUID.randomUUID().toString();
        PaImportSession session = new PaImportSession();
        session.setSessionKey(key);
        session.setDimensionId(DIM);
        session.setResourceId(RESOURCE);
        session.setStatus("CHECKING");
        session.setRoundNo(0);
        session.setProgress(25);
        session.setCreateBy(RESOURCE);
        session.setPayload(payload());
        session.setExpireTime(LocalDateTime.now().plusMinutes(30));
        sessionMapper.insert(session);
        return key;
    }

    private String payload() {
        PaExcelRaw raw = new PaExcelRaw();
        raw.setFileName("取消测试.xlsx");
        raw.setSheets(List.of(sheet("表A"), sheet("表B"), sheet("表C")));
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(raw);
        } catch (Exception e) {
            throw new IllegalStateException("构造会话 payload 失败", e);
        }
    }

    private PaExcelRaw.Sheet sheet(String name) {
        PaExcelRaw.Sheet sheet = new PaExcelRaw.Sheet();
        sheet.setName(name);
        Map<String, String> row = new LinkedHashMap<>();
        row.put("A", "能力项");
        row.put("B", "等级一");
        sheet.getRows().put(1, row);
        sheet.setLastColumn("B");
        sheet.setLastRow(1);
        return sheet;
    }

    private String statusOf(String key) {
        List<String> rows = jdbc.queryForList(
                "SELECT status FROM uf_pa_import_session WHERE session_key = ?", String.class, key);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private String errorOf(String key) {
        List<String> rows = jdbc.queryForList(
                "SELECT error FROM uf_pa_import_session WHERE session_key = ?", String.class, key);
        return rows.isEmpty() ? null : rows.get(0);
    }
}
