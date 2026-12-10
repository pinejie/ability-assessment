package com.company.ability.idp.service.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.time.LocalDate;
import java.util.List;

/**
 * IDP 计划出入参（接口 1/2/9/10，02 文档 §5.1）。
 */
public final class IdpPlanDTO {

    private IdpPlanDTO() {
    }

    /** 接口 1：HR 发起 */
    @Data
    public static class CreateRequest {

        @NotNull(message = "培养对象不能为空")
        private Long resourceId;

        /** 1 年度 / 2 季度 / 3 自定义 */
        @NotNull(message = "周期类型不能为空")
        private Integer periodType;

        /** 年度（periodType=1 必填） */
        private Integer periodYear;

        /** 季度序号 1-4（periodType=2 必填） */
        private Integer periodNo;

        /** 周期起止（periodType=3 必填） */
        private LocalDate periodStart;

        private LocalDate periodEnd;

        /** 复盘策略：1 按月 / 2 按周 / 3 自定义 */
        @NotNull(message = "复盘策略不能为空")
        private Integer reviewStrategy;

        /**
         * 复盘区间：按月/按周传勾选的月份号/周次号，自定义传逐区间起止日
         * （允许跳选留空窗，§3.4 v0.2.2）。按月/按周必填；自定义必填且非空。
         */
        private List<Integer> monthNos;

        private List<Integer> weekNos;

        private List<IntervalDTO> intervals;

        /** 直接上级：不传则按 HrmResource.managerid 快照 */
        private Long leaderResourceId;

        /** 发起说明（可选，随通知展示给上级/本人） */
        private String remark;
    }

    /** 自定义区间（起止日期） */
    @Data
    public static class IntervalDTO {
        @NotNull(message = "区间起始日期不能为空")
        private LocalDate start;
        @NotNull(message = "区间截止日期不能为空")
        private LocalDate end;
    }

    /** 接口 2 列表查询：scope=mine|subordinate|all（all 仅 HR/管理员） */
    @Data
    public static class ListQuery {
        /** mine / subordinate / all */
        private String scope;
        private Long departmentId;
        private Integer status;
        private Integer periodYear;
        /** 1 起 */
        private Integer pageNum = 1;
        /** 10，上限 100 */
        private Integer pageSize = 10;
    }

    /** 接口 9：手动提前结束（F11：只改状态，不重算进度） */
    @Data
    public static class FinishRequest {
        @NotBlank(message = "结束原因必填")
        private String reason;
    }

    /** 接口 10：作废 */
    @Data
    public static class VoidRequest {
        @NotBlank(message = "作废原因必填")
        private String reason;
    }

    /** F9 催办：留言可选（空则用默认文案），不带 token —— 落点是既有页面 */
    @Data
    public static class UrgeRequest {
        private String message;
    }
}
