package com.company.ability.idp.service;

import com.company.ability.idp.service.dto.IdpReviewDTO;
import com.company.ability.idp.service.vo.IdpArchiveVO;
import com.company.ability.idp.service.vo.IdpReviewVO;

import java.util.List;

/**
 * IDP 复盘/评价（接口 11/12/13/14，02 文档 §3.3 进度模型 + §3.4 区间模型）。
 *
 * <p>复盘提交事务五步（§3.3）：① 插复盘头+行 ② 按填写+日期判更新批次任务状态
 * ③ 总进度 +1/N ④ 结转未完成生成下一区间批次 ⑤ 判定提前完成/周期到。
 * 批次任务四枚举里「已逾期/逾期完成」由服务层按日期自动判定，本人只填两态。</p>
 */
public interface IdpReviewService {

    /**
     * 接口 11：复盘记录（按区间分组，含责任人评价）。四角色可读（复用详情可见性）。
     */
    /**
     * 复盘记录。{@code maskSelf}：我的发展入口口径（2026-12-15 定稿）——
     * 本人在「我的发展」链路里看责任人脱敏（责任人1/责任人2），菜单「人才发展」
     * 等其它入口看真名。仅影响 viewerRole=1（本人）时的显示，其它角色恒真名。
     */
    IdpReviewVO.ReviewsView reviews(Long planId, boolean maskSelf);

    /**
     * 归档总览（2026-12-17）：仅已结束（状态 4）计划可读，四角色可见性沿用复盘记录口径。
     * 承诺（目标/能力项/明细）+ 结果（明细最终任务状态）+ 过程（复盘统计/末次总结/责任人评价）
     * + 收尾（结束方式/原因/时间）四层，全部实时算——已封存数据不再变化，不落新表。
     */
    IdpArchiveVO.View archive(Long planId);

    /**
     * 接口 12 前置：当前区间的批次任务清单（本人复盘填写页数据）。
     * 指定 periodId 时返回该区间（已提交的历史区间为只读回看）；
     * 不传时返回当前进行中区间。
     */
    IdpReviewVO.ReviewFillView reviewFill(Long planId, Long periodId);

    /**
     * 接口 12：本人区间复盘（区间验收）。仅本人、仅执行中、仅当前区间、每区间一次。
     * 事务内：T8/T9 落库 + 批次任务按日期判逾期态 + 总进度 +1/N +
     * 结转未完成生成下一区间批次 + 判提前完成/周期到 + log + 通知责任人。
     */
    void submitSelfReview(Long planId, IdpReviewDTO.SelfReviewRequest req);

    /**
     * 接口 13：我负责的任务（跨计划，按 uf_idp_task.owner_ids LIKE '%,uid,%' 路由）。
     * 含待评/已评状态（本人——责任人——在该区间是否提交过评价）。
     */
    List<IdpReviewVO.ResponsibleTaskRow> responsibleTasks();

    /**
     * 接口 14：责任人区间评价（按触发批次提交，sql/84）。仅 owner_ids 含本人的任务可评；
     * 批次内评过的任务不可再改（重复提交 40901）；「整条不评」= 不调用本接口。
     */
    void submitResponsibleReview(IdpReviewDTO.ResponsibleReviewRequest req);

    /**
     * 忽略评价待办（sql/84）：按人按批次持久（UNIQUE(trigger_id, user_id)），
     * 待办不再出现；新触发批次照常出新待办；「我负责的」页仍可主动去评。
     */
    void ignoreEvalTodo(IdpReviewDTO.IgnoreEvalRequest req);
}
