package com.company.ability.idp.controller;

import com.company.ability.dto.Result;
import com.company.ability.idp.service.IdpReviewService;
import com.company.ability.idp.service.dto.IdpReviewDTO;
import com.company.ability.idp.service.vo.IdpReviewVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * IDP 复盘/评价（接口 11/12/13/14）。
 *
 * <p>与 {@link com.company.ability.idp.controller.IdpPlanController} 同一权限模型：
 * 豁免维度头校验（{@code /api/v1/idp/} 在 DimensionContextFilter 豁免名单），
 * 角色与状态全部在服务层校验（{@code IdpReviewServiceImpl}）。</p>
 */
@Tag(name = "IDP 复盘评价", description = "区间复盘、责任人评价、我负责的任务")
@RestController
@RequestMapping("/api/v1/idp")
@RequiredArgsConstructor
public class IdpReviewController {

    private final IdpReviewService reviewService;

    @Operation(summary = "归档总览（仅已结束计划；四层：承诺/结果/过程/收尾）")
    @GetMapping("/plans/{id}/archive")
    public Result<com.company.ability.idp.service.vo.IdpArchiveVO.View> archive(
            @PathVariable Long id) {
        return Result.success(reviewService.archive(id));
    }

    @Operation(summary = "复盘记录（按区间分组，含责任人评价；四角色可读）")
    @GetMapping("/plans/{id}/reviews")
    public Result<IdpReviewVO.ReviewsView> reviews(
            @PathVariable Long id,
            @RequestParam(required = false) Boolean maskSelf) {
        return Result.success(reviewService.reviews(id, Boolean.TRUE.equals(maskSelf)));
    }

    @Operation(summary = "复盘填写页数据（本人；不传 periodId 返回当前进行中区间）")
    @GetMapping("/plans/{id}/reviews/fill")
    public Result<IdpReviewVO.ReviewFillView> reviewFill(
            @PathVariable Long id,
            @RequestParam(required = false) Long periodId) {
        return Result.success(reviewService.reviewFill(id, periodId));
    }

    @Operation(summary = "提交区间复盘（本人，区间验收：判逾期态 + 进度 +1/N + 结转 + 结束判定）")
    @PostMapping("/plans/{id}/reviews")
    public Result<Void> submitSelfReview(@PathVariable Long id,
                                         @Valid @RequestBody IdpReviewDTO.SelfReviewRequest req) {
        reviewService.submitSelfReview(id, req);
        return Result.success("复盘已提交", null);
    }

    @Operation(summary = "我负责的任务（跨计划，按 owner_ids 路由，含待评/已评）")
    @GetMapping("/responsible/tasks")
    public Result<List<IdpReviewVO.ResponsibleTaskRow>> responsibleTasks() {
        return Result.success(reviewService.responsibleTasks());
    }

    @Operation(summary = "责任人区间评价（按触发批次提交；批次内评过的不可再改）")
    @PostMapping("/responsible/reviews")
    public Result<Void> submitResponsibleReview(
            @Valid @RequestBody IdpReviewDTO.ResponsibleReviewRequest req) {
        reviewService.submitResponsibleReview(req);
        return Result.success("复盘确认已提交", null);
    }

    @Operation(summary = "忽略评价待办（按人按批次持久；新触发仍会出新待办）")
    @PostMapping("/responsible/reviews/ignore")
    public Result<Void> ignoreEvalTodo(
            @Valid @RequestBody IdpReviewDTO.IgnoreEvalRequest req) {
        reviewService.ignoreEvalTodo(req);
        return Result.success("已忽略", null);
    }
}
