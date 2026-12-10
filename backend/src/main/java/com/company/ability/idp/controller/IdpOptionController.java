package com.company.ability.idp.controller;

import com.company.ability.dto.Result;
import com.company.ability.idp.service.IdpOptionService;
import com.company.ability.idp.service.vo.IdpOptionVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * IDP 选项（接口 15/16/17）：能力项候选、等级候选、发起选人。
 *
 * <p>与 {@link IdpPlanController} 同套权限口径（豁免维度头，服务层不设敏感写操作，
 * 这些是发起/填写过程中的支撑查询）。</p>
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
