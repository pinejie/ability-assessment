package com.company.ability.idp.service.impl;

import org.springframework.stereotype.Component;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 复盘区间生成（HR 发起时一次性生成全部区间行，§3.4）。
 *
 * <p>口径（01 需求 v0.3.1/v0.3.2）：</p>
 * <ul>
 *   <li><b>按月</b>：只接受周期覆盖的月份号；每勾选月一个区间（首末月按周期起止截断）。</li>
 *   <li><b>按周</b>：第 1 周 = 周期起始日起的 7 天，依次编号；只接受周期内存在的周次号；
 *       末周不足 7 天截到周期截止日。截止日 = 该周末（末周 = 周期截止日）。</li>
 *   <li><b>自定义</b>：逐区间起止日，须在周期内、相邻衔接（上一区间截止日 + 1 天 =
 *       下一区间起始日）。</li>
 *   <li><b>允许跳选</b>：勾选集合即区间集合，不强制铺满；未勾选段不生成区间行。
 *       自动结束（周期到）= 最后一个勾选区间验收完成。</li>
 * </ul>
 *
 * <p>截止日（{@code review_deadline}）：按月 = 月末（首末截断月 = 截断日）；按周 = 该周末；
 * 自定义 = 区间截止日。</p>
 */
@Component
public class IdpPeriodGenerator {

    /** 一个已校验的复盘区间 */
    public record Interval(int periodNo, LocalDate start, LocalDate end, LocalDate deadline) {
    }

    /** 校验失败的业务原因；调用方转 BusinessException(409) */
    public static final class IntervalValidationException extends RuntimeException {
        public IntervalValidationException(String message) {
            super(message);
        }
    }

    /**
     * 按月策略：months 为勾选的月份号（允许跳选），周期内不存在的月份号直接拒绝。
     *
     * <p>周期可能跨年（如 2026-11 ~ 2027-02），同一个月份号（如 1 月）只对应一个窗口，
     * 所以先算好全部窗口、再按勾选月份匹配 —— 顺序按窗口的时间先后排，
     * 不按月份号排（月份号在跨年周期里是循环的，按号排会把 1 月排到 11 月前面）。</p>
     */
    public List<Interval> byMonth(LocalDate periodStart, LocalDate periodEnd, List<Integer> months) {
        if (months == null || months.isEmpty()) {
            throw new IntervalValidationException("请至少勾选一个复盘月份");
        }
        List<LocalDate[]> candidates = monthWindowsInPeriod(periodStart, periodEnd);
        List<LocalDate[]> picked = new ArrayList<>();
        for (LocalDate[] window : candidates) {
            int m = window[0].getMonthValue();
            if (months.contains(m)) {
                picked.add(window);
            }
        }
        // 周期内不存在的月份号也要拦（候选月份都没有就一定是勾错了）
        if (picked.size() != months.stream().distinct().count()) {
            List<Integer> available = candidates.stream().map(w -> w[0].getMonthValue()).toList();
            Integer missing = months.stream().distinct().filter(m -> !available.contains(m)).findFirst()
                    .orElseThrow(() -> new IntervalValidationException("勾选的月份与计划周期不一致"));
            throw new IntervalValidationException(
                    "勾选的月份 " + missing + " 不在计划周期 " + periodStart + " ~ " + periodEnd + " 内");
        }
        List<Interval> result = new ArrayList<>();
        int no = 0;
        for (LocalDate[] window : picked) {
            no++;
            result.add(new Interval(no, window[0], window[1], window[1]));
        }
        return result;
    }

    /** 按月时周期内覆盖的月份号（供前端/服务端派生选项，含跨年） */
    public List<Integer> monthOptions(LocalDate periodStart, LocalDate periodEnd) {
        return monthWindowsInPeriod(periodStart, periodEnd).stream()
                .map(w -> w[0].getMonthValue()).toList();
    }

    /**
     * 按周策略：weeks 为勾选的周次号（1 起，第 1 周 = 周期起始日起 7 天）。
     * 允许跳选；周次号超出周期覆盖范围直接拒绝。
     */
    public List<Interval> byWeek(LocalDate periodStart, LocalDate periodEnd, List<Integer> weeks) {
        if (weeks == null || weeks.isEmpty()) {
            throw new IntervalValidationException("请至少勾选一个复盘周次");
        }
        int totalWeeks = countWeeks(periodStart, periodEnd);
        List<Integer> sorted = weeks.stream().distinct().sorted().toList();
        if (sorted.get(sorted.size() - 1) > totalWeeks || sorted.get(0) < 1) {
            throw new IntervalValidationException(
                    "勾选的周次超出范围：周期 " + periodStart + " ~ " + periodEnd + " 共 " + totalWeeks + " 周");
        }
        List<Interval> result = new ArrayList<>();
        int no = 0;
        for (int w : sorted) {
            LocalDate start = periodStart.plusDays((long) (w - 1) * 7);
            LocalDate end = start.plusDays(6);
            if (end.isAfter(periodEnd)) {
                end = periodEnd; // 末周不足 7 天截断
            }
            no++;
            result.add(new Interval(no, start, end, end));
        }
        return result;
    }

    /** 按周时周期内覆盖的周次总数（派生选项用） */
    public int countWeeks(LocalDate periodStart, LocalDate periodEnd) {
        long days = java.time.temporal.ChronoUnit.DAYS.between(periodStart, periodEnd) + 1;
        return (int) ((days + 6) / 7);
    }

    /**
     * 自定义策略：逐区间起止日。校验：
     * ① 每个区间起止均在周期内；② 起始 <= 截止；③ 相邻衔接（上一区间截止日 + 1 天 = 下一区间起始日）；
     * ④ 按起始日升序排列后再校验衔接（用户可能乱序填写）。允许跳过周期首尾（v0.2.2 放宽）。
     */
    public List<Interval> custom(LocalDate periodStart, LocalDate periodEnd,
                                 List<LocalDate[]> raw) {
        if (raw == null || raw.isEmpty()) {
            throw new IntervalValidationException("请至少填写一个复盘区间");
        }
        List<LocalDate[]> sorted = raw.stream()
                .sorted(Comparator.comparing(w -> w[0]))
                .toList();
        for (int i = 0; i < sorted.size(); i++) {
            LocalDate start = sorted.get(i)[0];
            LocalDate end = sorted.get(i)[1];
            if (start.isBefore(periodStart) || end.isAfter(periodEnd)) {
                throw new IntervalValidationException(
                        "区间" + (i + 1) + "（" + start + " ~ " + end + "）起止不得超出计划周期 "
                                + periodStart + " ~ " + periodEnd);
            }
            if (start.isAfter(end)) {
                throw new IntervalValidationException("区间" + (i + 1) + " 起始日期晚于截止日期");
            }
            if (i > 0 && !sorted.get(i - 1)[1].plusDays(1).equals(start)) {
                throw new IntervalValidationException(
                        "区间" + (i + 1) + "：应从 " + sorted.get(i - 1)[1].plusDays(1)
                                + " 开始（与上一区间衔接）");
            }
        }
        List<Interval> result = new ArrayList<>();
        int no = 0;
        for (LocalDate[] w : sorted) {
            no++;
            result.add(new Interval(no, w[0], w[1], w[1]));
        }
        return result;
    }

    /** 周期覆盖的各月窗口（首末月按周期起止截断），升序 */
    private List<LocalDate[]> monthWindowsInPeriod(LocalDate periodStart, LocalDate periodEnd) {
        List<LocalDate[]> result = new ArrayList<>();
        LocalDate cursor = periodStart.withDayOfMonth(1);
        while (!cursor.isAfter(periodEnd)) {
            LocalDate start = cursor.isBefore(periodStart) ? periodStart : cursor;
            LocalDate monthEnd = cursor.plusMonths(1).minusDays(1);
            LocalDate end = monthEnd.isAfter(periodEnd) ? periodEnd : monthEnd;
            result.add(new LocalDate[]{start, end});
            cursor = cursor.plusMonths(1);
        }
        return result;
    }

    /** 周末（周日）；末周截断时截止日就是周期截止日（调用方已截断） */
    @SuppressWarnings("unused")
    private static LocalDate sundayOf(LocalDate date) {
        return date.with(java.time.temporal.TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
    }
}
