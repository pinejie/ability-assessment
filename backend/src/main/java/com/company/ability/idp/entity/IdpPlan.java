package com.company.ability.idp.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * IDP 计划主表。
 *
 * <p>状态机 7 态见 02 文档 §3.1：0 待上级填写 / 1 双方填写中 / 2 待合并 /
 * 3 执行中 / 4 已结束 / 5 已作废（作废≠结束，不入 end_type）。</p>
 *
 * <p>总进度 = 已完成复盘区间数 ÷ 总区间数（区间制）；区间允许跳选（v0.2.2），
 * {@code totalPeriodCount} 即实际生成区间数。</p>
 *
 * <p>{@code planName} 由服务层按周期类型三模板生成（Q7），不带岗位名。</p>
 */
@Data
@TableName("uf_idp_plan")
public class IdpPlan {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属维度（类租户），插入时由租户拦截器自动填充 */
    private Long dimensionId;

    /** 培养对象（限本维度人员，服务层校验） */
    private Long resourceId;

    /** 直接上级（发起时快照 HrmResource.managerid，HR 发起时可改） */
    private Long leaderResourceId;

    private Long departmentId;

    /** 部门名快照 */
    private String departmentName;

    /** 泛微岗位 id（jobtitle） */
    private Long postId;

    /** 泛微岗位名快照（Q-1：岗位=泛微） */
    private String postName;

    /** 系统生成三模板（年度/季度/自定义），HR 无输入框 */
    private String planName;

    /** 1 年度 / 2 季度 / 3 自定义 */
    private Integer periodType;

    /** 年度/季度用；自定义为 null */
    private Integer periodYear;

    /** 季度序号 1-4；年度/自定义为 null */
    private Integer periodNo;

    private LocalDate periodStart;

    private LocalDate periodEnd;

    /** 复盘策略：1 按月 / 2 按周 / 3 自定义（区间允许跳选） */
    private Integer reviewStrategy;

    /** 0 待上级填写 / 1 双方填写中 / 2 待合并 / 3 执行中 / 4 已结束 / 5 已作废 */
    private Integer status;

    /** 总区间数（=实际勾选/填写区间数，允许跳选） */
    private Integer totalPeriodCount;

    /** 已验收区间数 */
    private Integer donePeriodCount;

    /** done/total*100 */
    private BigDecimal totalProgress;

    /** 当前进行中的区间（展示与提醒判断） */
    private Long currentPeriodId;

    /** 已发过提醒的区间序号（S1 幂等标记） */
    private Integer remindPeriodNo;

    /** 责任人评价方式：1 每次复盘 / 2 复盘结束后评价（2026-12-17，sql/84，默认 1） */
    private Integer evalMode;

    /** 1 周期到（末区间验收完成）/ 2 提前完成 / 3 手动 / 4 离职终止 */
    private Integer endType;

    /** 手动结束必填 */
    private String endReason;

    private LocalDateTime mergedTime;

    private LocalDateTime finishTime;

    /** 发起 HR */
    private Long createBy;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    /** 软删（回收站）：0 正常 / 1 已入回收站（2026-12-16） */
    private Integer deleted;

    /** 入回收站时间 */
    private LocalDateTime deletedTime;
}
