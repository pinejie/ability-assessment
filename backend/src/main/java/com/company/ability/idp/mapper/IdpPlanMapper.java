package com.company.ability.idp.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.company.ability.idp.entity.IdpPlan;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * IDP IdpPlan Mapper
 */
@Mapper
public interface IdpPlanMapper extends BaseMapper<IdpPlan> {

    /**
     * 按 ID 查计划，<b>不带租户（维度）过滤</b>（2026-12-19）。
     *
     * <p>个人链路（待办/填写/合并/复盘/评价）只跟人有关：只要是我的计划/待办，
     * 浏览器当前维度是什么都能打开。调用方必须先经此查到计划，再把
     * {@code DimensionContext} 切到计划自己的维度——后续所有带租户过滤的查询
     * 与权限判定都以计划所属维度为准。权限（谁可读/谁可写）仍由各服务层校验。</p>
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM uf_idp_plan WHERE id = #{id}")
    IdpPlan selectByIdIgnoreTenant(@Param("id") Long id);

    /**
     * 按 ID 查计划并加更新行锁（2027-01 填报/合并并发控制）。
     *
     * <p>写路径（第一部分/提交/暂存/就地保存/驳回/合并）统一先经此取计划，
     * 把「校验状态」与「写入」变成原子，防止查完状态后被并发操作抢先改状态。</p>
     *
     * <p>两种方言：SQL Server 用 {@code WITH (UPDLOCK, ROWLOCK)}（只阻塞其它写，
     * 普通 SELECT 不受影响）；H2（测试库）不认这个语法，用标准 {@code FOR UPDATE}
     * 等价实现——测试是单线程事务内回滚，锁语义等价即可。</p>
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM uf_idp_plan WITH (UPDLOCK, ROWLOCK) WHERE id = #{id}")
    IdpPlan selectByIdForUpdate(@Param("id") Long id);

    /** H2 方言版（仅测试）：标准 FOR UPDATE 行锁，语义与 selectByIdForUpdate 等价 */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM uf_idp_plan WHERE id = #{id} FOR UPDATE")
    IdpPlan selectByIdForUpdateH2(@Param("id") Long id);
}
