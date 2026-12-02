package com.company.ability.service;

import com.company.ability.context.DimensionContext;
import com.company.ability.entity.PaImportSession;
import com.company.ability.exception.BusinessException;
import com.company.ability.exception.PaImportCancelledException;
import com.company.ability.mapper.PaImportSessionMapper;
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

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 导入取消。
 *
 * <p><b>为什么这条功能必须有测试</b>：取消是跨线程的协作式停止 ——
 * 用户在 HTTP 线程点取消，真正要停的线程在后台上跑模型调用。
 * 这种「A 线程置标记、B 线程查标记」的逻辑，写错的表现不是报错，而是
 * <b>点了取消界面清了、后台还在跑</b>，只有 2 个线程的池子被占着，
 * 用户紧接着传的下一份文件排在它后面继续等。这种回归只能靠断言「标记与状态」抓住。</p>
 *
 * <p>这里不真起异步任务（那要真调模型），只验三件真正容易错的事：
 * 忙时能不能取消、写库时还给不给取消、取消后重传会不会被旧会话卡住。</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@DisplayName("能力结构导入取消测试")
class PaImportCancelTest {

    private static final long DIM = 1L;
    private static final long RESOURCE = 9201L;
    private static final long OTHER_RESOURCE = 9202L;
    private static final long SUB = 79L;

    @Autowired
    private PaImportService importService;
    @Autowired
    private PaImportSessionMapper sessionMapper;
    @Autowired
    private PaImportCancels cancels;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM uf_pa_import_session");
        jdbc.update("DELETE FROM uf_assess_dimension_auth");
        jdbc.update("DELETE FROM uf_assess_admin");
        jdbc.update("DELETE FROM HrmSubCompany");
        jdbc.update("DELETE FROM HrmResource");
        jdbc.update("INSERT INTO HrmSubCompany (id, subcompanyname, supsubcomid) VALUES (?, '甲分部', NULL)", SUB);
        person(RESOURCE, "cancel_user");
        person(OTHER_RESOURCE, "cancel_other");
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
    @DisplayName("识别中也能取消：会话行被删掉，后台线程被通知停止")
    void busySessionCanBeCancelled() {
        String key = sessionOf("CHECKING");

        // 以前这里直接抛「会话正在处理中，请等它结束后再关闭」——
        // 而「处理中」最长能到 6 分钟（模型读超时 120 秒 × 3 次），用户没有任何出路
        assertDoesNotThrow(() -> importService.abandon(key));

        assertEquals(null, statusOf(key), "取消后会话行必须删掉，否则进页面又恢复成转圈");
        assertTrue(cancels.isCancelled(key), "忙的会话要打取消标记，后台线程才知道该停");
    }

    @Test
    @DisplayName("空闲会话取消：不发取消标记（后台没线程可停）")
    void idleSessionCancelsWithoutFlag() {
        String key = sessionOf("NEEDS_CONFIRM");

        importService.abandon(key);

        assertEquals(null, statusOf(key));
        assertFalse(cancels.isCancelled(key), "没有后台线程在跑时不该留标记");
    }

    @Test
    @DisplayName("正在写库不给取消：库里会留半份数据")
    void applyingCannotBeCancelled() {
        String key = sessionOf("APPLYING");

        BusinessException err = assertThrows(BusinessException.class, () -> importService.abandon(key));
        assertTrue(err.getMessage().contains("不能中断"), "应说明为什么不让取消，实际：" + err.getMessage());
        assertEquals("APPLYING", statusOf(key), "拒绝取消时会话不能被删");
        assertFalse(cancels.isCancelled(key), "拒绝取消时不能打标记，否则后台还以为自己该停");
    }

    @Test
    @DisplayName("别人的忙会话不能替我取消")
    void cannotCancelOthersRunningSession() {
        String keyOfOther = sessionOf(OTHER_RESOURCE, "CHECKING");

        BusinessException err = assertThrows(BusinessException.class, () -> importService.abandon(keyOfOther));
        assertTrue(err.getMessage().contains("不存在或已过期"), "实际：" + err.getMessage());
        assertEquals("CHECKING", statusOf(keyOfOther));
        assertFalse(cancels.isCancelled(keyOfOther), "不能让一个人把另一个人的后台任务停掉");
    }

    @Test
    @DisplayName("取消标记只对当前线程跑的会话生效")
    void checkRunningOnlyFiresForEnteredSession() {
        String key = "session-under-test";
        cancels.cancel(key);

        // 没 enter：不在异步任务线程里，不该被打断（同步路径没有可取消的东西）
        assertDoesNotThrow(cancels::checkRunning);

        PaImportCancels.enter(key);
        try {
            assertThrows(PaImportCancelledException.class, cancels::checkRunning);
        } finally {
            PaImportCancels.exit();
        }

        // enter 别的会话：这一条标记与它无关
        PaImportCancels.enter("another-session");
        try {
            assertDoesNotThrow(cancels::checkRunning);
        } finally {
            PaImportCancels.exit();
            cancels.done(key);
        }
        assertFalse(cancels.isCancelled(key), "done 之后标记要撤掉");
    }

    @Test
    @DisplayName("残留标记会被兜底清掉，不会无限占内存")
    void staleFlagsArePurged() throws InterruptedException {
        String key = sessionOf("CHECKING");
        // 不删会话行，直接打标记：模拟「任务早跑完了，用户才点取消」这种没人消费的时序
        cancels.cancel(key);

        // purge 的判定是「早于 now - 存活期」，严格小于；刚打上的标记时间戳就等于现在，
        // 不先让它变旧一点，这里验的就不是清理而是边界
        Thread.sleep(5L);
        // 存活期给 0：凡是真的旧于此刻的标记全清掉，证明清扫有效即可；
        // 真实调用点传的是 30 分钟（见 PaImportJobRecovery）
        cancels.purge(0L);

        assertFalse(cancels.isCancelled(key), "超过存活期的标记要被清掉");
    }

    // ==================== 夹具 ====================

    private String sessionOf(String status) {
        return sessionOf(RESOURCE, status);
    }

    private String sessionOf(long resourceId, String status) {
        String key = UUID.randomUUID().toString();
        PaImportSession session = new PaImportSession();
        session.setSessionKey(key);
        session.setDimensionId(DIM);
        session.setResourceId(resourceId);
        session.setStatus(status);
        session.setRoundNo(0);
        session.setProgress(0);
        session.setCreateBy(resourceId);
        session.setExpireTime(LocalDateTime.now().plusMinutes(30));
        sessionMapper.insert(session);
        return key;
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
