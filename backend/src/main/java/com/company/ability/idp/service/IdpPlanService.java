package com.company.ability.idp.service;

import com.company.ability.dto.PageResult;
import com.company.ability.idp.service.dto.IdpPlanDTO;
import com.company.ability.idp.service.vo.IdpPlanVO;
import com.company.ability.idp.service.vo.IdpTodoVO;

/**
 * IDP 计划主链路（接口 1/2/3/9/10）。
 *
 * <p>状态机流转规则见 02 文档 §3.1：全部写操作走服务层校验并同事务写
 * {@code uf_idp_log}；区间在发起时一次性生成，允许跳选留空窗（§3.4 v0.2.2）。</p>
 */
public interface IdpPlanService {

    /**
     * HR 发起（接口 1）。服务层：查重（同人同期重叠拒绝）→ plan_name 三模板 →
     * 快照部门/岗位/上级 → 按复盘策略生成 uf_idp_review_period 区间行（允许跳选）→
     * 写 log → 推送上级。
     */
    IdpPlanVO.Detail create(IdpPlanDTO.CreateRequest req);

    /** 列表（接口 2）：scope=mine|subordinate|all，all 仅管理员/维度管理员。 */
    PageResult<IdpPlanVO.Row> list(IdpPlanDTO.ListQuery query);

    /** 详情（接口 3）：四角色可见性在服务层校验（本人/上级/责任人/HR）。 */
    IdpPlanVO.Detail detail(Long planId);

    /** 手动提前结束（接口 9，F11）：只改状态与 end_type=3，不重算进度。 */
    void finish(Long planId, IdpPlanDTO.FinishRequest req);

    /** 作废（接口 10，F15）：status 0/1/2/3 → 5，填原因留痕，通知本人+上级。 */
    void voidPlan(Long planId, IdpPlanDTO.VoidRequest req);

    /** 重新发起的预填数据（接口 11）：仅已作废计划，回填发起弹窗用。 */
    IdpPlanDTO.RelaunchDraft relaunchDraft(Long planId);

    /** 删除（F15）：仅已作废计划，真删计划及全部关联数据，不可恢复。 */
    void deletePlan(Long planId);

    /** 软删除进回收站（2026-12-16）：仅已结束计划；数据原样保留，可恢复。 */
    void trashPlan(Long planId);

    /** 从回收站恢复：同人同期已建新计划（未删）时阻断（40901）。 */
    void restorePlan(Long planId);

    /** 催办（F9）：HR 对未结束计划推本人+上级各一条，log 留痕；幂等 1h 一次。 */
    void urge(Long planId, IdpPlanDTO.UrgeRequest req);

    /**
     * 个人工作台（我的发展页）：待办 + 我的计划 + 下属的计划，一次带回。
     *
     * <p>待办 = 消息提醒的镜像：发过提醒的事都在（填第一部分/填行动计划/合并/复盘/评价），
     * 判据与发提醒的状态机一致，事情办完待办自然消失。按登录人身份算，无入参，
     * 与 {@code myTasks} 同口径防枚举。</p>
     */
    IdpTodoVO.MyView myWorkspace();
}
