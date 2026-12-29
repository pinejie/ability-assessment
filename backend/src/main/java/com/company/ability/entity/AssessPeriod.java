package com.company.ability.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

/**
 * 测评结果：AssessPeriod（表 uf_assess_period）
 */
@Data
@TableName("uf_assess_period")
public class AssessPeriod {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long companyId;

    /**
     * 表无此列，仅历史保留（修复 selectById 报 Invalid column name 'period_name' 的隐性 bug）
     */
    @TableField(exist = false)
    private String periodName;

    private Integer year;

    private Integer status;

    /**
     * 自动催办开关（sql/88，2026-12-29）：1 = 每日定时任务给该年度下未提交的评价人发催办。
     * 只在年度「进行中」时生效；已关闭年度即使开着也不再催。
     */
    private Integer autoRemind;

    /**
     * 所属维度（类租户）
     */
    private Long dimensionId;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
