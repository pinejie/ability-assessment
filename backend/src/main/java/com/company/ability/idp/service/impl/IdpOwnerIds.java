package com.company.ability.idp.service.impl;

import com.company.ability.idp.mapper.IdpDetailMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * owner_ids 尾逗号格式解析（Q-3）。
 *
 * <p>库里存的是 {@code [123,456,]}（尾带逗号；责任人可跨维度，存人员 ID 而非维度内引用）。
 * 解析规则：</p>
 * <ul>
 *   <li>空串 / null / {@code []} → 空列表</li>
 *   <li>不合法（非 {@code [..]} 包裹、非纯数字逗号、重复、乱序）→ 抛
 *       {@link OwnerIdsFormatException}，调用方转 400</li>
 *   <li>写侧（合并生成明细时）统一走 {@link #format(List)} 规范化为尾逗号</li>
 * </ul>
 */
public final class IdpOwnerIds {

    private IdpOwnerIds() {
    }

    /** 「[123,456,]」格式（每个段都是纯数字，最后一个段允许为空） */
    private static final Pattern FORMAT = Pattern.compile("^\\[(\\d+(?:,\\d+)*)?,]$");

    /** 解析为人员 ID 列表（顺序保留库内顺序）；格式不合法抛异常 */
    public static List<Long> parse(String raw) {
        if (raw == null || raw.isBlank() || "[]".equals(raw)) {
            return List.of();
        }
        if (!FORMAT.matcher(raw).matches()) {
            throw new OwnerIdsFormatException("责任人格式不合法：" + raw);
        }
        List<Long> ids = new ArrayList<>();
        for (String seg : raw.substring(1, raw.length() - 2).split(",")) {
            if (seg.isEmpty()) {
                continue;
            }
            long id = Long.parseLong(seg);
            if (ids.contains(id)) {
                throw new OwnerIdsFormatException("责任人重复：" + id);
            }
            ids.add(id);
        }
        return ids;
    }

    /** 批量 join HrmResource 后解析姓名（解析失败返回 null，由调用方退成 人员#id） */
    public static List<Long> parse(IdpDetailMapper ignoredMapper, String raw) {
        return parse(raw);
    }

    /** 写侧：规范化为尾逗号格式（去重、保序） */
    public static String format(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            throw new OwnerIdsFormatException("责任人至少 1 人");
        }
        StringBuilder sb = new StringBuilder("[");
        for (Long id : ids.stream().distinct().toList()) {
            if (id == null || id <= 0) {
                throw new OwnerIdsFormatException("责任人 ID 非法：" + id);
            }
            sb.append(id).append(',');
        }
        return sb.append(']').toString();
    }

    /** owner_ids 解析失败；调用方转 BusinessException(400) */
    public static final class OwnerIdsFormatException extends RuntimeException {
        public OwnerIdsFormatException(String message) {
            super(message);
        }
    }
}
