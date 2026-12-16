package com.company.ability.idp.controller;

import com.company.ability.dto.PageResult;
import com.company.ability.dto.Result;
import com.company.ability.idp.service.IdpPlanService;
import com.company.ability.idp.service.dto.IdpPlanDTO;
import com.company.ability.idp.service.vo.IdpPlanVO;
import com.company.ability.idp.service.vo.IdpTodoVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * IDP 计划主链路（接口 1/2/3/9/10）。
 *
 * <p>权限模型与测评不同：IDP 的普通参与者（培养对象/上级/责任人）通常没有维度授权，
 * 维度头校验会导致他们 403 —— 因此本 Controller 在
 * {@code DimensionContextFilter.EXEMPT_URI_PREFIXES} 豁免，权限全部下沉服务层
 * （{@code IdpPlanServiceImpl.requireHr / requireReadable}）。</p>
 */
@Tag(name = "IDP 计划", description = "人才发展计划：发起、列表、详情、手动结束、作废")
@RestController
@RequestMapping("/api/v1/idp/plans")
@RequiredArgsConstructor
public class IdpPlanController {

    private final IdpPlanService planService;

    @Operation(summary = "发起 IDP 计划（HR）")
    @PostMapping
    public Result<IdpPlanVO.Detail> create(@Valid @RequestBody IdpPlanDTO.CreateRequest req) {
        return Result.success("计划已发起", planService.create(req));
    }

    @Operation(summary = "计划列表（scope=mine|subordinate|all）")
    @GetMapping
    public Result<PageResult<IdpPlanVO.Row>> list(
            @RequestParam(required = false) String scope,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) Integer periodYear,
            @RequestParam(required = false) Long departmentId,
            @RequestParam(required = false) String resourceName,
            // 2026-12-19 PC 筛选改选人组件（同发起计划培养对象），选人后按人 ID 精确过滤
            @RequestParam(required = false) Long resourceId,
            @RequestParam(defaultValue = "1") Integer pageNum,
            @RequestParam(defaultValue = "10") Integer pageSize) {
        IdpPlanDTO.ListQuery query = new IdpPlanDTO.ListQuery();
        query.setScope(scope);
        query.setStatus(status);
        query.setPeriodYear(periodYear);
        query.setDepartmentId(departmentId);
        query.setResourceName(resourceName);
        query.setResourceId(resourceId);
        query.setPageNum(pageNum);
        query.setPageSize(pageSize);
        return Result.success(planService.list(query));
    }

    @Operation(summary = "计划详情（本人/上级/责任人/HR 可见）")
    @GetMapping("/{id}")
    public Result<IdpPlanVO.Detail> detail(@PathVariable Long id) {
        return Result.success(planService.detail(id));
    }

    @Operation(summary = "手动提前结束（执行中 → 已结束，不重算进度）")
    @PostMapping("/{id}/finish")
    public Result<Void> finish(@PathVariable Long id, @Valid @RequestBody IdpPlanDTO.FinishRequest req) {
        planService.finish(id, req);
        return Result.success("计划已结束", null);
    }

    @Operation(summary = "作废（0/1/2/3 → 已作废）")
    @PostMapping("/{id}/void")
    public Result<Void> voidPlan(@PathVariable Long id, @Valid @RequestBody IdpPlanDTO.VoidRequest req) {
        planService.voidPlan(id, req);
        return Result.success("计划已作废", null);
    }

    @Operation(summary = "催办（F9：推本人+上级，1 小时幂等）")
    @PostMapping("/{id}/urge")
    public Result<Void> urge(@PathVariable Long id, @RequestBody(required = false) IdpPlanDTO.UrgeRequest req) {
        planService.urge(id, req);
        return Result.success("已催办", null);
    }

    @Operation(summary = "个人工作台（我的发展页：待办 + 我的计划 + 下属的计划，按登录人算）")
    @GetMapping("/my")
    public Result<IdpTodoVO.MyView> myWorkspace() {
        return Result.success(planService.myWorkspace());
    }

    @Operation(summary = "重新发起的预填数据（仅已作废计划，HR）")
    @GetMapping("/{id}/relaunch-draft")
    public Result<IdpPlanDTO.RelaunchDraft> relaunchDraft(@PathVariable Long id) {
        return Result.success(planService.relaunchDraft(id));
    }

    @Operation(summary = "删除（已作废/已结束计划，真删含全部填写内容，不可恢复）")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        planService.deletePlan(id);
        return Result.success("计划已彻底删除", null);
    }

    @Operation(summary = "移入回收站（仅已结束计划，逻辑删除可恢复，HR）")
    @PostMapping("/{id}/trash")
    public Result<Void> trash(@PathVariable Long id) {
        planService.trashPlan(id);
        return Result.success("已移入回收站", null);
    }

    @Operation(summary = "从回收站恢复（同人同期撞车时阻断，HR）")
    @PostMapping("/{id}/restore")
    public Result<Void> restore(@PathVariable Long id) {
        planService.restorePlan(id);
        return Result.success("已恢复", null);
    }
}
