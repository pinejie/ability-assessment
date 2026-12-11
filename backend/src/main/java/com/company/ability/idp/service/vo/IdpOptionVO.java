package com.company.ability.idp.service.vo;

import lombok.Data;

import java.util.List;

/**
 * IDP 选项展示对象（接口 15/16/17）。
 */
public final class IdpOptionVO {

    private IdpOptionVO() {
    }

    /** 接口 15 返回：人员岗位信息 + 能力项候选（可能为空=未配模型，手填） */
    @Data
    public static class PaItemsResult {
        private Long resourceId;
        private String resourceName;
        private Long departmentId;
        private String departmentName;
        /** 泛微岗位 id（HrmResource.jobtitle） */
        private Long postId;
        private String postName;
        /** 直接上级（HrmResource.managerid，2026-12-10 带出）：发起弹窗自动预填、可改 */
        private Long leaderResourceId;
        private String leaderName;
        /** 直接上级缺组织关系时的提示（可直接展示），leaderResourceId 非空时为 null */
        private String leaderMessage;
        /** 匹配到的 uf_pa_post.id；null = 未配能力模型（候选空，手填） */
        private Long paPostId;
        private List<ItemRow> items;
    }

    @Data
    public static class ItemRow {
        private Long itemId;
        private String itemName;
        private String definition;
        private Long categoryId;
        private String categoryName;
        /** 当前等级（按人最近一次已出分测评；查不到 = null，页面显示「暂无」） */
        private String currentLevelName;
        /** 等级候选（uf_pa_item_level 按 sort 升序） */
        private List<LevelRow> levels;
    }

    @Data
    public static class LevelRow {
        private Long levelId;
        private String levelName;
        /** 分值（刻度下界，供前端展示与手填参照） */
        private java.math.BigDecimal score;
        private Integer sort;
    }

    /** 接口 17：发起选人行 */
    @Data
    public static class CandidateRow {
        private Long resourceId;
        private String name;
        private Long departmentId;
        private String departmentName;
        /** 泛微岗位 id（jobtitle） */
        private Long postId;
        private String postName;
        private Long managerId;
        private String managerName;
    }
}
