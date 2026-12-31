package com.company.ability.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 任务管理与撤回请求体。
 * 方案：project/能力测评/15-评价网页化改造方案.md §7.1、§8.6.3
 */
public class PaTaskOpDTO {

    /**
     * 撤回请求（§7.1）。
     *
     * reason 必填且 5–200 字：它会被原样写进消息正文发给已提交的评价人（§8.6.2、§8.6.3），
     * 不是内部备注。长度与前端双重校验，防止出现「撤回原因：」后空白。
     */
    @Data
    public static class VoidRequest {
        @NotBlank(message = "撤回原因不能为空")
        @Size(min = 5, max = 200, message = "撤回原因需 5-200 字")
        private String reason;

        /** 任务已完成（status=2）时必须显式传 true，避免误撤回已出分任务（§4.3.3） */
        private Boolean force;
    }

    /**
     * 单人作废重评请求（2026-12-05）。
     *
     * 与任务级撤回的 {@link VoidRequest} 同一套 reason 约束：会原样写进消息正文
     * 发给该评价人本人，不是内部备注。
     */
    @Data
    public static class RaterVoidRequest {
        @NotBlank(message = "作废原因不能为空")
        @Size(min = 5, max = 200, message = "作废原因需 5-200 字")
        private String reason;
    }

    /** 催办请求：不传则推全部未提交者 */
    @Data
    public static class RemindRequest {
        /** 指定只催某几人（可选）；为空则催全部未提交者 */
        private java.util.List<Long> raterResourceIds;
    }

    /**
     * 补加 360 测评人请求（2026-12-05）。
     *
     * <p>与发起时同一套「按项指派」语义：一个人一条链接，被指派几项就评几项。
     * itemIds 必须至少 1 项 —— 一个哪项都不评的人加进来没法填任何东西，纯属误操作。</p>
     */
    @Data
    public static class RaterAddRequest {
        @NotNull(message = "评价人不能为空")
        private Long resourceId;

        /** 指派给他的 360 能力项；必须至少 1 项且都属于该岗位已启用的 360 项 */
        @NotEmpty(message = "请至少勾选 1 个能力项")
        private java.util.List<Long> itemIds;
    }

    /** 任务列表查询条件 */
    @Data
    public static class TaskQuery {
        @Min(value = 1, message = "页码从 1 开始")
        private Integer page = 1;
        @Min(value = 1, message = "每页至少 1 条")
        @Max(value = 200, message = "每页最多 200 条")
        private Integer size = 20;
        private Integer year;
        private Integer status;
        private Long departmentId;
        /** 被测人姓名/工号模糊匹配 */
        private String keyword;
        /** 被测人精确过滤（2026-12-29，人员自动补全点选用）；与 keyword 同时传时 AND 叠加 */
        private Long resourceId;
    }

    /**
     * 待办催办查询条件（2027-01）。
     *
     * <p>departmentId / subcompanyId 二选一：部门节点精确匹配人的 departmentid，
     * 公司节点按分部子树展开匹配（子树在 Java 内存里算，全库部门百级、量小）。
     * 都不传 = 全量。</p>
     */
    @Data
    public static class PendingUrgeQuery {
        /** 部门节点：精确匹配 HrmResource.departmentid */
        private Long departmentId;
        /** 公司节点：按 HrmSubCompany 子树展开后匹配 */
        private Long subcompanyId;
    }
}
