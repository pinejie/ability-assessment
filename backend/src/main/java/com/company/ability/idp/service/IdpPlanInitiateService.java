package com.company.ability.idp.service;

import com.company.ability.dto.PageResult;
import com.company.ability.idp.service.vo.IdpPlanInitiateVO;

/**
 * 计划发起页（2026-12-22 新增）：泛微侧「新入职 + HR 勾选要培养」的待发起人员列表。
 *
 * <p>泛微侧功能尚未做：当前实现只做 HR 权限校验并返回空分页（页面显示空态）；
 * 等泛微侧出数据源后，只需在 {@code IdpPlanInitiateServiceImpl.listCandidates} 里补取数逻辑。</p>
 */
public interface IdpPlanInitiateService {

    /**
     * 待发起人员列表（分页）。仅 HR/维度管理员可访问。
     */
    PageResult<IdpPlanInitiateVO.CandidateRow> listCandidates(Integer pageNum, Integer pageSize);
}
