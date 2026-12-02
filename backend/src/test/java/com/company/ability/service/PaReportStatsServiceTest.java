package com.company.ability.service;

import com.company.ability.context.DimensionContext;
import com.company.ability.support.PaTestData;
import com.company.ability.vo.PaReportStatsVO;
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
 * 测评报表（2026-12-02）：等级分布 / 部门 × 等级分布。
 *
 * <p>三条最容易在后续改动里被踩坏的口径，逐条锁住：</p>
 * <ul>
 *   <li><b>只算已封存</b>：未封存的页面混进来，报表人数会随算分/重算天天变；</li>
 *   <li><b>年度取激活的那一个</b>：已关闭年度的封存页面不能算进当前报表；</li>
 *   <li><b>没人的等级留 0 不留空</b>：等级轴来自档位配置，不是来自数据，
 *       否则「专家 0 人」这条信息在页面上会整条消失。</li>
 * </ul>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@DisplayName("测评报表统计")
class PaReportStatsServiceTest {

    @Autowired
    private PaReportStatsService statsService;
    @Autowired
    private PaPostService postService;
    @Autowired
    private PaModelService modelService;
    @Autowired
    private PaSheetService sheetService;
    @Autowired
    private JdbcTemplate jdbc;

    private PaTestData data;
    private long postId;

    @BeforeEach
    void setUp() {
        data = new PaTestData(jdbc);
        data.reset();
        data.seedPeriod(postService, 0);
        data.seedPeople();
        postId = data.seedPost(postService, modelService, "人事专员");
        // 三档：[null,2) 待提升 / [2,4) 合格 / [4,null) 优秀
        data.bands(modelService, postId);
        // prepare() 要求岗位下有启用的能力项：一个就够，报表不读能力项
        long cat = data.category(modelService, postId, "通用能力");
        data.item(modelService, postId, cat, "沟通能力", "100", 1, 1);
        DimensionContext.set(PaTestData.DIM);
    }

    @AfterEach
    void tearDown() {
        DimensionContext.clear();
        PaTestData.logout();
    }

    /** 造一张页面并直接落库封存状态（报表不关心分数，只关心等级名与封存位） */
    private void sheet(long resourceId, String deptName, String bandName, int sealStatus) {
        long sheetId = sheetService.prepare(PaTestData.YEAR, resourceId, postId).getId();
        jdbc.update("UPDATE uf_pa_sheet SET department_name = ?, band_name = ?, seal_status = ?, status = 2"
                + " WHERE id = ?", deptName, bandName, sealStatus, sheetId);
    }

    @Test
    @DisplayName("等级总览：只统计已封存，未封存的不进报表")
    void countsSealedOnly() {
        sheet(PaTestData.TARGET, "人力资源部", "合格", 1);
        sheet(PaTestData.RATER_A, "人力资源部", "优秀", 1);
        // 未封存的草稿：HR 还没核对完，算进去会让报表人数天天变
        sheet(PaTestData.RATER_B, "人力资源部", "优秀", 0);

        PaReportStatsVO vo = statsService.stats("band");

        assertEquals(PaTestData.YEAR, vo.getYear());
        assertEquals(2, vo.getTotal(), "两张封存 + 一张未封存 → 只算 2 人");
        assertEquals(List.of("待提升", "合格", "优秀"),
                vo.getBands().stream().map(PaReportStatsVO.BandCount::getName).toList(),
                "等级轴按 uf_pa_band.sort 排，不按出现顺序");
        assertEquals(0, bandCount(vo, "待提升"), "没人的等级补 0，不能从轴上消失");
        assertEquals(1, bandCount(vo, "合格"));
        assertEquals(1, bandCount(vo, "优秀"));
        assertTrue(vo.getRows().isEmpty(), "mode=band 不返回部门明细");
    }

    @Test
    @DisplayName("等级总览：已关闭年度的封存页面不算进当前报表")
    void ignoresClosedPeriod() {
        sheet(PaTestData.TARGET, "人力资源部", "合格", 1);
        // 把这一页挪到一个已关闭年度：年度是报表的口径边界，不是筛选条件
        jdbc.update("INSERT INTO uf_assess_period (company_id, year, status, dimension_id)"
                + " VALUES (1, ?, 1, ?)", PaTestData.YEAR - 1, PaTestData.DIM);
        Long closed = jdbc.queryForObject(
                "SELECT id FROM uf_assess_period WHERE year = ? AND dimension_id = ?",
                Long.class, PaTestData.YEAR - 1, PaTestData.DIM);
        jdbc.update("UPDATE uf_pa_sheet SET period_id = ?", closed);

        PaReportStatsVO vo = statsService.stats("band");
        assertEquals(0, vo.getTotal(), "年度已关闭，页面不该算进当前激活年度的报表");
    }

    @Test
    @DisplayName("部门明细：同部门多等级合一行，counts 与等级轴同序同长")
    void deptRowsAlignWithBandAxis() {
        sheet(PaTestData.TARGET, "人力资源部", "合格", 1);
        sheet(PaTestData.LEADER, "人力资源部", "优秀", 1);
        sheet(PaTestData.RATER_A, "安环部", "待提升", 1);

        PaReportStatsVO vo = statsService.stats("dept");

        assertEquals(3, vo.getTotal());
        assertEquals(2, vo.getRows().size());
        PaReportStatsVO.DeptRow hr = rowOf(vo, "人力资源部");
        assertEquals(List.of(0, 1, 1), hr.getCounts(), "counts 与 bands 一一对应：待提升/合格/优秀");
        assertEquals(2, hr.getTotal());
        PaReportStatsVO.DeptRow safe = rowOf(vo, "安环部");
        assertEquals(List.of(1, 0, 0), safe.getCounts());
        // 人数多的部门排前面：报表第一眼要看「哪里人多」
        assertEquals("人力资源部", vo.getRows().get(0).getDeptName());
        assertEquals(vo.getTotal(), vo.getRows().stream().mapToInt(PaReportStatsVO.DeptRow::getTotal).sum(),
                "明细合计必须等于总览合计");
    }

    @Test
    @DisplayName("部门为空的行归到「（未填写部门）」，不能被丢掉")
    void blankDeptFallsBack() {
        sheet(PaTestData.TARGET, null, "合格", 1);

        PaReportStatsVO vo = statsService.stats("dept");
        assertEquals(1, vo.getTotal(), "部门缺失不是「不算」，只是不知道属于哪个部门");
        assertEquals("（未填写部门）", vo.getRows().get(0).getDeptName());
    }

    @Test
    @DisplayName("等级名为空（没出分）的页面不进统计")
    void nullBandSkipped() {
        sheet(PaTestData.TARGET, "人力资源部", null, 1);

        PaReportStatsVO vo = statsService.stats("band");
        assertEquals(0, vo.getTotal(), "没算出等级就无从归类；封存本身要求先出分，这里只是兜底");
    }

    @Test
    @DisplayName("没有激活年度：返回空报表 + year=null，不报错")
    void noActivePeriod() {
        jdbc.update("UPDATE uf_assess_period SET status = 1 WHERE dimension_id = ?", PaTestData.DIM);

        PaReportStatsVO vo = statsService.stats("band");
        assertNull(vo.getYear(), "页面据 year == null 提示「先去年度设置激活一个」");
        assertEquals(0, vo.getTotal());
        assertTrue(vo.getBands().isEmpty());
    }

    private static int bandCount(PaReportStatsVO vo, String name) {
        return vo.getBands().stream()
                .filter(b -> name.equals(b.getName()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("等级轴上没有 " + name))
                .getCount();
    }

    private static PaReportStatsVO.DeptRow rowOf(PaReportStatsVO vo, String deptName) {
        return vo.getRows().stream()
                .filter(r -> deptName.equals(r.getDeptName()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("明细里没有部门 " + deptName));
    }
}
