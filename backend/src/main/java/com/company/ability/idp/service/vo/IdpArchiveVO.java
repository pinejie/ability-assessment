package com.company.ability.idp.service.vo;

import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * IDP 计划归档总览（2026-12-17）。
 *
 * <p>计划结束（状态 4）= 流程归档：把散在四张表的执行痕迹收敛成
 * 「承诺 → 结果 → 过程 → 收尾」四层，一次读出。全部实时算（已封存的数据不再变化，
 * 不落新表不存快照）；未结束计划不给归档（40902）。</p>
 */
public final class IdpArchiveVO {

    private IdpArchiveVO() {
    }

    /** 归档总览（只读，四角色可见性沿用详情口径） */
    @Data
    public static class View {
        private Long planId;
        private String planName;
        /** 培养对象/上级（姓名快照） */
        private String resourceName;
        private String leaderName;
        private String departmentName;
        private String postName;
        /** 计划周期 */
        private LocalDate periodStart;
        private LocalDate periodEnd;
        /** 复盘策略名（按月/按周/自定义） */
        private String reviewStrategyName;

        // ---- 收尾层 ----
        /** 结束方式：1 周期到 / 2 提前完成 / 3 手动 / 4 离职终止 */
        private Integer endType;
        /** 手动结束/离职终止时 HR 留的原因；自动结束为 null */
        private String endReason;
        private LocalDateTime finishTime;

        // ---- 承诺层 ----
        private List<GoalRow> goals;
        private List<ItemRow> items;
        private List<DetailRow> details;

        // ---- 结果层（明细行 → 最终任务状态） ----
        /** 明细最终状态统计：各键的行数（未采用行不计入） */
        private int doneCount;
        private int doneLateCount;
        private int overdueCount;
        private int openCount;

        // ---- 过程层 ----
        private int periodTotal;
        private int periodReviewed;
        private int periodOverdue;
        /** 本人末次复盘的整体总结（没复盘过为 null） */
        private String lastSelfSummary;
        /** 责任人评价摘录（上级/HR 视角给全部；本人视角不给——与复盘记录口径一致） */
        private List<OwnerQuoteRow> ownerQuotes;
    }

    /** 绩效目标行 */
    @Data
    public static class GoalRow {
        private Integer sort;
        private String content;
    }

    /** 能力项行（当前 → 目标） */
    @Data
    public static class ItemRow {
        private String itemName;
        /** 当前等级快照（可能为 null = 暂无） */
        private String currentLevelName;
        private String targetLevelName;
    }

    /** 明细行（承诺原样）+ 最终任务状态（结果层） */
    @Data
    public static class DetailRow {
        private Long detailId;
        private String itemName;
        /** 1 在岗历练 / 2 他人辅导 / 3 课堂学习 */
        private Integer category;
        private String content;
        private String measure;
        private LocalDate dueDate;
        private List<String> owners;
        /** 1 已采纳 / 0 合并时未采用（仅档案留痕） */
        private Integer adopted;
        /** 最终任务状态：0 进行中 / 1 已完成 / 2 已逾期 / 3 逾期完成；未采用行恒 null */
        private Integer finalStatus;
        /** 实际完成日期（标完成时写入；未完成为 null） */
        private LocalDate finishDate;
        /** 末次本人复盘对该明细的备注（没复盘过为 null） */
        private String lastSelfComment;
    }

    /** 责任人评价摘录（一次评价一条） */
    @Data
    public static class OwnerQuoteRow {
        private String ownerName;
        private LocalDateTime submitTime;
        /** 逐任务留言（只收非空行） */
        private List<String> comments;
    }
}
