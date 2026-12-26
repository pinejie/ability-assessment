package com.company.ability.idp.service.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * IDP 计划展示对象（接口 2/3）。
 */
public final class IdpPlanVO {

    private IdpPlanVO() {
    }

    /** 列表行 */
    @Data
    public static class Row {
        private Long id;
        private String planName;
        private Long resourceId;
        private String resourceName;
        private Long leaderResourceId;
        private String leaderName;
        private String departmentName;
        private String postName;
        /** 1 年度 / 2 季度 / 3 自定义 */
        private Integer periodType;
        private Integer periodYear;
        private Integer periodNo;
        private LocalDate periodStart;
        private LocalDate periodEnd;
        /** 1 按月 / 2 按周 / 3 自定义 */
        private Integer reviewStrategy;
        /** 0 待上级填写 / 1 双方填写中 / 2 待合并 / 3 执行中 / 4 已结束 / 5 已作废 */
        private Integer status;
        private Integer totalPeriodCount;
        private Integer donePeriodCount;
        private BigDecimal totalProgress;
        private LocalDate currentPeriodEnd;
        /** 调岗待处理 / 上级离职待处理 / 责任人含离职（F9 橙标；第一批先留结构，标记由第四批定时任务写） */
        private String pendingFlag;
        /** 1 周期到 / 2 提前完成 / 3 手动 / 4 离职终止 */
        private Integer endType;
        private LocalDateTime createTime;
    }

    /** 详情（接口 3） */
    @Data
    public static class Detail {
        private Long id;
        private String planName;
        private Long dimensionId;
        private Long resourceId;
        private String resourceName;
        private Long leaderResourceId;
        private String leaderName;
        private Long departmentId;
        private String departmentName;
        private Long postId;
        private String postName;
        private Integer periodType;
        private Integer periodYear;
        private Integer periodNo;
        private LocalDate periodStart;
        private LocalDate periodEnd;
        private Integer reviewStrategy;
        private Integer status;
        private Integer totalPeriodCount;
        private Integer donePeriodCount;
        private BigDecimal totalProgress;
        private Integer endType;
        private String endReason;
        private LocalDateTime mergedTime;
        private LocalDateTime finishTime;
        private String createByName;
        private LocalDateTime createTime;
        private String remark;

        private List<GoalRow> goals;
        private List<PlanItemRow> planItems;
        /** 执行中才有（合并生成） */
        private List<DetailRow> details;
        /** 时间线（全程留痕） */
        private List<LogRow> logs;
        /** 复盘区间列表（发起时已生成，执行前也可展示——灯带旁的区间表） */
        private List<PeriodRow> periods;
        /** 双方草稿快照（状态 ≥1 时有数据；进度监控「双方填写」节点展示用） */
        private List<DraftSnapshot> drafts;
    }

    /** 草稿快照（uf_idp_draft 整份 detail_json 反序列化；合并后行保留不删，历史可回放） */
    @Data
    public static class DraftSnapshot {
        /** 1 本人 / 2 上级 */
        private Integer authorRole;
        private Long authorResourceId;
        private String authorName;
        private LocalDateTime submitTime;
        private List<DetailRow> items;
    }

    @Data
    public static class GoalRow {
        private Integer sort;
        private String content;
    }

    @Data
    public static class PlanItemRow {
        private Long id;
        private Integer sort;
        private Long itemId;
        private String itemName;
        /** 来源（Q-4 已定 2026-12-25）：1=测评选择 / 2=手工填写（前端「手填」徽标用） */
        private Integer itemSource;
        private String currentLevelName;
        private String targetLevelName;
        /** 能力模型类别名快照（uf_pa_item → uf_pa_category，第二步页面按大类分块用；查不到=null） */
        private String categoryName;
        /** 能力项级扩展：障碍/支持/达成方式/回顾节点（2026-12-11 从第二部分明细上移） */
        private String barriers;
        private String supportNeeded;
        private String achieveWay;
        private String reviewNode;
    }

    /** 执行中明细档案行（T5；状态为批次侧汇合的展示标记） */
    @Data
    public static class DetailRow {
        private Long id;
        private Long itemId;
        private String itemName;
        private String targetLevelName;
        /** 1 在岗历练 / 2 他人辅导 / 3 课堂学习 */
        private Integer category;
        private String content;
        private String measure;
        private LocalDate dueDate;
        /** 尾逗号 JSON [123,456,] */
        private String ownerIds;
        private List<OwnerRef> owners;
        private String barriers;
        private String supportNeeded;
        private String achieveWay;
        private String reviewNode;
        private Integer status;
        /** 实际完成日期（复盘标完成落库；未完成 null） */
        private LocalDate finishDate;
        /** 1 已采纳 / 0 合并时未采用（仅档案留痕）；存量行默认 1 */
        private Integer adopted;
        private Integer sort;
    }

    /** 责任人姓名引用（owner_ids 解析后 join HrmResource） */
    @Data
    public static class OwnerRef {
        private Long resourceId;
        private String name;
    }

    @Data
    public static class LogRow {
        private Long id;
        private String action;
        private Long actorId;
        private String actorName;
        private String detail;
        private LocalDateTime createTime;
    }

    /** 复盘区间行（T7；两态模型：status 0 未复盘/1 已复盘） */
    @Data
    public static class PeriodRow {
        private Long id;
        private Integer periodNo;
        private LocalDate periodStart;
        private LocalDate periodEnd;
        private LocalDate reviewDeadline;
        private Integer status;
        /** 逾期标记：NULL=从未提交过（读侧实时算）；0/1=提交时判定 */
        private Integer overdue;
        /** 是否当前复盘节点（后端日期+状态实时算，与复盘接口同一算法） */
        private Boolean isCurrent;
        /** 本区间批次任务统计（执行后才有） */
        private Integer taskTotal;
        private Integer taskDone;
    }
}
