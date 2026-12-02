package com.company.ability.vo;

import lombok.Data;

import java.util.List;

/**
 * 测评报表（2026-12-02）：维度 × 当前激活年度下的等级分布。
 *
 * <p>口径只有一条，写死在这里，改之前先读：</p>
 * <ul>
 *   <li><b>只统计已确认封存的报告</b>（{@code uf_pa_sheet.seal_status = 1}）。
 *       未封存的是 HR 还没核对完的草稿，混进报表会让各等级人数天天变 ——
 *       报表是给管理层看的结论，不是工作队列，工作队列在「测评报告」页。</li>
 *   <li><b>年度取当前激活的那一个</b>（{@code uf_assess_period.status = 0}），
 *       不给调用方传年度的口子：同一维度同时只有一个激活年度，
 *       让前端自选年度等于允许看历史年度的分布，那是另一张报表的事。</li>
 *   <li><b>等级名不在代码里写死</b>（新手/熟手/能手…是当前配置，不是常量）：
 *       顺序取 {@code uf_pa_band.sort}，名取 {@code band_name}。
 *       岗位之间的档位表各配各的，所以这里按「维度内出现过的档位名」去重后排序。</li>
 * </ul>
 */
@Data
public class PaReportStatsVO {

    /** 维度 id（= 请求头 X-Dimension-Id 落到的那个） */
    private Long dimensionId;

    /** 维度名，页面标题上要用；维度不存在时为 null */
    private String dimensionName;

    /** 当前激活年度；该维度没有激活年度时为 null（前端据此提示「先去年度设置激活一个」） */
    private Integer year;

    /** 参与统计的报告数（= 各等级人数之和） */
    private Integer total;

    /** 等级轴：按 uf_pa_band.sort 排好序，配置了但没人的等级也在列（0 人是有信息量的） */
    private List<BandCount> bands;

    /**
     * 部门明细行；{@code mode=band} 时返回空列表。
     *
     * <p>为什么不拆成两个接口：两种视图读的是同一份 GROUP BY 结果，
     * 拆开只会让「总览说 12 人、明细加起来 11 人」这种不一致有机会发生。</p>
     */
    private List<DeptRow> rows;

    /** 一个等级的人数 */
    @Data
    public static class BandCount {
        private String name;
        private Integer count;
    }

    /** 一个部门 × 各等级的人数；{@code counts} 与 {@link PaReportStatsVO#getBands()} 同序同长 */
    @Data
    public static class DeptRow {
        private Long deptId;
        private String deptName;
        /** 与 bands 一一对应，缺的等级补 0 */
        private List<Integer> counts;
        private Integer total;
    }
}
