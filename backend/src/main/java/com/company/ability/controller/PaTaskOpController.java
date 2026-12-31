package com.company.ability.controller;

import com.company.ability.dto.PaTaskDTO;
import com.company.ability.dto.PaTaskOpDTO;
import com.company.ability.dto.Result;
import com.company.ability.service.PaTaskOpService;
import com.company.ability.vo.PaTaskVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 测评任务运营（方案 17 §7.2）：列表、详情、撤回、催办、重算、删除、我的评价。
 *
 * <p>与 {@link PaTaskController}（发起）共用 {@code /api/v1/pa/assess-tasks} 前缀，
 * 拆两个类只是因为一个管「造」一个管「维」，方法签名各自内聚；Spring 按
 * 方法+路径元组路由，不会冲突（POST / 与 GET / 分属两侧）。</p>
 */
@Tag(name = "测评任务管理", description = "任务列表、详情、撤回、催办、重算、删除")
@RestController
@RequestMapping("/api/v1/pa/assess-tasks")
@RequiredArgsConstructor
public class PaTaskOpController {

    private final PaTaskOpService opService;

    @Operation(summary = "任务列表（分页；默认只看进行中与已完成）")
    @GetMapping
    public Result<Map<String, Object>> list(@Valid @ModelAttribute PaTaskOpDTO.TaskQuery query) {
        return Result.success(opService.list(query));
    }

    @Operation(summary = "任务详情 + 每个评价人的进度")
    @GetMapping("/{id}")
    public Result<PaTaskVO.TaskDetail> detail(@PathVariable Long id) {
        return Result.success(opService.detail(id));
    }

    /**
     * 撤回：删评级 + 重置页面 + 作废评价人 + 通知已提交者。
     * 已完成任务需 force=true（已出分的数一旦撤回不可恢复）。
     */
    @Operation(summary = "撤回测评任务（回到评价初）")
    @PostMapping("/{id}/void")
    public Result<PaTaskVO.VoidResult> voidTask(@PathVariable Long id,
                                                @Valid @RequestBody PaTaskOpDTO.VoidRequest req) {
        PaTaskVO.VoidResult r = opService.voidTask(id, req);
        if (Boolean.TRUE.equals(r.getAlreadyVoided())) {
            return Result.success("任务此前已撤回，本次未做改动", r);
        }
        return Result.success("任务已撤回，评价人链接已失效", r);
    }

    /**
     * 单人作废重评：只作废一位评价人的已提交评价（换新链接 + 通知本人重评），
     * 其他评价人不动。已完成任务退回进行中，待该人重交后自动重算。
     */
    @Operation(summary = "单人作废重评（只作废该评价人的评价，其他评价人不动）")
    @PostMapping("/{id}/raters/{raterId}/void")
    public Result<PaTaskVO.RaterVoidResult> voidRater(@PathVariable Long id,
                                                      @PathVariable Long raterId,
                                                      @Valid @RequestBody PaTaskOpDTO.RaterVoidRequest req) {
        PaTaskVO.RaterVoidResult r = opService.voidRater(id, raterId, req);
        if (!Boolean.TRUE.equals(r.getNoticeWritten())) {
            return Result.success(r.getNoticeError(), r);
        } else if (r.getNoticeError() != null) {
            return Result.success("已作废并通知本人。" + r.getNoticeError(), r);
        }
        return Result.success("已作废该评价人的评价，新评价链接已通知本人", r);
    }

    /**
     * 删除评价人（2026-12-05）：当初选错了人，这个人不该参与本次测评。
     * 物理删除该评价人行与按项指派行，已提交的评级一并清掉；静默不发通知。
     */
    @Operation(summary = "删除评价人（选错了人，行物理删除、静默无通知）")
    @PostMapping("/{id}/raters/{raterId}/delete")
    public Result<PaTaskVO.RaterDeleteResult> deleteRater(@PathVariable Long id,
                                                          @PathVariable Long raterId) {
        PaTaskVO.RaterDeleteResult r = opService.deleteRater(id, raterId);
        if (r.getTaskStatusBefore() != null && r.getTaskStatusBefore() == 2) {
            return Result.success("已删除该评价人，报告总得分已清空，任务退回评价中", r);
        }
        return Result.success("已删除该评价人", r);
    }

    /**
     * 补加 360 测评人（2026-12-05）：发起时漏选了人。按项指派建行并发邀请，
     * 与发起时的邀请文案一致；自评/直接上级不开放此操作。
     */
    @Operation(summary = "补加 360 测评人（漏选的人，按项指派并发邀请）")
    @PostMapping("/{id}/raters")
    public Result<PaTaskVO.RaterAddResult> addRater(@PathVariable Long id,
                                                    @Valid @RequestBody PaTaskOpDTO.RaterAddRequest req) {
        PaTaskVO.RaterAddResult r = opService.addRater(id, req);
        if (!Boolean.TRUE.equals(r.getNoticeWritten())) {
            return Result.success(r.getNoticeError(), r);
        } else if (r.getNoticeError() != null) {
            return Result.success("已添加并通知本人。" + r.getNoticeError(), r);
        }
        return Result.success("已添加 360 测评人，评价链接已通知本人", r);
    }

    @Operation(summary = "补发撤回通知（仅已撤回任务）")
    @PostMapping("/{id}/void-notice")
    public Result<PaTaskVO.VoidResult> resendVoidNotice(@PathVariable Long id) {
        return Result.success("补发完成", opService.resendVoidNotice(id));
    }

    /**
     * 重新发起的预填数据（2026-11-25）：把已撤回任务当初的年度 / 被测人 / 岗位 /
     * 360 按项名单读回来，供发起页回填。带不出来的部分以 warnings 返回，不静默丢。
     */
    @Operation(summary = "重新发起的预填数据（仅已撤回任务）")
    @GetMapping("/{id}/relaunch-draft")
    public Result<PaTaskVO.RelaunchDraft> relaunchDraft(@PathVariable Long id) {
        return Result.success(opService.relaunchDraft(id));
    }

    /**
     * 按原任务重新发起：入参就是发起页那一份（页面可能改过），
     * 复用之下的 create 校验链，成功后回填旧任务的「被谁替代」。
     */
    @Operation(summary = "按原任务重新发起（参数以页面提交为准）")
    @PostMapping("/{id}/relaunch")
    public Result<PaTaskVO.CreateResult> relaunch(@PathVariable Long id,
                                                  @Valid @RequestBody PaTaskDTO.CreateRequest req) {
        return Result.success("测评任务已重新发起", opService.relaunch(id, req));
    }

    @Operation(summary = "催办（只推未提交的人）")
    @PostMapping("/{id}/remind")
    public Result<PaTaskVO.RemindResult> remind(@PathVariable Long id,
                                                @RequestBody(required = false) PaTaskOpDTO.RemindRequest req) {
        PaTaskVO.RemindResult r = opService.remind(id, req);
        return Result.success(r.getMessage(), r);
    }

    @Operation(summary = "重新计算得分（全员提交后才可用）")
    @PostMapping("/{id}/retry")
    public Result<PaTaskVO.RetryResult> retry(@PathVariable Long id) {
        return Result.success("已重新计算", opService.retry(id));
    }

    /** 只删任务与评价人；测评页（人+年）保留，可能仍被其他任务引用 */
    @Operation(summary = "删除已撤回/已作废的任务记录")
    @DeleteMapping("/{id}")
    public Result<PaTaskVO.DeleteResult> delete(@PathVariable Long id) {
        return Result.success("任务已删除，测评页已保留", opService.delete(id));
    }

    /**
     * 「我的评价」：查谁由服务端从登录态取，不接受任何 resourceId 参数，
     * 避免越权枚举别人的待办。
     *
     * @param year 年度，可空；「我的测评」页会传当前选中的年度
     */
    @Operation(summary = "我的评价列表")
    @GetMapping("/mine")
    public Result<List<PaTaskVO.MyTaskItem>> myTasks(
            @RequestParam(required = false) Integer year) {
        return Result.success(opService.myTasks(year));
    }

    /**
     * 待办催办（2027-01，只读）：按评价人聚合的未完成评价清单，
     * 回答「谁还欠着评价没交、欠的是谁」。放在 /mine 后面 —— 同为只读查询，
     * 与写操作（/{id}/void 等）隔开，避免混在路径参数段里。
     */
    @Operation(summary = "待办催办列表（按评价人聚合的未完成评价）")
    @GetMapping("/pending-urge")
    public Result<List<PaTaskVO.PendingUrgeItem>> pendingUrge(
            @RequestParam(required = false) Long departmentId,
            @RequestParam(required = false) Long subcompanyId) {
        PaTaskOpDTO.PendingUrgeQuery query = new PaTaskOpDTO.PendingUrgeQuery();
        query.setDepartmentId(departmentId);
        query.setSubcompanyId(subcompanyId);
        return Result.success(opService.pendingUrge(query));
    }
}
