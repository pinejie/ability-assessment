package com.company.ability.idp.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;

/**
 * IDP 复盘区间（HR 发起时按策略一次性生成全部区间行；区间集合由勾选/填写确定，
 * 允许跳选留空窗（v0.2.2），不可事后增删改）。
 */
@Data
@TableName("uf_idp_review_period")
public class IdpReviewPeriod {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long dimensionId;

    private Long planId;

    /** 区间序号 1..N（跳选后不连续月份/周次仍按生成顺序编号） */
    private Integer periodNo;

    private LocalDate periodStart;

    private LocalDate periodEnd;

    /** 按月=月末；按周=该周末（末周=周期截止日）；自定义=区间截止日 */
    private LocalDate reviewDeadline;

    /** 0 未复盘 / 1 已复盘（2026-12-15 两态模型，原 2 已提交/3 已逾期归并，见 sql/82） */
    private Integer status;

    /**
     * 逾期标记：NULL=从未提交过（读侧拿今天 vs review_deadline 实时算）；
     * 0/1=提交复盘那一刻判定的结果（1=提交时间晚于截止，逾期已提交）。
     */
    private Integer overdue;
}
