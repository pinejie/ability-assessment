package com.company.ability.idp.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * IDP 逐任务回填行。
 *
 * <p>本人复盘只填两态（0 进行中 / 1 完成），本列存的是原始填写；
 * 逾期态由服务层按日期判定落回 {@link IdpTask#setStatus}，不污染本人原始值。</p>
 */
@Data
@TableName("uf_idp_review_item")
public class IdpReviewItem {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long dimensionId;

    /** uf_idp_review.id */
    private Long reviewId;

    /** uf_idp_task.id（回填对象是批次任务，非明细） */
    private Long taskId;

    /** 本人原始填写：0 进行中 / 1 完成 */
    private Integer result;

    /** 说明/评价（责任人评价行填这里） */
    private String comment;
}
