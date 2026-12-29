package com.company.ability.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 填写页数据（方案 17 §7.2）。
 *
 * <p>与旧 {@code AssessTaskVO.FillPage} 的差别：<b>没有标准分、没有要求等级</b>。
 * 旧页面让人「和标准比」，新页面只让人「按行为描述挑一档」，
 * 把要求等级摆在眼前会诱导评价人往那个等级上靠。</p>
 */
@Data
public class PaFillPageVO {

    /** FILLING / SUBMITTED / VOIDED / CANCELLED / PERIOD_CLOSED */
    private String status;

    private String message;

    /**
     * 任务已完成但本页尚未提交（2026-12-29）：目前只有自评补交这一种形态 ——
     * 非自评在任务完成后会被闸门拦住，根本到不了这里。前端据此显示「仍可提交」的提示条。
     */
    private Boolean taskDone;

    private Long taskId;
    private Long raterId;

    /** SELF / LEADER / RATER360 */
    private String raterType;

    private String raterTypeName;

    private String targetName;
    private String deptName;

    /** 岗位名（部门+岗位），报告与页面都要靠它定位「按哪套尺子评」 */
    private String postName;

    private Integer year;
    private String dimensionName;

    /** 截止测评日期 = 年度最后一天（该年 12 月 31 日）；纯展示口径，任务不因它自动关闭 */
    private java.time.LocalDate deadlineDate;

    /** 该身份能看到的全部能力项（按类别 + 排序号） */
    private List<PaFillItemVO> items;

    /** 已存草稿 {itemId: levelId} */
    private java.util.Map<Long, Long> draft;

    /** 草稿版本，暂存时原样带回 */
    private Integer draftVersion;

    /** 已写的评价意见（直接上级 / 360 才有，自评恒为 null） */
    private String comment;

    /**
     * 该身份是否有「评价意见」这一步：直接上级与 360 测评人有，自评没有（口径 #14）。
     * 前端据此决定要不要显示这一栏 —— 与「必填」是两件事。
     */
    private Boolean commentEnabled;

    /**
     * 该身份是否<b>必须</b>写评语：仅直接上级（2026-11-28 调整）。
     * 360 测评人的意见为选填 —— 他们是平级/协作方，被要求写一段文字容易敷衍成
     * 「挺好」「无」，对报告没有价值；不写就不在报告里出现，比逼出一句废话好。
     */
    private Boolean commentRequired;

    /** 本任务整体进度：让评价人知道为什么还要等 */
    private Integer submittedCount;
    private Integer raterTotal;

    /** 权重合计（百分数），≠100% 时页面给黄色提醒（口径 #2） */
    private BigDecimal weightTotal;

    /**
     * 提交时间。已提交（SUBMITTED）时前端展示成回执页的「提交于」，
     * 是评价人对「我到底交了没有」最直接的凭据；未提交时为 null。
     */
    private java.time.LocalDateTime submitTime;
}
