package com.company.ability.idp.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * IDP 绩效目标（sort 1-3）。上级提交第一部分时整组覆盖写入，留痕走 log。
 */
@Data
@TableName("uf_idp_goal")
public class IdpGoal {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long dimensionId;

    private Long planId;

    /** 1-3 */
    private Integer sort;

    private String content;
}
