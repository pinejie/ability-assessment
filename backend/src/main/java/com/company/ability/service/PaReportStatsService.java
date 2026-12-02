package com.company.ability.service;

import com.company.ability.context.DimensionContext;
import com.company.ability.vo.PaReportStatsVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 测评报表（2026-12-02）：维度 × 当前激活年度下的等级分布统计。
 *
 * <p>为什么单独一个服务而不塞进 {@link PaReportService}：那个服务是按「一张页面」
 * 组织的（详情、封存、快照），报表是按「一群页面」组织的聚合视图，
 * 两者除了都读 {@code uf_pa_sheet} 之外没有任何共用的逻辑。</p>
 *
 * <p><b>为什么只有一条 GROUP BY</b>：总览（各等级人数）与部门明细（部门 × 等级）
 * 是同一份聚合结果的两个切面 —— 部门和等级都按维度去，一次查完在内存里摊平，
 * 比查两遍更不可能出现「总览 12 人、明细加起来 11 人」。</p>
 *
 * <p>口径（改之前先读）：</p>
 * <ol>
 *   <li><b>只算已确认封存的报告</b>（{@code seal_status = 1}）。未封存的是 HR 还没核对的草稿，
 *       会随算分与重算不停变动；报表是给管理层看的结论，不是工作队列。</li>
 *   <li><b>年度只取当前激活的那一个</b>（{@code uf_assess_period.status = 0}），不接受调用方传年度：
 *       同一维度同时只有一个激活年度，给前端一个年度参数等于允许看历史年度的分布。</li>
 *   <li><b>等级名与顺序都不写死在代码里</b>：顺序取 {@code uf_pa_band.sort}，名字取 {@code band_name}。
 *       档位是每个岗位各配一套的，代码里写死「新手/熟手/能手」等于把当前配置当成常量。</li>
 *   <li><b>没人的等级也留在轴上</b>（0 人）：配置了「专家」却一个人都没有，
 *       本身就是报表要传达的信息；从轴上抹掉等于把它藏起来。</li>
 * </ol>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaReportStatsService {

    /** 部门为空时的兜底名（人员档案里没分部/部门，或报表生成时部门被删） */
    private static final String NO_DEPT = "（未填写部门）";

    private final JdbcTemplate jdbc;

    /**
     * @param mode {@code dept} 时同时返回部门明细；{@code band}（默认）只返回等级总览
     */
    public PaReportStatsVO stats(String mode) {
        long dimensionId = DimensionContext.getOrDefault();
        boolean withRows = "dept".equalsIgnoreCase(mode);

        PaReportStatsVO vo = new PaReportStatsVO();
        vo.setDimensionId(dimensionId);
        vo.setDimensionName(dimensionName(dimensionId));
        vo.setBands(new ArrayList<>());
        vo.setRows(new ArrayList<>());
        vo.setTotal(0);

        Integer activeYear = activeYear(dimensionId);
        vo.setYear(activeYear);
        if (activeYear == null) {
            // 没有激活年度 ≠ 出错：维度刚建好还没配年度是常态，页面据 year == null 给引导。
            log.debug("测评报表：维度 {} 没有进行中的年度，返回空报表", dimensionId);
            return vo;
        }

        List<Map<String, Object>> agg = jdbc.queryForList(
                "SELECT s.department_id, s.department_name, s.band_name, COUNT(*) AS cnt"
                        + " FROM uf_pa_sheet s"
                        + " JOIN uf_assess_period p ON p.id = s.period_id"
                        + " WHERE s.dimension_id = ? AND p.status = 0 AND s.seal_status = 1"
                        + "   AND s.band_name IS NOT NULL"
                        + " GROUP BY s.department_id, s.department_name, s.band_name",
                dimensionId);

        List<String> axis = bandAxis(dimensionId, agg);
        vo.setBands(zeroFilled(axis));
        fillBandCounts(vo.getBands(), agg);
        vo.setTotal(sumOf(vo.getBands()));
        if (withRows) {
            vo.setRows(deptRows(axis, agg));
        }
        log.debug("测评报表：维度 {} {} 年 mode={}，{} 个部门 / {} 个等级，total={}",
                dimensionId, activeYear, withRows ? "dept" : "band",
                vo.getRows().size(), axis.size(), vo.getTotal());
        return vo;
    }

    /** 该维度当前激活年度；没有返回 null（同一维度至多一个，见 AssessPeriodService） */
    private Integer activeYear(long dimensionId) {
        List<Integer> years = jdbc.queryForList(
                "SELECT year FROM uf_assess_period WHERE dimension_id = ? AND status = 0",
                Integer.class, dimensionId);
        return years.isEmpty() ? null : years.get(0);
    }

    private String dimensionName(long dimensionId) {
        List<String> names = jdbc.queryForList(
                "SELECT dimension_name FROM uf_assess_dimension WHERE id = ?", String.class, dimensionId);
        return names.isEmpty() ? null : names.get(0);
    }

    /**
     * 等级轴：先按配置顺序，再把「有数据但已不在配置里」的等级名补在后面。
     *
     * <p>为什么补：档位配好后不能改（历史报告带的是当时的等级名），
     * 但脏数据或历史重命名可能留下配置里没有的名字。直接丢掉那些行，
     * 报表总数就会小于封存报告数 —— 少掉的正好是没人解释得清的那部分。</p>
     */
    private List<String> bandAxis(long dimensionId, List<Map<String, Object>> agg) {
        List<String> axis = new ArrayList<>(jdbc.queryForList(
                "SELECT band_name FROM uf_pa_band WHERE dimension_id = ?"
                        + " GROUP BY band_name ORDER BY MIN(sort)",
                String.class, dimensionId));
        for (Map<String, Object> r : agg) {
            String name = str(r.get("band_name"));
            if (name != null && !axis.contains(name)) {
                axis.add(name);
            }
        }
        return axis;
    }

    private List<PaReportStatsVO.BandCount> zeroFilled(List<String> axis) {
        List<PaReportStatsVO.BandCount> bands = new ArrayList<>(axis.size());
        for (String name : axis) {
            PaReportStatsVO.BandCount b = new PaReportStatsVO.BandCount();
            b.setName(name);
            b.setCount(0);
            bands.add(b);
        }
        return bands;
    }

    /** 把聚合行的 cnt 摊进等级总览 */
    private void fillBandCounts(List<PaReportStatsVO.BandCount> bands, List<Map<String, Object>> agg) {
        Map<String, Integer> index = new LinkedHashMap<>();
        for (int i = 0; i < bands.size(); i++) {
            index.put(bands.get(i).getName(), i);
        }
        for (Map<String, Object> r : agg) {
            Integer i = index.get(str(r.get("band_name")));
            if (i == null) {
                continue;
            }
            PaReportStatsVO.BandCount b = bands.get(i);
            b.setCount(b.getCount() + intOf(r.get("cnt")));
        }
    }

    /**
     * 部门明细：同一部门的多条聚合行合成一行，{@code counts} 与等级轴同序同长。
     *
     * <p>排序：人数多的部门在前，相同时按部门名 —— 报表第一眼要看到的是「哪里人多」。</p>
     */
    private List<PaReportStatsVO.DeptRow> deptRows(List<String> axis, List<Map<String, Object>> agg) {
        Map<String, Integer> bandIndex = new LinkedHashMap<>();
        for (int i = 0; i < axis.size(); i++) {
            bandIndex.put(axis.get(i), i);
        }
        Map<String, PaReportStatsVO.DeptRow> byDept = new LinkedHashMap<>();
        for (Map<String, Object> r : agg) {
            String deptName = str(r.get("department_name"));
            if (deptName == null || deptName.isBlank()) {
                deptName = NO_DEPT;
            }
            PaReportStatsVO.DeptRow row = byDept.get(deptName);
            if (row == null) {
                row = new PaReportStatsVO.DeptRow();
                row.setDeptId(num(r.get("department_id")));
                row.setDeptName(deptName);
                row.setCounts(new ArrayList<>(java.util.Collections.nCopies(axis.size(), 0)));
                row.setTotal(0);
                byDept.put(deptName, row);
            }
            Integer i = bandIndex.get(str(r.get("band_name")));
            if (i == null) {
                continue;
            }
            int cnt = intOf(r.get("cnt"));
            row.getCounts().set(i, row.getCounts().get(i) + cnt);
            row.setTotal(row.getTotal() + cnt);
        }
        List<PaReportStatsVO.DeptRow> rows = new ArrayList<>(byDept.values());
        rows.sort((a, b) -> {
            int byTotal = Integer.compare(b.getTotal(), a.getTotal());
            return byTotal != 0 ? byTotal : a.getDeptName().compareTo(b.getDeptName());
        });
        return rows;
    }

    private int sumOf(List<PaReportStatsVO.BandCount> bands) {
        int sum = 0;
        for (PaReportStatsVO.BandCount b : bands) {
            sum += b.getCount();
        }
        return sum;
    }

    private static int intOf(Object v) {
        return v instanceof Number n ? n.intValue() : 0;
    }

    private static Long num(Object v) {
        return v instanceof Number n ? n.longValue() : null;
    }

    private static String str(Object v) {
        return v == null ? null : String.valueOf(v);
    }
}
