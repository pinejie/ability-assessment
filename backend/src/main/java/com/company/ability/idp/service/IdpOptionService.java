package com.company.ability.idp.service;

import com.company.ability.idp.service.vo.IdpOptionVO;
import com.company.ability.vo.PaModelVO;
import com.company.ability.vo.PaPostVO;

import java.util.List;

/**
 * IDP 选项接口（接口 15/16/17）。
 *
 * <p>能力项候选按「部门 + 泛微岗位」匹配 {@code uf_pa_post}（Q-1）；
 * 当前等级按人查最近一次已出分测评（Q-2，复用 {@code PaItemLevelScale}）。
 * 未配能力模型 → 候选空 → 上级手填，不拦发起。</p>
 */
public interface IdpOptionService {

    /**
     * 接口 15：按人员带出能力项候选（含当前等级快照）。
     * 先由人员查泛微部门+岗位，再匹配 uf_pa_post → uf_pa_item。
     */
    IdpOptionVO.PaItemsResult paItems(Long resourceId);

    /** 接口 16：itemId → 等级候选（uf_pa_item_level，按 sort 升序）。 */
    List<IdpOptionVO.LevelRow> itemLevels(Long itemId);

    /** 接口 17：发起选人（部门 → 人员，带岗位名/上级；限本维度培养对象用）。 */
    List<IdpOptionVO.CandidateRow> candidates(Long departmentId);

    // ---------------- 填第一部分页的按计划取数（2026-12-19）：按计划所属维度查，不看浏览器当前维度 ----------------

    /** 按计划取能力项候选（口径同 {@link #paItems(Long)}，对象=计划培养对象，维度=计划所属维度） */
    IdpOptionVO.PaItemsResult paItemsForPlan(Long planId);

    /** 按计划取岗位下拉（部门 + 通用岗位；口径同 PaPostService.listPosts + listGenericPosts） */
    List<PaPostVO> postsForPlan(Long planId, Long departmentId, boolean genericOnly);

    /** 按计划取岗位能力模型（口径同 PaModelService.getModel，维度=计划所属维度） */
    PaModelVO postModelForPlan(Long planId, Long postId);
}
