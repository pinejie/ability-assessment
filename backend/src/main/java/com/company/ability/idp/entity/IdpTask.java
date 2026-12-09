package com.company.ability.idp.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * IDP 批次任务（按区间滚动生成/结转）。
 *
 * <p>从明细全量复制生成区间①批次；每次复盘提交后未完成任务结转生成下一区间批次。
 * <b>批次任务不可变原则</b>：生成后 content/measure 等快照字段不再 UPDATE，
 * 只允许 status/finishDate/statusTime/statusSource 变更。</p>
 *
 * <p>状态四枚举（Q9）：0 进行中 / 1 已完成 / 2 已逾期 / 3 逾期完成——
 * 复盘页只填完成/进行中（0/1），2/3 由服务层按日期自动判定落库。</p>
 */
@Data
@TableName("uf_idp_task")
public class IdpTask {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long dimensionId;

    private Long planId;

    /** uf_idp_review_period.id */
    private Long periodId;

    /** 来源明细（结转链路溯源外键） */
    private Long detailId;

    /** 内容快照（生成时从明细复制，不可变） */
    private String itemName;

    private Integer category;

    private String content;

    private String measure;

    /** 责任人快照（生成时点，尾逗号格式同 IdpDetail）；接口 13 按人反查对象 */
    private String ownerIds;

    /** 计划完成日期（逾期判定依据） */
    private LocalDate planDueDate;

    /** 实际完成日期（&gt; planDueDate → 逾期完成） */
    private LocalDate finishDate;

    /** 0 进行中 / 1 已完成 / 2 已逾期 / 3 逾期完成 */
    private Integer status;

    /** 0 区间验收（系统推算）/ 1 手动标记 */
    private Integer statusSource;

    private LocalDateTime statusTime;

    /** 能力项 × A/B/C 分组内展示顺序 */
    private Integer sort;
}
