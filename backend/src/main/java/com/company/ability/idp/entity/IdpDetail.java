package com.company.ability.idp.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;

/**
 * IDP 最终计划明细（计划构成档案，合并生效时生成，不直接承担任务状态；
 * 任务状态在 {@link IdpTask} 上，二者 1:N）。
 *
 * <p>{@code ownerIds} 尾逗号格式 {@code [123,456,]}（Q-3）：
 * LIKE '%,123,%' 精确匹配，避免 [123] 误命中 [1234]。
 * 责任人可跨维度（培养对象限本维度，责任人不限）。</p>
 */
@Data
@TableName("uf_idp_detail")
public class IdpDetail {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long dimensionId;

    private Long planId;

    /** uf_pa_item.id（手填能力项存 0） */
    private Long itemId;

    /** 快照 */
    private String itemName;

    /** 快照（随 plan_item 带出） */
    private String targetLevelName;

    /** 1 在岗历练 / 2 他人辅导 / 3 课堂学习 */
    private Integer category;

    /** 具体行动/学习内容（多行，模板 ①②③ 写法原样保留） */
    private String content;

    /** 衡量标准（SMART） */
    private String measure;

    /** 完成时间（批次任务 planDueDate 的默认来源） */
    private LocalDate dueDate;

    /** 责任人 [123,456,]，多选、至少 1 人 */
    private String ownerIds;

    /** 障碍/挑战 */
    private String barriers;

    /** 需要的支持/资源 */
    private String supportNeeded;

    /** 衡量达成方式 */
    private String achieveWay;

    /** 回顾节点（展示用文案） */
    private String reviewNode;

    /** 0 未结转完成 / 1 已完成（批次侧状态汇合后的展示标记） */
    private Integer status;

    /** 1 已采纳（进批次任务）/ 0 合并时未采用（仅档案留痕，不进任务）；存量行默认 1 */
    private Integer adopted;

    /** 能力项 × A/B/C 分组内展示顺序 */
    private Integer sort;
}
