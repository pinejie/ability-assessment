package com.company.ability.idp.service.vo;

import lombok.Data;

/**
 * 计划发起页展示对象（2026-12-22 新增）：泛微侧「新入职 + HR 勾选要培养」人员列表。
 */
public final class IdpPlanInitiateVO {

    private IdpPlanInitiateVO() {
    }

    /** 待发起列表行：公司 / 部门 / 岗位 / 姓名（操作列由前端按行渲染「计划发起」） */
    @Data
    public static class CandidateRow {
        private Long resourceId;
        private String name;
        private String companyName;
        private String departmentName;
        private String postName;
    }
}
