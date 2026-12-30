package com.company.ability.idp.controller;

import com.company.ability.dto.Result;
import com.company.ability.idp.service.IdpFillService;
import com.company.ability.idp.service.dto.IdpFillDTO;
import com.company.ability.idp.service.vo.IdpFillVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * IDP 填写流转（接口 4~8 + 撤回/驳回）。
 *
 * <p>与 {@link IdpPlanController} 同一权限模型：豁免维度头校验，角色与状态
 * 全部在服务层校验（{@code IdpFillServiceImpl}）。</p>
 */
@Tag(name = "IDP 填写流转", description = "第一部分、发展计划草稿、撤回、驳回、对比合并")
@RestController
@RequestMapping("/api/v1/idp/plans")
@RequiredArgsConstructor
public class IdpFillController {

    private final IdpFillService fillService;

    @Operation(summary = "提交第一部分（上级，状态 0→1）")
    @PostMapping("/{id}/part1")
    public Result<Void> submitPart1(@PathVariable Long id, @Valid @RequestBody IdpFillDTO.Part1Request req) {
        fillService.submitPart1(id, req);
        return Result.success("第一部分已提交", null);
    }

    @Operation(summary = "我的填写页数据（本人/上级，互不可见）")
    @GetMapping("/{id}/draft")
    public Result<IdpFillVO.MyDraft> myDraft(@PathVariable Long id) {
        return Result.success(fillService.myDraft(id));
    }

    @Operation(summary = "提交发展计划草稿（本人/上级，双方齐自动进入合并；待合并下重新提交=覆盖）")
    @PostMapping("/{id}/draft")
    public Result<Void> submitDraft(@PathVariable Long id, @Valid @RequestBody IdpFillDTO.DraftRequest req) {
        fillService.submitDraft(id, req);
        return Result.success("发展计划已提交", null);
    }

    @Operation(summary = "按能力项暂存（保存本项：不校验必填、不推进状态；返回保存时间）")
    @PostMapping("/{id}/draft/cache")
    public Result<java.time.LocalDateTime> cacheDraftItem(@PathVariable Long id,
                                                         @Valid @RequestBody IdpFillDTO.DraftCacheRequest req) {
        return Result.success("已保存本项", fillService.cacheDraftItem(id, req));
    }

    @Operation(summary = "就地保存已提交草稿的某能力项（合并前双方可直接改自己的内容，自动保存）")
    @PostMapping("/{id}/draft/save-item")
    public Result<java.time.LocalDateTime> saveDraftItem(@PathVariable Long id,
                                                        @Valid @RequestBody IdpFillDTO.DraftCacheRequest req) {
        return Result.success("已保存", fillService.saveDraftItem(id, req));
    }

    @Operation(summary = "驳回（上级，待合并 → 双方填写中）")
    @PostMapping("/{id}/reject")
    public Result<Void> reject(@PathVariable Long id, @Valid @RequestBody IdpFillDTO.RejectRequest req) {
        fillService.reject(id, req);
        return Result.success("已驳回", null);
    }

    @Operation(summary = "合并页数据（上级，仅待合并）")
    @GetMapping("/{id}/drafts")
    public Result<IdpFillVO.MergeView> mergeView(@PathVariable Long id) {
        return Result.success(fillService.mergeView(id));
    }

    @Operation(summary = "提交合并终稿（上级，生成明细 + 区间①批次，进入执行）")
    @PostMapping("/{id}/merge")
    public Result<Void> merge(@PathVariable Long id, @Valid @RequestBody IdpFillDTO.MergeRequest req) {
        fillService.merge(id, req);
        return Result.success("合并完成，计划已生效", null);
    }
}
