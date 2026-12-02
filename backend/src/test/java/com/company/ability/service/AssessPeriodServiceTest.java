package com.company.ability.service;

import com.company.ability.context.DimensionContext;
import com.company.ability.exception.BusinessException;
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

import static org.junit.jupiter.api.Assertions.*;

/**
 * 年度设置服务测试：维度内「进行中」年度唯一不变式（激活/新增自动关闭其他）
 * + 登录即可写（方案 C，2026-12-01：取消维度管理员写权判定）。
 *
 * <p>P3 起不再验证「报告快照冻结」：快照表 {@code uf_assess_report_snapshot}
 * 随方案 17 清理删除，年度关闭的语义只剩「不再接受新评价、已提交的仍可查看」。</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@DisplayName("年度设置服务测试")
class AssessPeriodServiceTest {

    private static final long DIM = 1L;
    /** 维度 1 的维度管理员（人员授权） */
    private static final long DIM_ADMIN = 9001L;
    /** 只有分部授权的普通用户：能看年度，不能改 */
    private static final long PLAIN_USER = 9002L;
    private static final long SUB = 77L;

    @Autowired
    private AssessPeriodService periodService;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM uf_assess_period");
        jdbc.update("DELETE FROM uf_assess_dimension_auth");
        jdbc.update("DELETE FROM uf_assess_admin");
        jdbc.update("DELETE FROM HrmSubCompany");
        jdbc.update("DELETE FROM HrmResource");
        jdbc.update("INSERT INTO HrmSubCompany (id, subcompanyname, supsubcomid) VALUES (?, '甲分部', NULL)", SUB);
        person(DIM_ADMIN, "dim_admin");
        person(PLAIN_USER, "plain_user");
        // 维度 1：人员授权给 DIM_ADMIN（= 维度管理员），分部授权给 SUB（= 普通可见用户）
        jdbc.update("INSERT INTO uf_assess_dimension_auth (dimension_id, auth_type, auth_id) VALUES (?, 2, ?)",
                DIM, DIM_ADMIN);
        jdbc.update("INSERT INTO uf_assess_dimension_auth (dimension_id, auth_type, auth_id) VALUES (?, 1, ?)",
                DIM, SUB);
        DimensionContext.set(DIM);
        PaTestData.login(DIM_ADMIN);
    }

    @AfterEach
    void tearDown() {
        DimensionContext.clear();
        PaTestData.logout();
    }

    @Test
    @DisplayName("激活已关闭年度时，自动关闭同维度原进行中年度")
    void activateClosesOtherActivePeriod() {
        long activeId = insertPeriod(2026, 0, DIM);
        long targetId = insertPeriod(2027, 1, DIM);

        periodService.changeStatus(targetId, 0);

        assertEquals(0, statusOf(targetId), "目标年度应变为进行中");
        assertEquals(1, statusOf(activeId), "原进行中年度应被自动关闭");
    }

    @Test
    @DisplayName("新增年度默认进行中，并自动关闭该维度原进行中年度")
    void createAutoActivatesAndClosesCurrent() {
        long oldActive = insertPeriod(2026, 0, DIM);

        periodService.create(2027);

        long newId = periodIdOfYear(2027, DIM);
        assertEquals(0, statusOf(newId), "新年度应为进行中");
        assertEquals(1, statusOf(oldActive), "原进行中年度应被自动关闭");
    }

    @Test
    @DisplayName("不变式按维度隔离：其他维度的进行中年度不受影响")
    void otherDimensionUnaffected() {
        long sameDimActive = insertPeriod(2026, 0, DIM);
        long otherDimActive = insertPeriod(2026, 0, 2L);
        long targetId = insertPeriod(2027, 1, DIM);

        periodService.changeStatus(targetId, 0);

        assertEquals(1, statusOf(sameDimActive));
        assertEquals(0, statusOf(otherDimActive), "维度 2 的进行中年度不应被动");
    }

    @Test
    @DisplayName("关闭年度只改本年度状态，不联动打开/关闭其他年度")
    void closeOnlyFreezes() {
        long activeId = insertPeriod(2026, 0, DIM);
        long nextClosed = insertPeriod(2027, 1, DIM);

        periodService.changeStatus(activeId, 1);

        assertEquals(1, statusOf(activeId));
        // 关闭不会把其他已关闭年度错误地翻起来
        assertEquals(1, statusOf(nextClosed));
    }

    // ========== 写权（方案 C：登录即可写） ==========

    @Test
    @DisplayName("权限：维度管理员与只有分部授权的普通用户都能写")
    void anyLoggedInUserCanWrite() {
        periodService.create(2027);
        assertEquals(0, statusOf(periodIdOfYear(2027, DIM)), "维度管理员新增年度应成功");

        PaTestData.login(PLAIN_USER);
        periodService.create(2028);
        assertEquals(0, statusOf(periodIdOfYear(2028, DIM)), "普通用户新增年度应成功");

        long id = periodIdOfYear(2027, DIM);
        periodService.changeStatus(id, 1);
        assertEquals(1, statusOf(id), "普通用户关闭年度应成功");
    }

    @Test
    @DisplayName("权限：未登录不给写（401），但列表仍可读")
    void anonymousCannotWriteButCanList() {
        PaTestData.logout();
        assertEquals(401, assertThrows(BusinessException.class,
                () -> periodService.create(2027)).getCode());
        assertTrue(periodService.list().isEmpty(), "无年度时列表为空，不因未登录报错");
    }

    @Test
    @DisplayName("跨维度隔离：拿别的维度的年度 ID 改不动")
    void cannotChangePeriodOfAnotherDimension() {
        long dimB = 2L;
        long periodB = insertPeriod(2026, 0, dimB);
        insertPeriod(2025, 1, DIM);

        // 维度隔离不是权限：当前上下文是维度 1，维度 2 的年度 ID 一律视为不存在
        assertEquals(1, periodService.list().size(), "只应看到本维度年度");
        assertThrows(BusinessException.class, () -> periodService.changeStatus(periodB, 1),
                "改其他维度的年度应被拒");
        assertEquals(0, statusOf(periodB), "B 维度年度状态不应变化");
    }

    @Test
    @DisplayName("新增：同维度重复年份被拒，换一个维度同一年可以并存")
    void duplicateYearRejectedWithinDimension() {
        periodService.create(2027);
        BusinessException err = assertThrows(BusinessException.class,
                () -> periodService.create(2027), "同维度同年不能建第二条");
        assertTrue(err.getMessage().contains("已存在"), "提示要说明已存在，实际：" + err.getMessage());
        assertEquals(1, countOfYear(2027, DIM), "被拒后不应多出一条");

        // 同一年的另一维度互不影响（年度按维度隔离，不是全局唯一）。
        // 切维度后要重判权限，所以把同一个管理员也授到维度 2 上。
        jdbc.update("INSERT INTO uf_assess_dimension_auth (dimension_id, auth_type, auth_id) VALUES (2, 2, ?)",
                DIM_ADMIN);
        DimensionContext.set(2L);
        periodService.create(2027);
        assertEquals(1, countOfYear(2027, 2L));
        assertEquals(1, countOfYear(2027, DIM));
    }

    @Test
    @DisplayName("新增：年份越界被拒，且越界校验不写库")
    void outOfRangeYearRejected() {
        assertThrows(BusinessException.class, () -> periodService.create(1999));
        assertThrows(BusinessException.class, () -> periodService.create(2101));
        assertEquals(0, periodService.list().size());
    }

    @Test
    @DisplayName("新增：已关闭的年份也算占用，不能再建一条同年的")
    void closedYearStillBlocksDuplicate() {
        insertPeriod(2027, 1, DIM);   // 已关闭
        assertThrows(BusinessException.class, () -> periodService.create(2027),
                "关闭只是状态，年份仍然占着");
    }

    // ========== 辅助 ==========

    private void person(long id, String loginid) {
        jdbc.update("INSERT INTO HrmResource (id, lastname, status, loginid, subcompanyid1) "
                + "VALUES (?, ?, 1, ?, ?)", id, loginid, loginid, SUB);
    }

    private long insertPeriod(int year, int status, long dimensionId) {
        jdbc.update("INSERT INTO uf_assess_period (company_id, year, status, dimension_id) VALUES (1, ?, ?, ?)",
                year, status, dimensionId);
        return periodIdOfYear(year, dimensionId);
    }

    private long periodIdOfYear(int year, long dimensionId) {
        return jdbc.queryForObject("SELECT id FROM uf_assess_period WHERE company_id = 1 AND year = ? AND dimension_id = ?",
                Long.class, year, dimensionId);
    }

    private int statusOf(long id) {
        return jdbc.queryForObject("SELECT status FROM uf_assess_period WHERE id = ?", Integer.class, id);
    }

    private int countOfYear(int year, long dimensionId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_assess_period WHERE company_id = 1 AND year = ? AND dimension_id = ?",
                Integer.class, year, dimensionId);
    }
}
