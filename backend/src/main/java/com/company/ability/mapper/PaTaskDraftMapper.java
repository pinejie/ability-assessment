package com.company.ability.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.company.ability.entity.PaTaskDraft;
import org.apache.ibatis.annotations.Mapper;

/**
 * 发起测评草稿 Mapper（sql/87）。
 *
 * <p>表已在 {@code MyBatisPlusConfig.TENANT_TABLES} 登记，增删查改自动带 dimension_id；
 * 「只能动自己的草稿」由服务层显式 eq {@code creator_id} —— 拦截器只管租户，不管人。</p>
 */
@Mapper
public interface PaTaskDraftMapper extends BaseMapper<PaTaskDraft> {
}
