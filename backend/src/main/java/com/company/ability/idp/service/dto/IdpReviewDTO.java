package com.company.ability.idp.service.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * IDP 复盘/评价入参（接口 12/14，02 文档 §5.1）。
 *
 * <p>接口 12（本人区间复盘）：items 必须覆盖当前区间批次任务的每一条（逐条填），
 * result 只允许两态 0 进行中 / 1 完成——已逾期/逾期完成由服务层按日期判定，不由人选（Q9）。</p>
 *
 * <p>接口 14（责任人区间评价）：评价可空（comment 不填）；「整条不评」= 不调本接口，
 * 不插行即「没评」（T8 口径，不做强制闭环）。按评价触发批次提交（sql/84）——
 * 一个批次一轮评价，评过的任务在批次内只读，跨批次（新触发）可再评。</p>
 */
public final class IdpReviewDTO {

    private IdpReviewDTO() {
    }

    /** 接口 12：本人区间复盘 */
    @Data
    public static class SelfReviewRequest {
        @NotNull(message = "复盘区间不能为空")
        private Long periodId;
        /** 整体总结（可空） */
        private String content;
        @NotEmpty(message = "请逐条填写本区间批次任务")
        private List<SelfReviewItem> items;
    }

    @Data
    public static class SelfReviewItem {
        @NotNull(message = "任务 ID 不能为空")
        private Long taskId;
        /** 0 进行中 / 1 完成（两态；逾期态由服务层按日期判定） */
        @NotNull(message = "完成状态不能为空（0 进行中 / 1 完成）")
        private Integer result;
        /** 说明（可空） */
        @Size(max = 500, message = "说明不能超过 500 字")
        private String comment;
    }

    /** 接口 14：责任人区间评价（按触发批次提交，sql/84） */
    @Data
    public static class ResponsibleReviewRequest {
        @NotNull(message = "计划不能为空")
        private Long planId;
        /** 评价触发批次（一次触发=一轮评价） */
        @NotNull(message = "复盘确认批次不能为空")
        private Long triggerId;
        @NotEmpty(message = "确认明细不能为空（整条不评请直接不提交）")
        private List<ResponsibleReviewItem> items;
    }

    @Data
    public static class ResponsibleReviewItem {
        @NotNull(message = "任务 ID 不能为空")
        private Long taskId;
        /** 评价（可空） */
        @Size(max = 500, message = "确认内容不能超过 500 字")
        private String comment;
    }

    /** 忽略评价待办（sql/84）：按人按批次持久，新触发不受影响 */
    @Data
    public static class IgnoreEvalRequest {
        @NotNull(message = "计划不能为空")
        private Long planId;
        @NotNull(message = "复盘确认批次不能为空")
        private Long triggerId;
    }
}
