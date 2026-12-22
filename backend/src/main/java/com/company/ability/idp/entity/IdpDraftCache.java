package com.company.ability.idp.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * IDP 发展计划能力项级暂存（sql/85，2026-12-19）。
 *
 * <p>与 {@link IdpDraft}（正式提交的快照，一人一份）不同：这里按能力项一行，
 * 「保存本项」时只覆盖该能力项，不校验必填、不推进状态、不写 log；
 * 正式提交成功时清掉本人的暂存行。</p>
 */
@Data
@TableName("uf_idp_draft_cache")
public class IdpDraftCache {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long dimensionId;

    private Long planId;

    /** 1 本人 / 2 上级 */
    private Integer authorRole;

    /** 能力项（uf_idp_plan_item.item_id） */
    private Long itemId;

    /** 该能力项下的明细数组快照（与 uf_idp_draft.detail_json 同结构，允许空值） */
    private String detailJson;

    private LocalDateTime updateTime;
}