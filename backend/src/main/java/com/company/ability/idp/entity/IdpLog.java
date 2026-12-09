package com.company.ability.idp.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * IDP 操作留痕。原则：所有状态流转在写主表的同时写一条 log，同事务。
 */
@Data
@TableName("uf_idp_log")
public class IdpLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long dimensionId;

    private Long planId;

    /** 发起/提交第一部分/提交草稿/合并/复盘/评价/提前结束/作废/提醒发送… */
    private String action;

    private Long actorId;

    /** 动作快照（作废原因、复盘摘要等） */
    private String detail;

    private LocalDateTime createTime;
}
