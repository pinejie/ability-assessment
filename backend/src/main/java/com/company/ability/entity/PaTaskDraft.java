package com.company.ability.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 发起测评草稿（`uf_pa_task_draft`，sql/87）。
 *
 * <p>发起页（年度/被测人/岗位 + 360 按项选人）填到一半误关页面就全丢了，
 * 这张表让前端改一下存一下（防抖自动保存），进页恢复。</p>
 *
 * <p><b>一人一份</b>：UNIQUE(dimension_id, creator_id)，重复保存整份覆盖。
 * 草稿是「我选到一半的东西」，跨人可见没有意义；「维度 + 发起人」同时兜住
 * 租户隔离与个人隔离 —— 前者已由 TENANT_TABLES 拦截器自动拼，后者服务层显式 eq。</p>
 *
 * <p><b>年度关闭即过期</b>：{@code year} 单独落列（payload 里也有一份），
 * 恢复时先查该年度是否仍在进行中，关了就当没这草稿（读接口返回空 + 删行）。
 * 年度翻篇不许把去年的选人带进新年份，这是需求方明确的口径。</p>
 */
@Data
@TableName("uf_pa_task_draft")
public class PaTaskDraft {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属维度（类租户），插入时由租户拦截器自动填充 */
    private Long dimensionId;

    /** 发起人 HrmResource.id，草稿按人隔离 */
    private Long creatorId;

    /** 草稿归属年度；年度关闭即过期（恢复接口据此判） */
    private Integer year;

    /** 整份表单快照（年度/人员/岗位/360 逐项名单，含姓名，恢复不用反查） */
    private String payloadJson;

    private LocalDateTime updateTime;
}
