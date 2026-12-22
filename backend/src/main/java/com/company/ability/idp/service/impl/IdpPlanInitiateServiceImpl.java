package com.company.ability.idp.service.impl;

import com.company.ability.context.DimensionContext;
import com.company.ability.dto.PageResult;
import com.company.ability.exception.BusinessException;
import com.company.ability.idp.service.IdpPlanInitiateService;
import com.company.ability.idp.service.vo.IdpPlanInitiateVO;
import com.company.ability.security.LoginUser;
import com.company.ability.security.UserContext;
import com.company.ability.service.AdminService;
import com.company.ability.service.AssessDimensionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;

/**
 * 计划发起页实现（2026-12-22）：泛微侧「新入职 + HR 勾选要培养」人员列表。
 *
 * <p>泛微侧功能尚未做：当前只做 HR 权限校验，固定返回空分页。
 * TODO 泛微侧就绪后在此补取数：数据源 = 泛微新入职人员 ∩ HR 勾选的要培养名单，
 *      返回字段公司/部门/岗位/姓名（公司取 HrmSubCompany.subcompanyname，
 *      部门取 HrmDepartment.departmentmark，岗位取 HrmJobTitles.jobtitlemark，姓名 HrmResource.lastname），
 *      并按 pageNum/pageSize 分页（参照 IdpPlanServiceImpl.list 的 OFFSET/FETCH 写法）。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IdpPlanInitiateServiceImpl implements IdpPlanInitiateService {

    /** 与 IdpPlanServiceImpl.ERR_FORBIDDEN 同值：无 HR 权限 */
    static final int ERR_FORBIDDEN = 40903;

    private final AdminService adminService;
    private final AssessDimensionService dimensionService;

    @Override
    public PageResult<IdpPlanInitiateVO.CandidateRow> listCandidates(Integer pageNum, Integer pageSize) {
        LoginUser user = requireLogin();
        // HR 身份：系统管理员 ∪ 本维度维度管理员（与 IdpPlanServiceImpl.requireHr 同口径）
        long dimensionId = DimensionContext.getOrDefault();
        if (!adminService.isAdmin(user.loginid())
                && !dimensionService.isDimensionAdmin(dimensionId, user.resourceId())) {
            throw new BusinessException(ERR_FORBIDDEN, "只有 HR/管理员可以执行该操作");
        }

        int num = pageNum == null ? 1 : Math.max(1, pageNum);
        int size = pageSize == null ? 10 : Math.min(100, Math.max(1, pageSize));
        // 泛微侧数据源未就绪：暂时没有待发起人员，返回空分页
        return new PageResult<>(Collections.emptyList(), 0L, num, size);
    }

    private LoginUser requireLogin() {
        LoginUser user = UserContext.currentOrNull();
        if (user == null) {
            throw new BusinessException(401, "未登录");
        }
        return user;
    }
}
