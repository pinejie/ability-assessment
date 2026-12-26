package com.company.ability.idp.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * IDP 第一部分·优先发展能力项。
 *
 * <p>数量不限（Q8，页面默认 3 行引导），{@code sort} 为组内展示序号。</p>
 *
 * <p>{@code currentLevelName} 按人查测评（最近一次已出分的 uf_pa_sheet_item 命中
 * uf_pa_item_level 区间），查不到为 null（前端显示「暂无」）。
 * {@code targetLevelName} 存名称快照而非 level_id（D3）：模型改等级名不影响历史计划。</p>
 */
@Data
@TableName("uf_idp_plan_item")
public class IdpPlanItem {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long dimensionId;

    private Long planId;

    /** 组内展示序号（不限 1-5） */
    private Integer sort;

    /** uf_pa_item.id；手填项存 0（身份以 item_name + item_source 为准） */
    private Long itemId;

    /** 快照（手填时即手填名，写入前去首尾空格） */
    private String itemName;

    /** 来源（Q-4 已定 2026-12-25）：1=测评选择 / 2=手工填写 */
    private Integer itemSource;

    /** 当前等级快照；查不到（未测评/未出分）为 null */
    private String currentLevelName;

    /** 目标等级（名称快照） */
    private String targetLevelName;

    /** 障碍/挑战（能力项级，2026-12-11 从第二部分明细上移） */
    private String barriers;

    /** 需要的支持/资源（能力项级） */
    private String supportNeeded;

    /** 衡量达成方式（能力项级） */
    private String achieveWay;

    /** 回顾节点（能力项级） */
    private String reviewNode;
}
