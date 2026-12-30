package com.company.ability.idp.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.company.ability.idp.entity.IdpReviewPeriod;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * IDP IdpReviewPeriod Mapper
 */
@Mapper
public interface IdpReviewPeriodMapper extends BaseMapper<IdpReviewPeriod> {

    /**
     * 按计划查区间（免维度隔离，2026-12-30）：区间是计划行的从属数据，
     * 计划归属已在上层验过；合并/复盘时浏览器维度可能与计划维度不同
     * （个人链路不按维度），带隔离过滤会误判「计划没有复盘区间」。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM uf_idp_review_period WHERE plan_id = #{planId} ORDER BY period_no")
    List<IdpReviewPeriod> selectByPlanIdIgnoreTenant(@Param("planId") Long planId);
}
