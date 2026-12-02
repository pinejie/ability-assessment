package com.company.ability.service;

import com.company.ability.context.DimensionContext;
import com.company.ability.dto.PaExcelRaw;
import com.company.ability.dto.PaImportAnswer;
import com.company.ability.entity.PaImportSession;
import com.company.ability.exception.BusinessException;
import com.company.ability.mapper.PaImportSessionMapper;
import com.company.ability.support.PaTestData;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 能力结构导入的会话访问测试。
 *
 * <p>2026-12-01 方案 C 取消了写权判定：能看到这个页面的人就能导入，写操作只要求登录
 * （未登录 401）。所以这里不再测「维度管理员 vs 普通用户」，改测真正还在的两条边界：
 * <b>未登录不给写</b>、<b>会话归属本人 + 归属当前维度</b>。</p>
 *
 * <p>会话是手工插进库的，绕开 upload 的模型调用 —— 只验访问控制这一层。
 * 导入流程本身在 {@code PaImportAnswerTest} 等文件里覆盖。</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@DisplayName("能力结构导入会话访问测试")
class PaImportSessionAccessTest {

    private static final long DIM = 1L;
    private static final long USER_A = 9101L;
    private static final long USER_B = 9102L;
    private static final long SUB = 78L;

    @Autowired
    private PaImportService importService;

    @Autowired
    private PaImportSessionMapper sessionMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper json;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM uf_pa_import_session");
        jdbc.update("DELETE FROM uf_assess_dimension_auth");
        jdbc.update("DELETE FROM uf_assess_admin");
        jdbc.update("DELETE FROM HrmSubCompany");
        jdbc.update("DELETE FROM HrmResource");
        jdbc.update("INSERT INTO HrmSubCompany (id, subcompanyname, supsubcomid) VALUES (?, '甲分部', NULL)", SUB);
        person(USER_A, "user_a");
        person(USER_B, "user_b");
        // 只给分部授权：取消写权判定后，普通用户同样能推进会话
        jdbc.update("INSERT INTO uf_assess_dimension_auth (dimension_id, auth_type, auth_id) VALUES (?, 1, ?)",
                DIM, SUB);
        DimensionContext.set(DIM);
        PaTestData.login(USER_A);
    }

    @AfterEach
    void tearDown() {
        DimensionContext.clear();
        PaTestData.logout();
    }

    @Test
    @DisplayName("未登录不给写：401")
    void anonymousCannotWrite() {
        PaTestData.logout();
        // upload 的登录判定在参数校验之前，所以传 null 也能验到 401
        BusinessException err = assertThrows(BusinessException.class,
                () -> importService.upload(null, false));
        assertEquals(401, err.getCode());
    }

    @Test
    @DisplayName("登录即可推进自己的会话：选工作表不再 403")
    void loggedInUserCanAdvanceOwnSession() {
        String key = sessionOf(USER_A, DIM, "SELECTING");
        // 勾一张不存在的表 —— 断言的是「过了权限层、撞到业务校验」，
        // 证明普通用户现在能进到这一步（权限判定已移除）
        BusinessException err = assertThrows(BusinessException.class,
                () -> importService.selectSheets(key, answerWithSheet("不存在的表")));
        assertTrue(err.getMessage().contains("不存在"),
                "应撞到工作表校验而不是权限，实际：" + err.getMessage());
    }

    @Test
    @DisplayName("会话归属本人：看不到别人的会话")
    void sessionIsScopedToOwner() {
        String keyOfB = sessionOf(USER_B, DIM, "SELECTING");
        BusinessException err = assertThrows(BusinessException.class,
                () -> importService.state(keyOfB));
        assertTrue(err.getMessage().contains("不存在或已过期"),
                "应表现为会话不可见，实际：" + err.getMessage());
        // 而且真的没被改成过期态（只是看不见，不是把别人的会话弄坏）
        assertEquals("SELECTING", statusOf(keyOfB));
    }

    @Test
    @DisplayName("跨维度隔离：切维度后拿不到上一维度的会话")
    void sessionIsScopedToCurrentDimension() {
        long dimB = 2L;
        String keyInB = sessionOf(USER_A, dimB, "SELECTING");

        DimensionContext.set(DIM);
        BusinessException err = assertThrows(BusinessException.class,
                () -> importService.state(keyInB));
        assertTrue(err.getMessage().contains("不存在或已过期"),
                "应表现为会话不可见，实际：" + err.getMessage());
        assertEquals("SELECTING", statusOf(keyInB));
    }

    // ==================== 夹具 ====================

    /** 直接插一条会话：绕开 upload 的模型调用，只留访问控制与状态机两层 */
    private String sessionOf(long resourceId, long dimensionId, String status) {
        String key = UUID.randomUUID().toString();
        PaImportSession session = new PaImportSession();
        session.setSessionKey(key);
        session.setDimensionId(dimensionId);
        session.setResourceId(resourceId);
        session.setStatus(status);
        session.setRoundNo(0);
        session.setProgress(0);
        session.setCreateBy(resourceId);
        // 带一份最小 payload：只有一张叫「岗位表」的 sheet，让选择工作表那步能走到业务校验
        session.setPayload(payloadWithOneSheet());
        session.setExpireTime(LocalDateTime.now().plusMinutes(30));
        sessionMapper.insert(session);
        return key;
    }

    private String payloadWithOneSheet() {
        PaExcelRaw raw = new PaExcelRaw();
        raw.setFileName("测试.xlsx");
        PaExcelRaw.Sheet sheet = new PaExcelRaw.Sheet();
        sheet.setName("岗位表");
        raw.setSheets(List.of(sheet));
        try {
            return json.writeValueAsString(raw);
        } catch (Exception e) {
            throw new IllegalStateException("构造会话 payload 失败", e);
        }
    }

    private PaImportAnswer answerWithSheet(String sheet) {
        PaImportAnswer answer = new PaImportAnswer();
        answer.setSelectedSheets(List.of(sheet));
        return answer;
    }

    private String statusOf(String sessionKey) {
        List<String> rows = jdbc.queryForList(
                "SELECT status FROM uf_pa_import_session WHERE session_key = ?", String.class, sessionKey);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private void person(long id, String loginid) {
        jdbc.update("INSERT INTO HrmResource (id, loginid, lastname, departmentid, subcompanyid1, status)"
                + " VALUES (?, ?, ?, 801, ?, 1)", id, loginid, "测试-" + loginid, SUB);
    }
}
