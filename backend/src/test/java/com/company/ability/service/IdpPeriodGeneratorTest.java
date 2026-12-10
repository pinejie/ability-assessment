package com.company.ability.service;

import com.company.ability.idp.service.impl.IdpPeriodGenerator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 复盘区间生成（纯组件单测，不起 Spring 上下文）。
 *
 * <p>重点是三种策略的口径：跨年月份窗口、末周截断、自定义衔接校验
 * 与「允许跳过周期首尾」（v0.2.2 放宽）。</p>
 */
@DisplayName("复盘区间生成测试")
class IdpPeriodGeneratorTest {

    private final IdpPeriodGenerator gen = new IdpPeriodGenerator();

    @Test
    @DisplayName("按月：跨年周期（2026-11 ~ 2027-02）的月份号取自窗口起始月")
    void byMonthCrossYear() {
        List<IdpPeriodGenerator.Interval> r = gen.byMonth(
                LocalDate.of(2026, 11, 15), LocalDate.of(2027, 2, 28), List.of(11, 2));
        assertEquals(2, r.size());
        // 11 月窗口：起始截断到周期起始日
        assertEquals(LocalDate.of(2026, 11, 15), r.get(0).start());
        assertEquals(LocalDate.of(2026, 11, 30), r.get(0).end());
        // 2 月窗口：截止截断到周期截止日
        assertEquals(LocalDate.of(2027, 2, 1), r.get(1).start());
        assertEquals(LocalDate.of(2027, 2, 28), r.get(1).end());
        assertEquals(r.get(1).end(), r.get(1).deadline());
        // period_no 连续编号
        assertEquals(1, r.get(0).periodNo());
        assertEquals(2, r.get(1).periodNo());
    }

    @Test
    @DisplayName("按月：月份选项含跨年（monthOptions）")
    void monthOptionsCrossYear() {
        assertEquals(List.of(11, 12, 1, 2),
                gen.monthOptions(LocalDate.of(2026, 11, 1), LocalDate.of(2027, 2, 28)));
    }

    @Test
    @DisplayName("按月：勾选周期外月份拒绝")
    void byMonthRejectsOutsideMonth() {
        IdpPeriodGenerator.IntervalValidationException e = assertThrows(
                IdpPeriodGenerator.IntervalValidationException.class,
                () -> gen.byMonth(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 3, 31), List.of(5)));
        assertTrue(e.getMessage().contains("5"));
    }

    @Test
    @DisplayName("按周：第 w 周从周期起始日 + (w-1)*7 起，末周截断")
    void byWeekWindows() {
        // 1/1 ~ 1/20（20 天 = 3 周，第 3 周 1/15 ~ 1/20）
        List<IdpPeriodGenerator.Interval> r = gen.byWeek(
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 20), List.of(1, 3));
        assertEquals(LocalDate.of(2026, 1, 1), r.get(0).start());
        assertEquals(LocalDate.of(2026, 1, 7), r.get(0).end());
        assertEquals(LocalDate.of(2026, 1, 15), r.get(1).start());
        assertEquals(LocalDate.of(2026, 1, 20), r.get(1).end(), "末周截断到周期截止日");
    }

    @Test
    @DisplayName("按周：周次号超出周期覆盖范围拒绝")
    void byWeekRejectsOutOfRange() {
        assertThrows(IdpPeriodGenerator.IntervalValidationException.class,
                () -> gen.byWeek(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 14), List.of(3)));
    }

    @Test
    @DisplayName("自定义：衔接校验（上一区间截止+1 = 下一起始）")
    void customContiguity() {
        LocalDate s = LocalDate.of(2026, 3, 1);
        LocalDate e = LocalDate.of(2026, 3, 31);
        // 衔接：1-10 / 11-20（21-31 留空窗，v0.2.2 允许）
        List<IdpPeriodGenerator.Interval> ok = gen.custom(s, e, List.of(
                new LocalDate[]{LocalDate.of(2026, 3, 11), LocalDate.of(2026, 3, 20)},
                new LocalDate[]{LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 10)}));
        assertEquals(2, ok.size());
        assertEquals(LocalDate.of(2026, 3, 1), ok.get(0).start());
        assertEquals(LocalDate.of(2026, 3, 20), ok.get(1).end());

        // 不衔接（3/12 起）拒绝，提示正确衔接日
        IdpPeriodGenerator.IntervalValidationException bad = assertThrows(
                IdpPeriodGenerator.IntervalValidationException.class,
                () -> gen.custom(s, e, List.of(
                        new LocalDate[]{LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 10)},
                        new LocalDate[]{LocalDate.of(2026, 3, 12), LocalDate.of(2026, 3, 20)})));
        assertTrue(bad.getMessage().contains("2026-03-11"), bad.getMessage());
    }

    @Test
    @DisplayName("自定义：允许跳过周期首尾，但区间内起止必须在周期中")
    void customMustStayInPeriod() {
        LocalDate s = LocalDate.of(2026, 3, 1);
        LocalDate e = LocalDate.of(2026, 3, 31);
        // 跳过首尾 OK
        assertDoesNotThrow(() -> gen.custom(s, e, List.of(
                new LocalDate[]{LocalDate.of(2026, 3, 5), LocalDate.of(2026, 3, 12)},
                new LocalDate[]{LocalDate.of(2026, 3, 13), LocalDate.of(2026, 3, 25)})));
        // 起始早于周期拒绝
        assertThrows(IdpPeriodGenerator.IntervalValidationException.class,
                () -> gen.custom(s, e, List.<LocalDate[]>of(
                        new LocalDate[]{LocalDate.of(2026, 2, 25), LocalDate.of(2026, 3, 5)})));
        // 起始晚于截止拒绝
        assertThrows(IdpPeriodGenerator.IntervalValidationException.class,
                () -> gen.custom(s, e, List.<LocalDate[]>of(
                        new LocalDate[]{LocalDate.of(2026, 3, 10), LocalDate.of(2026, 3, 5)})));
    }

    @Test
    @DisplayName("按月/按周/自定义：空勾选一律拒绝")
    void emptySelectionsRejected() {
        LocalDate s = LocalDate.of(2026, 3, 1);
        LocalDate e = LocalDate.of(2026, 3, 31);
        assertThrows(IdpPeriodGenerator.IntervalValidationException.class,
                () -> gen.byMonth(s, e, List.of()));
        assertThrows(IdpPeriodGenerator.IntervalValidationException.class,
                () -> gen.byWeek(s, e, null));
        assertThrows(IdpPeriodGenerator.IntervalValidationException.class,
                () -> gen.custom(s, e, List.of()));
    }
}
