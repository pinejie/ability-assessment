package com.company.ability.idp.service.vo;

import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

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
        /** 查看者在本计划的角色：1 本人 / 2 上级 / 3 责任人 / 4 HR 等管理角色（决定姓名脱敏与按钮可见性） */
        private Integer viewerRole;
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
        /** 0 未开始 / 1 进行中 / 2 已提交 / 3 已逾期 */
        private Integer status;
        /** 本区间批次任务统计：total / done（status IN 1,3） */
        private Integer taskTotal;
        private Integer taskDone;
        /** 本人复盘（未提交为 null） */
        private ReviewHead selfReview;
        /** 责任人评价列表（未评为空列表） */
        private List<ReviewHead> responsibleReviews;
        /** 本人可对该区间点「复盘」（我是培养对象、区间进行中且尚未提交复盘） */
        private Boolean canSelfReview;
        /** 查看者可对该区间点「评价」（我是责任人且该区间尚未评过；列表行另带 taskId 供提交） */
        private Boolean canEvaluate;
        /** 查看者可对该区间点「评价」时的提交载荷：本人负责的本区间任务 */
        private List<ReviewTaskRow> evaluableTasks;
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
        /** uf_idp_review_period.id */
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
        /** 待评 / 已评：本人（责任人）在该区间是否已提交过评价 */
        private Boolean evaluated;
    }
}
