package com.company.ability.service;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;

/**
 * 人员「能不能进系统」的判据。
 *
 * <p><b>为什么单独抽出来</b>：这条判据原来散在三个地方，写死成「loginid 非空」——
 * {@link RaterEligibilityService}（发起时校验评价人）、{@code SsoLoginServiceImpl}
 * （登录时查人）、OA 侧 {@code PushMsgJob}（发送前查接收人）。三处一旦不一致，
 * 就会出现「发起时说能登、实际登不进」或「消息发了但没人能看到」这类静默事故。</p>
 *
 * <p><b>判据只有一条：在岗，且有工号。</b>（2026-11-26 定稿）</p>
 *
 * <p>原来这里按维度的 {@code sso_match_field} 在 loginid / workcode 之间切 ——
 * 泛微维度看登录名、其它系统看工号。那样做的后果是「能不能登录」取决于
 * 那一段时间配置页上选了什么，而实测 164 人的登录名与工号不同，选错一栏
 * 就是一批人静默登不进来。现在全系统只有工号一个口径：工号是人事数据里
 * 覆盖最全的标识（老库在岗 2309 人 100% 有工号，登录名只有 773 人有），
 * 所以「有工号」既是最宽松的、也是唯一不会配错的门槛。</p>
 *
 * <p><b>为什么这个类不再依赖任何 Service</b>：判据里已经没有「按维度查配置」这回事，
 * 原先注入的 {@code DimensionIntegrationService} 随之去掉 —— 一个纯函数不给测试留
 * 打桩的余地，反而更容易验证。</p>
 */
@Component
public class PersonStatusPolicy {

    /**
     * 在岗状态：0=试用期 1=正式 2=临时 3=试用延期。
     *
     * <p>4=已解聘 5=已离职 6=已退休 7=已失效 一律不算。
     * 这个集合必须与 {@code SsoLoginServiceImpl.ACTIVE_STATUSES} 的 SQL 字面量
     * （"0,1,2,3"）保持一致，改一处就要改另一处。</p>
     */
    public static final Set<Integer> ACTIVE_STATUSES = Set.of(0, 1, 2, 3);

    /** 与上面的集合同源的 SQL 片段，供原生查询直接拼 */
    public static final String ACTIVE_STATUSES_SQL = "0,1,2,3";

    /** 认人的那一列。全系统唯一，不再是配置项 */
    public static final String IDENTITY_FIELD = "workcode";

    /** 这个人在提示语里的中文说法（含前面的空格，供直接拼接） */
    public static final String IDENTITY_LABEL = " 工号";

    /**
     * 这个人有没有可用于登录的身份值（＝有没有工号）。
     *
     * @param row 人员行，必须包含 {@code workcode} 列
     */
    public boolean hasIdentity(Map<String, Object> row) {
        if (row == null) {
            return false;
        }
        Object value = row.get(IDENTITY_FIELD);
        return value != null && !String.valueOf(value).trim().isEmpty();
    }

    /** 是否在岗 */
    public boolean isActive(Object status) {
        return status instanceof Number n && ACTIVE_STATUSES.contains(n.intValue());
    }
}
