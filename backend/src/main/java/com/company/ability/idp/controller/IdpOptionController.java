package com.company.ability.idp.controller;

import com.company.ability.dto.Result;
import com.company.ability.idp.service.IdpOptionService;
import com.company.ability.idp.service.vo.IdpOptionVO;
import com.company.ability.vo.PaModelVO;
import com.company.ability.vo.PaPostVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * IDP 选项（接口 15/16/17）：能力项候选、等级候选、发起选人。
 *
 * <p>与 {@link IdpPlanController} 同套权限口径（豁免维度头，服务层不设敏感写操作，
 * 这些是发起/填写过程中的支撑查询）。</p>
 *
 * <p>2026-12-19：填第一部分页的取数改为「按计划」——服务层先按计划 ID 找到计划、再把
 * 本次请求维度切到计划所属维度，不再依赖浏览器当前的 X-Dimension-Id。</p>
 */
@Tag(name = "IDP 选项", description = "能力项候选（按岗位配模型）、等级候选、发起选人")
@RestController
@RequestMapping("/api/v1/idp/options")
@RequiredArgsConstructor
public class IdpOptionController {

    private final IdpOptionService optionService;

    @Operation(summary = "能力项候选（按人员带出部门/岗位/模型匹配；未配模型 items=空）")
    @GetMapping("/pa-items")
    public Result<IdpOptionVO.PaItemsResult> paItems(@RequestParam Long resourceId) {
        return Result.success(optionService.paItems(resourceId));
    }

    @Operation(summary = "按计划取能力项候选（维度=计划所属维度，填第一部分页用）")
    @GetMapping("/plans/{planId}/pa-items")
    public Result<IdpOptionVO.PaItemsResult> paItemsForPlan(@PathVariable Long planId) {
        return Result.success(optionService.paItemsForPlan(planId));
    }

    @Operation(summary = "按计划取岗位下拉（维度=计划所属维度；generic=true 只要全公司通用岗位）")
    @GetMapping("/plans/{planId}/posts")
    public Result<List<PaPostVO>> postsForPlan(
            @PathVariable Long planId,
            @RequestParam(required = false) Long departmentId,
            @RequestParam(required = false, defaultValue = "false") boolean generic) {
        return Result.success(optionService.postsForPlan(planId, departmentId, generic));
    }

    @Operation(summary = "按计划取岗位能力模型（维度=计划所属维度）")
    @GetMapping("/plans/{planId}/post-models/{postId}")
    public Result<PaModelVO> postModelForPlan(@PathVariable Long planId,
                                              @PathVariable Long postId) {
        return Result.success(optionService.postModelForPlan(planId, postId));
    }

    @Operation(summary = "能力项等级候选")
    @GetMapping("/item-levels")
    public Result<List<IdpOptionVO.LevelRow>> itemLevels(@RequestParam Long itemId) {
        return Result.success(optionService.itemLevels(itemId));
    }

    @Operation(summary = "发起选人（部门 → 人员，泛微在岗）；不传 departmentId = 全公司在岗人员（责任人跨部门选人用）")
    @GetMapping("/candidates")
    public Result<List<IdpOptionVO.CandidateRow>> candidates(
            @RequestParam(required = false) Long departmentId) {
        return Result.success(optionService.candidates(departmentId));
    }
}
