package com.company.ability.idp.controller;

import com.company.ability.dto.PageResult;
import com.company.ability.dto.Result;
import com.company.ability.idp.service.IdpPlanInitiateService;
import com.company.ability.idp.service.vo.IdpPlanInitiateVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 计划发起页（2026-12-22 新增）：待发起人员列表（泛微新入职 + HR 勾选培养对象）。
 *
 * <p>权限口径同 {@link IdpPlanController}：/api/v1/idp/ 已豁免维度头，
 * 服务层校验 HR 身份（requireHr 同款：系统管理员 ∪ 本维度维度管理员）。</p>
 */
@Tag(name = "IDP 计划发起", description = "计划发起页：泛微新入职 + HR 勾选的待发起人员列表")
@RestController
@RequestMapping("/api/v1/idp/plan-initiate")
@RequiredArgsConstructor
public class IdpPlanInitiateController {

    private final IdpPlanInitiateService initiateService;

    @Operation(summary = "待发起人员列表（分页；泛微侧数据源未就绪前返回空分页）")
    @GetMapping("/candidates")
    public Result<PageResult<IdpPlanInitiateVO.CandidateRow>> candidates(
            @RequestParam(defaultValue = "1") Integer pageNum,
            @RequestParam(defaultValue = "10") Integer pageSize) {
        return Result.success(initiateService.listCandidates(pageNum, pageSize));
    }
}