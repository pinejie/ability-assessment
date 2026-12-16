package com.company.ability.idp.service.vo;

import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * IDP 个人工作台展示对象（我的发展页：待办 + 两个列表 + 有无下属）。
 */
public final class IdpTodoVO {

    private IdpTodoVO() {
    }

    /** 待办类型（与消息提醒一一对应：提醒发过 = 待办在；事情办完 = 待办消失） */
    public static final int T_FILL_PART1 = 1;      // 上级：填第一部分（状态 0）
    public static final int T_FILL_DRAFT = 2;      // 本人或上级：填行动计划（状态 1，本轮自己没交）
    public static final int T_MERGE = 3;           // 上级：合并终稿（状态 2）
    public static final int T_REVIEW = 4;          // 本人：区间复盘（执行中，当前区间未提交）
    public static final int T_EVALUATE = 5;        // 责任人：任务评价（区间开放且未评）

    /** 待办行 */
    @Data
    public static class TodoRow {
        /** T_FILL_PART1 ~ T_EVALUATE */
        private Integer type;
        /** 类型名（填写/合并/复盘/评价），前端徽标用 */
        private String typeName;
        private Long planId;
        private String planName;
        /** 关系：本人计划 / 下属 计划 */
        private Long resourceId;
        private String resourceName;
        /** 一句话描述（页面上直接展示） */
        private String summary;
        /** 额外信息（区间号 / 待评任务数） */
        private Integer periodNo;
        private Integer taskCount;
        /** 评价类待办的触发批次（一次触发一条待办；忽略/进评价页都按它定位） */
        private Long triggerId;
        /** 该待办的触发/提醒时间（近似：状态流转时间；评价用复盘截止） */
        private LocalDate dueDate;
    }

    /** 汇总（/idp/my 一次带回） */
    @Data
    public static class MyView {
        private List<TodoRow> todos;
        private List<IdpPlanVO.Row> myPlans;
        private List<IdpPlanVO.Row> subPlans;
    }
}
