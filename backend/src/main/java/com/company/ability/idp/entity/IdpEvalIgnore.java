package com.company.ability.idp.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * IDP 评价待办忽略记录（sql/84，2026-12-17）。
 *
 * <p>责任人不想评某个触发批次时点忽略：待办不再出现，但不删触发批次
 * （「我负责的」页仍可主动去评）。UNIQUE(trigger_id, user_id) 防重复忽略。</p>
 */
@Data
@TableName("uf_idp_eval_ignore")
public class IdpEvalIgnore {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long dimensionId;

    private Long planId;

    /** uf_idp_eval_trigger.id */
    private Long triggerId;

    private Long userId;

    private LocalDateTime ignoreTime;
}
