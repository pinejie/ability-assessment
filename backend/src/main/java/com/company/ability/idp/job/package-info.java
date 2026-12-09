/**
 * IDP 定时任务 IdpScheduleJob（补偿扫描模式，单类多扫描段 S1-S5，全部幂等）。
 * 扫描逻辑见 02 文档 §7（S4 周期到期以末区间 MAX(period_end) 为准，v0.2.2）。
 */
package com.company.ability.idp.job;
