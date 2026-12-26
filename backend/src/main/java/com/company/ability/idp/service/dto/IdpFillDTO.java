package com.company.ability.idp.service.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.time.LocalDate;
import java.util.List;

/**
 * IDP 填写流转出入参（接口 4~8，02 文档 §5.1）。
 *
 * <p>草稿 detail 的载体是「明细数组」：双方各提交一份结构相同的行集，
 * 合并时上级可逐行取舍/改写终稿。</p>
 */
public final class IdpFillDTO {

    private IdpFillDTO() {
    }

    /** 接口 4：上级提交第一部分（状态 0→1，仅限 leader 本人） */
    @Data
    public static class Part1Request {

        /** 绩效目标条数不限（2026-12-11 需求：允许任意增删，至少 1 条） */
        @NotEmpty(message = "绩效目标至少 1 条")
        private List<String> goals;

        /** 优先发展能力项（不限数量；能力项只下拉选 uf_pa_item，2026-12-11 起前端不再手填，
         *  itemId=0 + itemName 分支保留兼容历史调用） */
        @NotEmpty(message = "优先发展能力项至少 1 条")
        private List<Part1Item> items;
    }

    @Data
    public static class Part1Item {
        /** uf_pa_item.id；手填能力项传 0 */
        @NotNull(message = "能力项 ID 不能为空")
        private Long itemId;

        /** 来源（Q-4 已定 2026-12-25）：1=测评选择 / 2=手工填写；缺省按 itemId>0?1:2 兼容历史调用 */
        private Integer itemSource;

        /** 手填能力项名（itemSource=2 时必填） */
        private String itemName;

        /** 当前等级快照（接口 15 带出，查不到=「暂无」由上级手选；可空） */
        private String currentLevelName;

        /** 目标等级（名称快照；手填项可空） */
        private String targetLevelName;

        /** 障碍/挑战（能力项级，选填；2026-12-11 从第二部分明细上移） */
        private String barriers;

        /** 需要的支持/资源（能力项级，选填） */
        private String supportNeeded;

        /** 衡量达成方式（能力项级，选填） */
        private String achieveWay;

        /** 回顾节点（能力项级，选填） */
        private String reviewNode;
    }

    /** 草稿明细行（接口 6 入参，也是 detail_json 快照的元素结构） */
    @Data
    public static class DraftItem {

        /** 能力项：来自第一部分的 plan_item（itemId + itemName 快照） */
        @NotNull(message = "能力项 ID 不能为空")
        private Long itemId;

        @NotBlank(message = "能力项名不能为空")
        private String itemName;

        /** 目标等级（随第一部分带出，可改写） */
        private String targetLevelName;

        /** 1 在岗历练 / 2 他人辅导 / 3 课堂学习 */
        @NotNull(message = "培养类别不能为空")
        private Integer category;

        /** 具体行动/学习内容（多行，模板 ①②③ 写法原样保留） */
        @NotBlank(message = "培养内容不能为空")
        private String content;

        @NotBlank(message = "衡量标准不能为空")
        private String measure;

        @NotNull(message = "完成时间不能为空")
        private LocalDate dueDate;

        /** 责任人（至少 1 人，可跨维度） */
        @NotEmpty(message = "责任人至少 1 人")
        private List<Long> ownerIds;

        private String barriers;
        private String supportNeeded;
        private String achieveWay;
        private String reviewNode;
    }

    /** 接口 6：提交草稿 */
    @Data
    public static class DraftRequest {
        @NotEmpty(message = "明细至少 1 行")
        private List<DraftItem> items;
    }

    /**
     * 接口 6 附加：按能力项暂存（2026-12-19「保存本项」）。
     *
     * <p>半成品也允许：items 里的 DraftItem 字段不做必填校验（不加 @Valid 级联），
     * itemId/itemName/targetLevelName 以计划里该能力项的快照为准（服务端覆盖）。</p>
     */
    @Data
    public static class DraftCacheRequest {
        @NotNull(message = "能力项 ID 不能为空")
        private Long itemId;

        @NotEmpty(message = "暂存行至少 1 条")
        private List<DraftItem> items;
    }

    /** 接口 7 附加：驳回（merging → both_filling，理由必填） */
    @Data
    public static class RejectRequest {
        @NotBlank(message = "驳回理由必填")
        private String reason;
    }

    /** 接口 8：合并终稿行（上级可改写双方草稿的任意内容） */
    @Data
    public static class MergeItem {
        @NotNull(message = "能力项 ID 不能为空")
        private Long itemId;

        @NotBlank(message = "能力项名不能为空")
        private String itemName;

        private String targetLevelName;

        @NotNull(message = "培养类别不能为空")
        private Integer category;

        @NotBlank(message = "培养内容不能为空")
        private String content;

        @NotBlank(message = "衡量标准不能为空")
        private String measure;

        @NotNull(message = "完成时间不能为空")
        private LocalDate dueDate;

        @NotEmpty(message = "责任人至少 1 人")
        private List<Long> ownerIds;

        private String barriers;
        private String supportNeeded;
        private String achieveWay;
        private String reviewNode;
    }

    /** 接口 8：提交合并终稿（merging → executing，生成明细 + 区间①批次） */
    @Data
    public static class MergeRequest {
        @NotEmpty(message = "终稿明细至少 1 行")
        private List<MergeItem> items;

        /** 未采用的行（留痕：itemName+类别），可空 */
        private List<MergeItem> droppedItems;
    }
}
