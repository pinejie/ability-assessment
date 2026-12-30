package com.company.ability.idp.service;

import com.company.ability.idp.service.dto.IdpFillDTO;
import com.company.ability.idp.service.vo.IdpFillVO;

/**
 * IDP 填写流转（接口 4~8 + 驳回，02 文档 §3.1 流转规则 T1/T2/T3）。
 *
 * <p>状态机：0 待上级填写 → 1 双方填写中（T1 仅上级）→ 2 待合并（T2 双方草稿齐自动）→
 * 3 执行中（T3 仅上级合并）。合并前（状态 1/2）双方草稿就地可编辑自动保存
 * （2026-12-30 用户定，R8 撤回机制同日废除）；驳回（R9）回 1。</p>
 */
public interface IdpFillService {

    /**
     * 接口 4：上级提交第一部分（绩效目标 + 优先发展能力项）。
     * 状态 0→1；整组覆盖写入 T2/T3（重复提交以最后一次为准，留痕走 log）。
     */
    void submitPart1(Long planId, IdpFillDTO.Part1Request req);

    /**
     * 接口 5：取调用者自己的填写页数据（互不可见 Q1——只返回自己视角的草稿）。
     * 状态 1/2 可读；未提交过时 items 为空、可新填。
     */
    IdpFillVO.MyDraft myDraft(Long planId);

    /**
     * 接口 6：提交发展计划草稿（状态 1/2；重复提交覆盖更新）。
     * 双方均处于提交态时自动置 2（T2）并通知上级进入合并。
     */
    void submitDraft(Long planId, IdpFillDTO.DraftRequest req);

    /**
     * 接口 6 附加：按能力项暂存（2026-12-19「保存本项」）。
     * 只覆盖该能力项的暂存，不校验必填、不推进状态、不写 log；返回保存时间。
     */
    java.time.LocalDateTime cacheDraftItem(Long planId, IdpFillDTO.DraftCacheRequest req);

    /**
     * 就地保存（2026-12-30 用户定）：状态 1/2 期间，已提交草稿的一方对某个能力项的行
     * 直接修改并自动保存——写回正式草稿（uf_idp_draft.detail_json 覆盖该能力项的行）
     * + 刷新提交时间。不校验必填（半成品允许）、不改计划状态、不写 log；
     * 合并页/详情页读的都是最新快照，天然生效。
     */
    java.time.LocalDateTime saveDraftItem(Long planId, IdpFillDTO.DraftCacheRequest req);

    /**
     * 接口 7 附加：上级驳回（R9，状态 2 → 1，理由必填，双方收提醒）。
     * 驳回后视为新一轮填写：双方撤回次数重新计（用 log 计数实现，不落新列）。
     */
    void reject(Long planId, IdpFillDTO.RejectRequest req);

    /** 接口 7：合并页数据（仅上级，仅状态 2）。 */
    IdpFillVO.MergeView mergeView(Long planId);

    /**
     * 接口 8：上级提交合并终稿（状态 2→3）。事务写 T5 全量明细 +
     * 区间①批次任务（全量复制明细，T6）+ log + merged_time。
     */
    void merge(Long planId, IdpFillDTO.MergeRequest req);
}
