package com.company.ability.idp.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * IDP 双方发展计划草稿快照（留痕核心）。
 *
 * <p>UNIQUE(plan_id, author_role)——重复提交覆盖更新（最终快照保留），
 * 每次提交另写一条 log；合并页直接对比两份 detail_json 反序列化结果。</p>
 */
@Data
@TableName("uf_idp_draft")
public class IdpDraft {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long dimensionId;

    private Long planId;

    /** 1 本人 / 2 上级 */
    private Integer authorRole;

    private Long authorResourceId;

    /** 提交时整份表单快照（明细数组） */
    private String detailJson;

    private LocalDateTime submitTime;
}
