package com.company.ability.idp.service.vo;

import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * IDP 填写流转展示对象（接口 5/7）。
 */
public final class IdpFillVO {

    private IdpFillVO() {
    }

    /** 接口 5：本人视角的填写页数据（只返回自己的草稿——互不可见 Q1） */
    @Data
    public static class MyDraft {
        private Long planId;
        /** 1 本人 / 2 上级 */
        private Integer authorRole;
        /** null = 还没提交过（可编辑新填）；非 null = 已提交（撤回后同样可再编辑） */
        private LocalDateTime submitTime;
        /** 当前能否撤回重编（2027-01 用户定：合并生效前=状态 1/2 可撤回，不限次数；终稿后 false） */
        private Boolean canWithdraw;
        /** 本方草稿明细（未提交过为空列表） */
        private List<DraftItemRow> items;
        /** 能力项级暂存（接口 6 附加，2026-12-19）：每个能力项一条，前端回填优先于草稿 */
        private List<DraftCacheGroup> caches;
        /** 填写基础信息：能力项清单来自第一部分（双方共用） */
        private List<IdpPlanVO.PlanItemRow> planItems;
        /** 计划当前状态（前端判断能不能填） */
        private Integer planStatus;
        /** 计划周期边界（前端把完成时间选择器禁选周期外日期用，2026-12-17） */
        private LocalDate periodStart;
        private LocalDate periodEnd;
        /** 页头基础信息（2026-12-16 体验补：填写时看得见给谁填） */
        private String planName;
        private String resourceName;
        private String leaderName;
        private String departmentName;
        private String postName;
    }

    /** 能力项级暂存（uf_idp_draft_cache 一行：能力项 + 该能力项的行数据 + 保存时间） */
    @Data
    public static class DraftCacheGroup {
        private Long itemId;
        private LocalDateTime updateTime;
        private List<DraftItemRow> items;
    }

    /** 草稿明细行（detail_json 反序列化后的元素） */
    @Data
    public static class DraftItemRow {
        private Long itemId;
        private String itemName;
        private String targetLevelName;
        /** 1 在岗历练 / 2 他人辅导 / 3 课堂学习 */
        private Integer category;
        private String content;
        private String measure;
        private LocalDate dueDate;
        /** 尾逗号格式 [123,456,] */
        private String ownerIds;
        private List<IdpPlanVO.OwnerRef> owners;
        private String barriers;
        private String supportNeeded;
        private String achieveWay;
        private String reviewNode;
    }

    /** 接口 7：合并页对比视图（双方草稿 + 可编辑的终稿基底） */
    @Data
    public static class MergeView {
        private Long planId;
        private Integer planStatus;
        private LocalDateTime selfSubmitTime;
        private LocalDateTime leaderSubmitTime;
        /** 本人草稿（detail_json 反序列化） */
        private List<DraftItemRow> selfItems;
        /** 上级草稿 */
        private List<DraftItemRow> leaderItems;
        /** 终稿编辑区基底：默认=两份草稿的并集（上级可增删改） */
        private List<DraftItemRow> mergedItems;
        /** 能力项级扩展（第一部分存的能力项行，合并终稿按 itemId 对齐带入） */
        private List<IdpPlanVO.PlanItemRow> planItems;
        /** 计划周期边界（合并页完成时间选择器禁选周期外日期用，2026-12-17） */
        private LocalDate periodStart;
        private LocalDate periodEnd;
        /** 页头基础信息（2026-12-16 体验补：合并时看得见给谁合并） */
        private String planName;
        private String resourceName;
        private String leaderName;
        private String departmentName;
        private String postName;
    }
}
