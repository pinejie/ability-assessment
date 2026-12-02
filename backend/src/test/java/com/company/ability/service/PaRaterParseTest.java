package com.company.ability.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「评价主体」解析口径。
 *
 * <p>2026-12-02 定：<b>除了「直接上级」，其余一律算 360</b>。
 * 这里不再维护 360 那边的词表 —— 客户会写「同级」「协作方」「子公司反馈」「用餐者」
 * 「会议室使用部门」，列不全。只认上级、剩下的有字就算 360，写成什么都不会漏。</p>
 *
 * <p>下面第一组数据是<b>库里真实出现过的全部写法</b>（2026-12-01 全表去重）。
 * 新口径上线后这些值原样重导必须得到同样的结果，所以逐条锁死。</p>
 */
class PaRaterParseTest {

    /** 上级 + 别的评价方 → 两边都要 */
    @ParameterizedTest(name = "{0} → leader=1, 360=1")
    @ValueSource(strings = {
            "直接上级+同级",
            "直接上级+考试/测评",
            "直接上级+绩效数据",
            "直接上级+协作方",
            "部门负责人+直接上级",
            "直接上级 + 子公司反馈",
            "直接上级 + 协作方反馈",
            "直接上级 + 数字化办",
            "直接上级 + 用餐者",
            "直接上级 + 子公司安环负责人",
            "直接上级 + 财务复核",
            "直接上级 + 人力资源部",
            "直接上级 + 安全盾平台数据",
            "子公司关联部门 + 直接上级",
            "直接上级 + 子公司关联部门",
            "直接上级 + OA执行记录",
            "直接上级 + 安环部事故档案",
            "直接上级 + 安环部整改台账",
            "直接上级 + 关联部门",
            "直接上级 + 关联部门反馈",
            "直接上级 + 关联部门满意度",
            "直接上级 + 会议室使用部门",
            "直接上级 + 检测/体检报告",
            "直接上级 + 检评系统数据",
            "直接上级 + 来访",
            "直接上级 + 平台数据",
            "直接上级 + 360评价",
            "直接上级＋360 测评人",
            "直接上级＋跨部门360",
            "内部客户360＋直接上级",
            "跨部门360＋直接上级",
    })
    void leaderPlusOtherMeansBoth(String text) {
        assertArrayEquals(new int[]{1, 1}, PaImportDraftAssembler.parseRater(text),
                "「" + text + "」扣掉上级后还有内容，按口径必须也算 360");
    }

    /** 只有上级（含括号注解）→ 只由上级评 */
    @ParameterizedTest(name = "{0} → leader=1, 360=0")
    @ValueSource(strings = {
            "直接上级",
            "上级",
            "主管",
            "领导",
            // 括号里是在说明「这个上级是谁」，不是第二个评价方
            "直接上级（人力资源部主任）",
            "直接上级（检评部主管）",
            "直接上级（安环部主任）",
            "直接上级(财务经理)",
    })
    void leaderOnly(String text) {
        assertArrayEquals(new int[]{1, 0}, PaImportDraftAssembler.parseRater(text),
                "「" + text + "」里没有第二个评价方，不该被算成 360");
    }

    /** 没有上级、光有别人 → 只做 360 */
    @ParameterizedTest(name = "{0} → leader=0, 360=1")
    @ValueSource(strings = {
            "360 测评人",
            "内部客户360",
            "同级",
            "协作方",
            "跨部门360",
    })
    void rater360Only(String text) {
        assertArrayEquals(new int[]{0, 1}, PaImportDraftAssembler.parseRater(text));
    }

    /**
     * 分隔符不参与判定。
     *
     * <p>客户写 {@code +}、{@code ＋}、{@code \}、{@code 、}、{@code ，}、{@code ;}、
     * {@code &}，或者干脆不写分隔符，结果必须一样 —— 早先靠「按分隔符切段」的方案
     * 就是在这上面翻车的：列不全分隔符，漏一个就少一个评价方。</p>
     */
    @ParameterizedTest(name = "分隔符「{0}」不影响判定")
    @ValueSource(strings = {"+", "＋", "\\", "/", "、", "，", ",", ";", "；", "&", "＆", "|", "·", "-", "和", ""})
    void separatorsDoNotMatter(String sep) {
        assertArrayEquals(new int[]{1, 1}, PaImportDraftAssembler.parseRater("直接上级" + sep + "同级"),
                "分隔符「" + sep + "」下仍应认出两个评价方");
    }

    /**
     * 整串既没有上级、也没有任何残余内容 → null，交给必答问题，不猜默认值。
     *
     * <p>注意「按公司惯例」这类<b>不</b>在这里：它不含上级，按「非上级即 360」的口径
     * 就是一个 360 评价方（虽然意思含糊，但规则上归 360 更安全 —— 多问一个人，
     * 好过悄悄把它当上级评）。真正无解的是空值、纯标点、纯装饰符。</p>
     */
    @Test
    @DisplayName("空白或纯标点 → null，交给必答问题")
    void unparseableReturnsNull() {
        assertNull(PaImportDraftAssembler.parseRater("——"));
        assertNull(PaImportDraftAssembler.parseRater("+"));
        assertNull(PaImportDraftAssembler.parseRater("   "));
        assertNull(PaImportDraftAssembler.parseRater(null));
    }

    @Test
    @DisplayName("既没上级、内容也不是已知评价方 → 按口径算 360，不静默丢弃")
    void unknownWordIsTreatedAsRater360() {
        // 「按公司惯例」不含上级，扣完标点还剩内容 —— 规则上就是另一个评价方。
        // 旧实现会整串认不出、标 -1；新口径下它至少不会把这一项悄悄变成「只有上级评」。
        assertArrayEquals(new int[]{0, 1}, PaImportDraftAssembler.parseRater("按公司惯例"));
    }

    @Test
    @DisplayName("只有标点的残余不算评价方")
    void punctuationOnlyIsNotARater() {
        // 括号剥掉后只剩分隔符：不能因为「剩下的不是空字符串」就判成 360
        assertArrayEquals(new int[]{1, 0}, PaImportDraftAssembler.parseRater("直接上级+"));
        assertArrayEquals(new int[]{1, 0}, PaImportDraftAssembler.parseRater("直接上级（ ）"));
    }

    @Test
    @DisplayName("全角３６０ 与半角等价")
    void fullWidthDigits() {
        assertArrayEquals(new int[]{1, 1}, PaImportDraftAssembler.parseRater("直接上级＋３６０"));
    }

    // ------------------------------------------------------------------ 提示类

    @ParameterizedTest(name = "数据源「{0}」被标出来")
    @ValueSource(strings = {
            "直接上级+考试/测评",
            "直接上级+绩效数据",
            "直接上级 + 检评系统数据",
            "直接上级 + OA执行记录",
            "直接上级 + 安环部事故档案",
            "直接上级 + 平台数据",
            "直接上级 + 检测/体检报告",
    })
    void dataSourceIsFlagged(String text) {
        assertTrue(PaImportDraftAssembler.raterDependsOnDataSource(text),
                "「" + text + "」依赖的是数据不是人，要出提醒");
    }

    @ParameterizedTest(name = "「{0}」不是数据源")
    @ValueSource(strings = {"直接上级", "直接上级+同级", "直接上级+协作方", "360 测评人", "内部客户360"})
    void notDataSource(String text) {
        assertFalse(PaImportDraftAssembler.raterDependsOnDataSource(text));
    }

    @Test
    @DisplayName("两个上级层级要被标出来（系统只有一个上级槽位）")
    void extraLeaderIsFlagged() {
        assertTrue(PaImportDraftAssembler.raterHasExtraLeader("部门负责人+直接上级"));
        assertTrue(PaImportDraftAssembler.raterHasExtraLeader("子公司安环负责人 + 直接上级"));
        assertFalse(PaImportDraftAssembler.raterHasExtraLeader("直接上级+同级"));
        assertFalse(PaImportDraftAssembler.raterHasExtraLeader("直接上级"));
    }

    // ------------------------------------------------------------------ 回答落值

    @ParameterizedTest(name = "回答「{0}」→ {1},{2}")
    @CsvSource({
            "直接上级, 1, 0",
            "360 测评人, 0, 1",
            "两者都要, 1, 1",
            "都要, 1, 1",
            "同级, 0, 1",
            "协作方, 0, 1",
            "两个都要, 1, 1",
    })
    void parseAnswer(String answer, int leader, int r360) {
        assertArrayEquals(new int[]{leader, r360}, PaImportService.parseRaterAnswer(answer));
    }

    @Test
    @DisplayName("答非所问 → null，问题留着继续问，不退回默认值")
    void unparseableAnswerReturnsNull() {
        assertNull(PaImportService.parseRaterAnswer("随便吧"));
        assertNull(PaImportService.parseRaterAnswer(""));
        assertNull(PaImportService.parseRaterAnswer(null));
    }
}
