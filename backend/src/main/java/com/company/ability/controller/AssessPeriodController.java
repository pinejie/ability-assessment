package com.company.ability.controller;

import com.company.ability.dto.Result;
import com.company.ability.service.AssessPeriodService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 年度设置。
 *
 * <p>2026-11-23 起挂在维度上。2026-12-01 方案 C：取消写权限判定，
 * 能看到这个页面的人就能新增/开关年度，只要求登录（未登录 401）。
 * 维度隔离由每条 SQL 的 dimension_id 条件保证。</p>
 */
@Tag(name = "年度设置", description = "新增年度，设置进行中/已关闭")
@RestController
@RequestMapping("/api/v1/assess/periods")
@RequiredArgsConstructor
public class AssessPeriodController {

    private final AssessPeriodService periodService;

    @Operation(summary = "年度列表")
    @GetMapping
    public Result<List<AssessPeriodService.PeriodItem>> list() {
        return Result.success(periodService.list());
    }

    @Operation(summary = "新增年度（默认进行中）")
    @PostMapping
    public Result<Void> create(@RequestParam Integer year) {
        periodService.create(year);
        return Result.success();
    }

    @Operation(summary = "设置年度状态：0 进行中 1 已关闭")
    @PutMapping("/{id}/status")
    public Result<Void> changeStatus(@PathVariable Long id, @RequestParam Integer status) {
        periodService.changeStatus(id, status);
        return Result.success();
    }

    @Operation(summary = "自动催办开关：1 开 0 关（打开后每日定时催办未提交者）")
    @PutMapping("/{id}/auto-remind")
    public Result<Void> changeAutoRemind(@PathVariable Long id, @RequestParam Integer autoRemind) {
        periodService.changeAutoRemind(id, autoRemind);
        return Result.success();
    }
}
