package com.company.ability.idp.service.vo;

import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * IDP 复盘/评价读模型（接口 11/12/13，02 文档 §5.1）。
 */
public final class IdpReviewVO {

    private IdpReviewVO() {
    }

    /** 接口 11：复盘记录（按区间分组，含责任人评价） */
    @Data
    public static class ReviewsView {
        private Long planId;
        /** 查看者在本计划的角色：1 本人 / 2 上级 / 3 责任人 / 4 HR 等管理角色（决定按钮可见性） */
        private Integer viewerRole;
        /** 本次请求是否按「我的发展」口径脱敏责任人姓名（2026-12-15：仅该入口的本人视角脱敏） */
        private Boolean maskSelf;
        private List<PeriodReviews> periods;
    }

    /** 一个区间的复盘/评价 + 批次任务统计 */
    @Data
    public static class PeriodReviews {
        /** uf_idp_review_period.id */
        private Long periodId;
        private Integer periodNo;
        private LocalDate periodStart;
        private LocalDate periodEnd;
        private LocalDate reviewDeadline;
        /** 0 未复盘 / 1 已复盘（2026-12-15 两态模型，见 sql/82） */
        private Integer status;
        /** 逾期标记：1 已逾期 / 0 未逾期；从未提交的区间无落库值，读侧按今天 vs 复盘截止实时算 */
        private Integer overdue;
        /** 是否当前复盘节点（日期+状态实时算出的唯一答案；已复盘/无执行中计划为 false） */
        private Boolean isCurrent;
        /** 本区间批次任务统计：total / done（status IN 1,3） */
        private Integer taskTotal;
        private Integer taskDone;
        /** 本人复盘（未提交为 null） */
        private ReviewHead selfReview;
        /** 责任人评价列表（未评为空列表） */
        private List<ReviewHead> responsibleReviews;
        /** 本人可对该区间点「复盘」（我是培养对象且该区间尚未提交复盘；任意未复盘区间均可，不限当前节点） */
        private Boolean canSelfReview;
        /** 查看者可对该区间点「评价」（我是责任人、该区间已复盘且本人尚未评过） */
        private Boolean canEvaluate;
        /** 该区间开放的评价触发批次（sql/84；提交评价时回传 triggerId） */
        private Long triggerId;
        /** 查看者可对该区间点「评价」时的提交载荷：本人负责的本区间任务 */
        private List<ReviewTaskRow> evaluableTasks;
        /** 本区间批次任务快照全量（执行跟踪块状展示用） */
        private List<TrackTaskRow> trackTasks;
    }

    /** 执行跟踪展示用：任务全量快照 + 复盘填写（生成时快照不可变，读侧直接透出） */
    @Data
    public static class TrackTaskRow {
        private Long taskId;
        /** 能力项 */
        private String itemName;
        /** 培养类别：1 在岗历练 / 2 他人辅导 / 3 课堂学习 */
        private Integer category;
        /** 具体内容 */
        private String content;
        /** 衡量标准 */
        private String measure;
        /** 计划完成时间 */
        private LocalDate planDueDate;
        /** 责任人姓名列表 */
        private List<String> owners;
        /** 0 进行中 / 1 已完成 / 2 已逾期 / 3 逾期完成 */
        private Integer status;
        private LocalDate finishDate;
        /** 本人复盘该任务：0/1 + 备注（未复盘为 null） */
        private Integer selfResult;
        private String selfComment;
        /** 责任人评价该任务的备注（reviewId → comment；未评为空 map） */
        private Map<Long, String> responsibleComments;
    }

    /** 一条复盘/评价头 + 逐任务行 */
    @Data
    public static class ReviewHead {
        private Long reviewId;
        private Long reviewerId;
        private String reviewerName;
        /** 脱敏后的展示名：查看者无权知道真名时为「责任人1/责任人2」（本人=真名，仅填给本人展示） */
        private String displayName;
        /** 1 本人复盘 / 2 责任人评价 */
        private Integer reviewerRole;
        private String content;
        private LocalDateTime submitTime;
        private List<ReviewItemRow> items;
    }

    @Data
    public static class ReviewItemRow {
        private Long taskId;
        /** 本人原始填写 0/1（责任人评价行为 null） */
        private Integer result;
        private String comment;
    }

    /** 接口 12 前置：当前区间的批次任务清单（复盘填写页数据） */
    @Data
    public static class ReviewFillView {
        private Long planId;
        private Long periodId;
        private Integer periodNo;
        private LocalDate periodStart;
        private LocalDate periodEnd;
        private LocalDate reviewDeadline;
        private Integer periodStatus;
        private List<ReviewTaskRow> tasks;
        /** 已提交则只能看不能改（提交后不可改，§3.3） */
        private Boolean submitted;
    }

    @Data
    public static class ReviewTaskRow {
        private Long taskId;
        private Long detailId;
        private String itemName;
        private Integer category;
        private String content;
        private String measure;
        /** 0 进行中 / 1 已完成 / 2 已逾期 / 3 逾期完成 */
        private Integer status;
        private LocalDate planDueDate;
        private LocalDate finishDate;
    }

    /** 接口 13：我负责的任务（跨计划，按 owner_ids 路由） */
    @Data
    public static class ResponsibleTaskRow {
        private Long taskId;
        private Long planId;
        private String planName;
        /** 培养对象 */
        private Long resourceId;
        private String resourceName;
        /** 评价触发批次（sql/84）：一个批次开一轮评价，同批任务一次评完 */
        private Long triggerId;
        /** 批次评价方式：1 每次复盘 / 2 复盘结束后评价 */
        private Integer evalMode;
        /** uf_idp_review_period.id（批次的展示区间：模式1=触发区间 / 模式2=末区间） */
        private Long periodId;
        private Integer periodNo;
        private LocalDate periodStart;
        private LocalDate periodEnd;
        private String itemName;
        private Integer category;
        private String content;
        private String measure;
        private LocalDate planDueDate;
        private LocalDate finishDate;
        /** 0 进行中 / 1 已完成 / 2 已逾期 / 3 逾期完成 */
        private Integer status;
        /** 待评 / 已评：本人（责任人）在该触发批次是否已评过该任务 */
        private Boolean evaluated;
        /** 已评时本人当时的评语（只读展示；未评为 null） */
        private String myComment;
    }
}
