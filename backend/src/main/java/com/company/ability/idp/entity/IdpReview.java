package com.company.ability.idp.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * IDP 区间复盘/责任人评价头。
 *
 * <p>UNIQUE(plan_id, period_id, reviewer_id, reviewer_role)——提交幂等，重复提交被库层拒绝。
 * 责任人评价可整条不评（不插行即"没评"，不做强制闭环）。</p>
 */
@Data
@TableName("uf_idp_review")
public class IdpReview {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long dimensionId;

    private Long planId;

    /** uf_idp_review_period.id */
    private Long periodId;

    /** 本人或责任人 */
    private Long reviewerId;

    /** 1 本人复盘 / 2 责任人评价 */
    private Integer reviewerRole;

    /** 整体总结（本人复盘填；责任人评价可为 null） */
    private String content;

    private LocalDateTime submitTime;
}
