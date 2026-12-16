package com.company.ability.idp.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * IDP 责任人评价触发批次（sql/84，2026-12-17）。
 *
 * <p>评价待办/入口的唯一键：一行=一次触发。mode 1（每次复盘）一行=一个区间，
 * 复盘按时提交时插入；mode 2（复盘结束后）一行=计划结束，period_id 记末区间。
 * 可评人按 uf_idp_task.owner_ids 现算，这里不存名单。</p>
 */
@Data
@TableName("uf_idp_eval_trigger")
public class IdpEvalTrigger {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long dimensionId;

    private Long planId;

    /** 1 每次复盘 / 2 复盘结束后评价 */
    private Integer mode;

    /** mode 1=触发的区间；mode 2=末区间 */
    private Long periodId;

    private LocalDateTime triggerTime;
}
