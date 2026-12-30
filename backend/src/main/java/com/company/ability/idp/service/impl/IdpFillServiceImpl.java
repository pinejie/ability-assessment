package com.company.ability.idp.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.company.ability.exception.BusinessException;
import com.company.ability.idp.entity.IdpDetail;
import com.company.ability.idp.entity.IdpDraft;
import com.company.ability.idp.entity.IdpDraftCache;
import com.company.ability.idp.entity.IdpGoal;
import com.company.ability.idp.entity.IdpLog;
import com.company.ability.idp.entity.IdpPlan;
import com.company.ability.idp.entity.IdpPlanItem;
import com.company.ability.idp.entity.IdpReviewPeriod;
import com.company.ability.idp.entity.IdpTask;
import com.company.ability.idp.mapper.IdpDetailMapper;
import com.company.ability.idp.mapper.IdpDraftCacheMapper;
import com.company.ability.idp.mapper.IdpDraftMapper;
import com.company.ability.idp.mapper.IdpGoalMapper;
import com.company.ability.idp.mapper.IdpLogMapper;
import com.company.ability.idp.mapper.IdpPlanItemMapper;
import com.company.ability.idp.mapper.IdpPlanMapper;
import com.company.ability.idp.mapper.IdpReviewPeriodMapper;
import com.company.ability.idp.mapper.IdpTaskMapper;
import com.company.ability.idp.service.IdpFillService;
import com.company.ability.idp.service.dto.IdpFillDTO;
import com.company.ability.idp.service.vo.IdpFillVO;
import com.company.ability.idp.service.vo.IdpPlanVO;
import com.company.ability.security.LoginUser;
import com.company.ability.security.UserContext;
import com.company.ability.service.AssessPushService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import javax.sql.DataSource;
import java.sql.Connection;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * IDP 填写流转实现（接口 4~8 + 驳回）。
 *
 * <p>角色口径（§5.2）：第一部分/合并/驳回仅限 {@code leader_resource_id} 本人
 * （不是 HR——T1/T3 明确「仅限上级」）；草稿按 author_role（1 本人/2 上级）各归各。
 * 全部写操作服务层校验 + 同事务写 {@code uf_idp_log}。</p>
 *
 * <p>留痕双轨（D2）：草稿快照存 {@code detail_json}（对比回放用），
 * 动作时间线存 log。2026-12-30 起 R8 撤回废除——合并前（状态 1/2）双方草稿
 * 就地可编辑（saveDraftItem 写回正式快照），「撤回」不再需要。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IdpFillServiceImpl implements IdpFillService {

    /** author_role */
    static final int ROLE_SELF = 1;
    static final int ROLE_LEADER = 2;

    private final IdpPlanMapper planMapper;
    private final IdpGoalMapper goalMapper;
    private final IdpPlanItemMapper planItemMapper;
    private final IdpDraftMapper draftMapper;
    private final IdpDraftCacheMapper draftCacheMapper;
    private final IdpDetailMapper detailMapper;
    private final IdpTaskMapper taskMapper;
    private final IdpReviewPeriodMapper periodMapper;
    private final IdpLogMapper logMapper;
    private final JdbcTemplate jdbc;
    private final DataSource dataSource;

    /** 测试库（H2）标记：行锁方言选择用（懒探测，探一次缓存） */
    private volatile boolean h2Database;

    private boolean isH2() {
        if (!h2ProbeDone) {
            synchronized (this) {
                if (!h2ProbeDone) {
                    try (Connection c = dataSource.getConnection()) {
                        h2Database = c.getMetaData().getDatabaseProductName().toLowerCase().contains("h2");
                    } catch (Exception e) {
                        log.warn("数据库产品探测失败，按 SQL Server 方言处理：{}", e.getMessage());
                    }
                    h2ProbeDone = true;
                }
            }
        }
        return h2Database;
    }

    private volatile boolean h2ProbeDone;
    private final ObjectMapper objectMapper;
    private final AssessPushService pushService;

    // ================================================================ 接口 4：第一部分

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void submitPart1(Long planId, IdpFillDTO.Part1Request req) {
        LoginUser user = requireLogin();
        IdpPlan plan = requirePlanForUpdate(planId);
        requireLeader(plan, user, "第一部分");
        requireStatus(plan, IdpPlanServiceImpl.ST_DRAFT_HR, "第一部分");

        validatePart1(req);

        // 整组覆盖写入（T2/T3 UNIQUE(plan_id, sort)；重复提交以最后一次为准，留痕走 log）
        jdbc.update("DELETE FROM uf_idp_goal WHERE plan_id = ?", planId);
        jdbc.update("DELETE FROM uf_idp_plan_item WHERE plan_id = ?", planId);
        long dimensionId = plan.getDimensionId();
        for (int i = 0; i < req.getGoals().size(); i++) {
            IdpGoal goal = new IdpGoal();
            goal.setDimensionId(dimensionId);
            goal.setPlanId(planId);
            goal.setSort(i + 1);
            goal.setContent(req.getGoals().get(i));
            goalMapper.insert(goal);
        }
        // 手填名撞测评候选列表拦截（Q-4）：「模型里明明有」的项被记成手填会弄脏来源统计
        Set<String> candidateNames = loadCandidateNames(plan);
        // 名称防重全集（跨来源）：测评选的名字由 uf_pa_item 快照解析，这里统一收集比对
        Set<String> resolvedNames = new HashSet<>();
        for (IdpFillDTO.Part1Item src : req.getItems()) {
            String resolved = resolveItemName(src);
            if (!resolvedNames.add(resolved.toLowerCase())) {
                throw new BusinessException(400, "能力项名称重复：「" + resolved + "」，请删除重复项后再提交");
            }
        }
        // 手填项落负数自增 id（-1、-2…按请求内顺序）：第二部分「保存本项」暂存、
        // 合并页扩展字段都按 item_id 关联行，全 0 会让多条手填项互相覆盖/串行；
        // 负数不指向任何测评能力项（下游取类别/档位统一判 > 0），item_source=2 照常统计
        int manualSeq = 0;
        for (int i = 0; i < req.getItems().size(); i++) {
            IdpFillDTO.Part1Item src = req.getItems().get(i);
            boolean manual = resolveSource(src) == 2;
            String resolvedName = resolveItemName(src);
            if (manual && candidateNames.contains(resolvedName.toLowerCase())) {
                throw new BusinessException(400, "该能力项已存在于候选列表，请直接从列表选择：「" + resolvedName + "」");
            }
            IdpPlanItem item = new IdpPlanItem();
            item.setDimensionId(dimensionId);
            item.setPlanId(planId);
            item.setSort(i + 1);
            item.setItemId(manual ? --manualSeq : src.getItemId());
            item.setItemSource(manual ? 2 : 1);
            item.setItemName(resolvedName);
            item.setCurrentLevelName(manual ? null : blankToNull(src.getCurrentLevelName()));
            item.setTargetLevelName(blankToNull(src.getTargetLevelName()));
            item.setBarriers(blankToNull(src.getBarriers()));
            item.setSupportNeeded(blankToNull(src.getSupportNeeded()));
            item.setAchieveWay(blankToNull(src.getAchieveWay()));
            item.setReviewNode(blankToNull(src.getReviewNode()));
            planItemMapper.insert(item);
        }

        // T1：0→1 仅限 leader 本人（上一行已校验）
        jdbc.update("UPDATE uf_idp_plan SET status = 1, update_time = SYSDATETIME()"
                        + " WHERE id = ? AND status = 0", planId);
        writeLog(planId, "提交第一部分", user.resourceId(),
                "绩效目标 " + req.getGoals().size() + " 条，优先发展能力项 " + req.getItems().size() + " 条");
        notify(plan, plan.getResourceId(), ROLE_SELF,
                "您的人才发展计划「" + plan.getPlanName() + "」已由上级完成第一部分，"
                        + "请填写您的发展计划。",
                "/idp/plans/" + planId + "/fill", "/m/idp/plan/" + planId + "/fill");
    }

    /** 手填项必须有名字（去首尾空格）；选定项的名字以 uf_pa_item 快照为准（页面不再传名，防串改） */
    private String resolveItemName(IdpFillDTO.Part1Item src) {
        if (src.getItemId() != null && src.getItemId() > 0) {
            String name = jdbc.queryForObject(
                    "SELECT item_name FROM uf_pa_item WHERE id = ?", String.class, src.getItemId());
            if (name == null || name.isBlank()) {
                throw new BusinessException(400, "能力项 " + src.getItemId() + " 不存在，请重新选择");
            }
            return name;
        }
        if (src.getItemName() == null || src.getItemName().isBlank()) {
            throw new BusinessException(400, "手填能力项必须填写名称");
        }
        return src.getItemName().trim();
    }

    /**
     * 该计划培养对象岗位对应的能力模型候选名称集合（小写、去空格），用于拦截
     * 「手填名撞候选列表」（Q-4：模型里明明有的项被记成手填会弄脏来源统计）。
     * 匹配口径与 IdpOptionServiceImpl.paItems 一致：部门岗位优先，其次通用岗位（department_id IS NULL）。
     * 未配模型 / 没有部门岗位 → 空集合（没有可撞的候选，不拦）。
     */
    private Set<String> loadCandidateNames(IdpPlan plan) {
        // 全程容错查（query 而非 queryForObject）：缺部门/岗位/模型不是错误，只是「没有可撞的候选」
        Map<String, Object> person = jdbc.queryForMap(
                "SELECT departmentid, jobtitle FROM HrmResource WHERE id = ?", plan.getResourceId());
        Object deptId = person.get("departmentid");
        Object jobtitle = person.get("jobtitle");
        String postName = jobtitle == null ? null : jdbc.query(
                "SELECT jobtitlemark FROM HrmJobTitles WHERE id = ?",
                rs -> rs.next() ? rs.getString(1) : null, jobtitle);
        if (deptId == null || postName == null || postName.isBlank()) {
            return Set.of();
        }
        Long postId = jdbc.query(
                "SELECT TOP 1 id FROM uf_pa_post WHERE post_name = ? AND status = 1"
                        + " AND (department_id = ? OR department_id IS NULL)"
                        + " ORDER BY department_id DESC, sort, id",
                rs -> rs.next() ? rs.getLong(1) : null, postName, ((Number) deptId).longValue());
        if (postId == null) {
            return Set.of();
        }
        return jdbc.queryForList(
                "SELECT item_name FROM uf_pa_item WHERE post_id = ? AND status = 1", String.class, postId)
                .stream().filter(n -> n != null && !n.isBlank())
                .map(n -> n.trim().toLowerCase()).collect(Collectors.toSet());
    }


    private static void validatePart1(IdpFillDTO.Part1Request req) {
        // 2026-12-11 需求：绩效目标不设上限，仅要求至少 1 条（@NotEmpty 已拦）
        // 防重（Q-4 已定 2026-12-25）：同计划内按名称去空格比对，跨来源同拦——
        // 原 UX_idp_plan_item_item(plan_id, item_id) 唯一索引已废弃（防重全在这里做，
        // 原索引兜底是 500「服务暂不可用」，对用户不友好）；手填项请求里 item_id 仍传 0，
        // 落库时才转负数自增（见 submitPart1 写库循环）
        Set<Long> picked = new HashSet<>();
        Set<String> allNames = new HashSet<>();
        for (IdpFillDTO.Part1Item item : req.getItems()) {
            if (item.getItemId() == null || item.getItemId() < 0) {
                throw new BusinessException(400, "能力项 ID 非法");
            }
            boolean manual = resolveSource(item) == 2;
            // 目标等级必填（2026-12-16）：uf_idp_plan_item.target_level_name NOT NULL，
            // 空值放过去 insert 直接撞库 500，先在这里拦成可读的 400
            if (item.getTargetLevelName() == null || item.getTargetLevelName().isBlank()) {
                throw new BusinessException(400, "请为每个能力项选择目标等级");
            }
            if (!manual && !picked.add(item.getItemId())) {
                throw new BusinessException(400, "能力项重复选择，请删除重复项后再提交");
            }
            String name = manual ? item.getItemName() : null;
            if (manual && (name == null || name.isBlank())) {
                throw new BusinessException(400, "手填能力项必须填写名称");
            }
            if (name != null) name = name.trim();
            // 名称防重：测评选 + 手填混用同命中（测评项名称由 resolveItemName 从库取，
            // 这里手填名先自比；跨来源对撞在 submitPart1 写入循环里再统一拦一次）
            if (name != null && !name.isBlank() && !allNames.add(name.toLowerCase())) {
                throw new BusinessException(400, "能力项名称重复：「" + name + "」，请删除重复项后再提交");
            }
        }
    }

    /** 来源解析：显式 itemSource 优先；缺省按 itemId 兼容历史调用（>0=测评 / 0=手填） */
    private static int resolveSource(IdpFillDTO.Part1Item item) {
        if (item.getItemSource() != null) {
            if (item.getItemSource() != 1 && item.getItemSource() != 2) {
                throw new BusinessException(400, "能力项来源非法（1=测评选择 / 2=手工填写）");
            }
            return item.getItemSource();
        }
        return item.getItemId() > 0 ? 1 : 2;
    }

    // ================================================================ 接口 5：我的填写页

    @Override
    public IdpFillVO.MyDraft myDraft(Long planId) {
        LoginUser user = requireLogin();
        IdpPlan plan = requirePlan(planId);
        int role = resolveDraftRole(plan, user);

        IdpFillVO.MyDraft vo = new IdpFillVO.MyDraft();
        vo.setPlanId(planId);
        vo.setAuthorRole(role);
        vo.setPlanStatus(plan.getStatus());
        // 周期边界：前端完成时间选择器禁选周期外日期用（2026-12-17 完成时间必须落在计划周期内）
        vo.setPeriodStart(plan.getPeriodStart());
        vo.setPeriodEnd(plan.getPeriodEnd());
        // 页头基础信息（2026-12-16 体验补）：计划名 + 培养对象/上级姓名（姓名现查泛微，部门/岗位是计划快照）
        vo.setPlanName(plan.getPlanName());
        vo.setDepartmentName(plan.getDepartmentName());
        vo.setPostName(plan.getPostName());
        Map<Long, String> names = namesOf(java.util.List.of(plan.getResourceId(), plan.getLeaderResourceId()));
        vo.setResourceName(names.get(plan.getResourceId()));
        vo.setLeaderName(names.get(plan.getLeaderResourceId()));

        IdpDraft draft = draftMapper.selectOne(new LambdaQueryWrapper<IdpDraft>()
                .eq(IdpDraft::getPlanId, planId)
                .eq(IdpDraft::getAuthorRole, role));
        if (draft != null) {
            vo.setSubmitTime(draft.getSubmitTime());
            vo.setItems(parseDraftItems(draft.getDetailJson()));
        } else {
            vo.setSubmitTime(null);
            vo.setItems(List.of());
        }
        // 能力项级暂存（2026-12-19）：每个能力项一条，前端回填时优先于正式草稿
        vo.setCaches(draftCacheMapper.selectList(new LambdaQueryWrapper<IdpDraftCache>()
                        .eq(IdpDraftCache::getPlanId, planId)
                        .eq(IdpDraftCache::getAuthorRole, role))
                .stream().map(c -> {
                    IdpFillVO.DraftCacheGroup g = new IdpFillVO.DraftCacheGroup();
                    g.setItemId(c.getItemId());
                    g.setUpdateTime(c.getUpdateTime());
                    g.setItems(parseDraftItems(c.getDetailJson()));
                    return g;
                }).toList());

        // 填写基础信息：能力项清单来自第一部分（双方共用同一份）
        vo.setPlanItems(planItemMapper.selectList(new LambdaQueryWrapper<IdpPlanItem>()
                        .eq(IdpPlanItem::getPlanId, planId).orderByAsc(IdpPlanItem::getSort))
                .stream().map(i -> {
                    IdpPlanVO.PlanItemRow row = new IdpPlanVO.PlanItemRow();
                    row.setId(i.getId());
                    row.setSort(i.getSort());
                    row.setItemId(i.getItemId());
                    row.setItemName(i.getItemName());
                    row.setItemSource(i.getItemSource());
                    row.setCurrentLevelName(i.getCurrentLevelName());
                    row.setTargetLevelName(i.getTargetLevelName());
                    row.setBarriers(i.getBarriers());
                    row.setSupportNeeded(i.getSupportNeeded());
                    row.setAchieveWay(i.getAchieveWay());
                    row.setReviewNode(i.getReviewNode());
                    return row;
                }).toList());
        // 能力模型类别名（第二步页面按「大类 → 能力项」分块）：一次 JOIN 全带出，
        // 手填项（item_id=0）查不到类别，留 null 由页面归到「其他」
        if (!vo.getPlanItems().isEmpty()) {
            List<Long> itemIds = vo.getPlanItems().stream()
                    .map(IdpPlanVO.PlanItemRow::getItemId)
                    .filter(id -> id != null && id > 0).distinct().toList();
            Map<Long, String> categoryNames = itemIds.isEmpty() ? Map.of()
                    : jdbc.query(
                            "SELECT i.id AS item_id, c.category_name FROM uf_pa_item i"
                                    + " LEFT JOIN uf_pa_category c ON c.id = i.category_id"
                                    + " WHERE i.id IN (" + joinPlaceholders(itemIds.size()) + ")",
                            rs -> {
                                Map<Long, String> m = new HashMap<>();
                                while (rs.next()) {
                                    m.put(rs.getLong("item_id"), rs.getString("category_name"));
                                }
                                return m;
                            },
                            itemIds.toArray());
            for (IdpPlanVO.PlanItemRow row : vo.getPlanItems()) {
                if (row.getItemId() != null && row.getItemId() > 0) {
                    row.setCategoryName(categoryNames.get(row.getItemId()));
                }
            }
        }
        return vo;
    }

    /** 调用者在本计划里是「本人」还是「上级」；两者都不是则越权 */
    private int resolveDraftRole(IdpPlan plan, LoginUser user) {
        if (user.resourceId().equals(plan.getResourceId())) {
            return ROLE_SELF;
        }
        if (user.resourceId().equals(plan.getLeaderResourceId())) {
            return ROLE_LEADER;
        }
        throw new BusinessException(IdpPlanServiceImpl.ERR_FORBIDDEN, "只有培养对象本人或直接上级可以填写发展计划");
    }

    // ================================================================ 接口 6：提交草稿

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void submitDraft(Long planId, IdpFillDTO.DraftRequest req) {
        LoginUser user = requireLogin();
        IdpPlan plan = requirePlanForUpdate(planId);
        int role = resolveDraftRole(plan, user);
        // 2026-12-30 放开：待合并也允许重新提交（覆盖更新）——就地改完不必撤回重走流程
        Integer st = plan.getStatus();
        if (st == null || (st != IdpPlanServiceImpl.ST_BOTH_FILLING && st != IdpPlanServiceImpl.ST_MERGING)) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_STATE_ILLEGAL,
                    "只有「双方填写中」或「待合并」状态可以提交发展计划草稿");
        }

        validateDraftItems(req.getItems());
        validateDueDatesInPeriod(plan, req.getItems().stream()
                .map(IdpFillDTO.DraftItem::getDueDate).toList());

        // UNIQUE(plan_id, author_role)：重复提交覆盖更新（最终快照保留）
        String json = toJson(req.getItems());
        IdpDraft existing = draftMapper.selectOne(new LambdaQueryWrapper<IdpDraft>()
                .eq(IdpDraft::getPlanId, planId)
                .eq(IdpDraft::getAuthorRole, role));
        if (existing != null) {
            existing.setDetailJson(json);
            existing.setSubmitTime(LocalDateTime.now());
            draftMapper.updateById(existing);
        } else {
            IdpDraft draft = new IdpDraft();
            draft.setDimensionId(plan.getDimensionId());
            draft.setPlanId(planId);
            draft.setAuthorRole(role);
            draft.setAuthorResourceId(user.resourceId());
            draft.setDetailJson(json);
            draft.setSubmitTime(LocalDateTime.now());
            draftMapper.insert(draft);
        }
        writeLog(planId, "提交草稿", user.resourceId(),
                (role == ROLE_SELF ? "培养对象" : "直接上级") + "提交发展计划草稿（" + req.getItems().size() + " 行）");
        // 正式提交成功：清掉本人的能力项暂存（暂存只服务「填到一半」）
        draftCacheMapper.delete(new LambdaQueryWrapper<IdpDraftCache>()
                .eq(IdpDraftCache::getPlanId, planId)
                .eq(IdpDraftCache::getAuthorRole, role));

        // T2：双方均提交 → 自动置 2，无人工触发；此时通知上级进合并。
        // 判据不看快照行数：驳回（R9）后原草稿行保留供重填，行还在但那是一轮没走完的旧提交 ——
        // 用 log 数「驳回之后各提交了几次」，双方本轮各至少一次才算齐。
        if (bothSubmittedThisRound(planId)) {
            jdbc.update("UPDATE uf_idp_plan SET status = 2, update_time = SYSDATETIME()"
                            + " WHERE id = ? AND status = 1", planId);
            writeLog(planId, "待合并", user.resourceId(), "双方草稿均已提交，进入合并");
            notify(plan, plan.getLeaderResourceId(), ROLE_LEADER,
                    "「" + plan.getPlanName() + "」双方发展计划均已提交，请对比合并。",
                    "/idp/plans/" + planId + "/merge", "/m/idp/plan/" + planId);
        }
    }

    // ================================================================ 接口 6 附加：能力项级暂存

    /**
     * 按能力项暂存（2026-12-19「保存本项」）：只覆盖该能力项的暂存行，其他能力项不动。
     *
     * <p>半成品允许：不校验四项必填，只拦类别非法 / 责任人格式非法（填了才校验）；
     * 能力项名称与目标等级以第一部分 plan_item 快照为准，不接受前端改写。
     * 不推进计划状态、不写 log；计划状态或本人已正式提交（未撤回）时拒绝。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public LocalDateTime cacheDraftItem(Long planId, IdpFillDTO.DraftCacheRequest req) {
        LoginUser user = requireLogin();
        IdpPlan plan = requirePlanForUpdate(planId);
        int role = resolveDraftRole(plan, user);
        // 2026-12-30 放开：待合并下也能暂存（就地编辑共用同一暂存通道）
        Integer st = plan.getStatus();
        if (st == null || (st != IdpPlanServiceImpl.ST_BOTH_FILLING && st != IdpPlanServiceImpl.ST_MERGING)) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_STATE_ILLEGAL,
                    "只有「双方填写中」或「待合并」状态可以暂存");
        }

        IdpPlanItem planItem = planItemMapper.selectOne(new LambdaQueryWrapper<IdpPlanItem>()
                .eq(IdpPlanItem::getPlanId, planId)
                .eq(IdpPlanItem::getItemId, req.getItemId()));
        if (planItem == null) {
            throw new BusinessException(400, "能力项不属于本计划，请刷新页面后重试");
        }
        IdpDraft submitted = draftMapper.selectOne(new LambdaQueryWrapper<IdpDraft>()
                .eq(IdpDraft::getPlanId, planId)
                .eq(IdpDraft::getAuthorRole, role));
        if (submitted != null) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_STATE_ILLEGAL,
                    "发展计划已提交，请先撤回再编辑");
        }

        List<IdpFillDTO.DraftItem> items = req.getItems();
        for (IdpFillDTO.DraftItem it : items) {
            if (it == null || it.getCategory() == null || it.getCategory() < 1 || it.getCategory() > 3) {
                throw new BusinessException(400, "培养类别非法（1 在岗历练 / 2 他人辅导 / 3 课堂学习）");
            }
            if (it.getOwnerIds() != null && !it.getOwnerIds().isEmpty()) {
                try {
                    IdpOwnerIds.format(it.getOwnerIds());
                } catch (IdpOwnerIds.OwnerIdsFormatException e) {
                    throw new BusinessException(400, e.getMessage());
                }
            }
            it.setItemId(planItem.getItemId());
            it.setItemName(planItem.getItemName());
            it.setTargetLevelName(planItem.getTargetLevelName());
        }
        String json = toJson(items);
        LocalDateTime now = LocalDateTime.now();
        IdpDraftCache existing = draftCacheMapper.selectOne(new LambdaQueryWrapper<IdpDraftCache>()
                .eq(IdpDraftCache::getPlanId, planId)
                .eq(IdpDraftCache::getAuthorRole, role)
                .eq(IdpDraftCache::getItemId, req.getItemId()));
        if (existing != null) {
            existing.setDetailJson(json);
            existing.setUpdateTime(now);
            draftCacheMapper.updateById(existing);
        } else {
            IdpDraftCache cache = new IdpDraftCache();
            cache.setDimensionId(plan.getDimensionId());
            cache.setPlanId(planId);
            cache.setAuthorRole(role);
            cache.setItemId(req.getItemId());
            cache.setDetailJson(json);
            cache.setUpdateTime(now);
            draftCacheMapper.insert(cache);
        }
        return now;
    }

    /**
     * 本轮（最近一次驳回之后，无驳回则全程）双方是否各至少提交过一次草稿。
     *
     * <p>不看快照行的原因见调用点注释；不数 draft 行而数 log 的另一个好处：
     * 同一方重复提交只算最新一次的意图，重复提交不会把计数推过线（用
     * 「最后一次驳回之后的 log」天然限定本轮）。</p>
     */
    private boolean bothSubmittedThisRound(Long planId) {
        Integer selfRound = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = ? AND action = '提交草稿'"
                        + " AND id > COALESCE((SELECT MAX(id) FROM uf_idp_log"
                        + " WHERE plan_id = ? AND action = '驳回'), 0)"
                        + " AND actor_id = (SELECT resource_id FROM uf_idp_plan WHERE id = ?)",
                Integer.class, planId, planId, planId);
        Integer leaderRound = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_idp_log WHERE plan_id = ? AND action = '提交草稿'"
                        + " AND id > COALESCE((SELECT MAX(id) FROM uf_idp_log"
                        + " WHERE plan_id = ? AND action = '驳回'), 0)"
                        + " AND actor_id = (SELECT leader_resource_id FROM uf_idp_plan WHERE id = ?)",
                Integer.class, planId, planId, planId);
        return selfRound != null && selfRound > 0 && leaderRound != null && leaderRound > 0;
    }

    private void validateDraftItems(List<IdpFillDTO.DraftItem> items) {
        for (IdpFillDTO.DraftItem item : items) {
            if (item.getCategory() == null || item.getCategory() < 1 || item.getCategory() > 3) {
                // 2026-12-13 起类别按需选用（70-20-10 仅作搭配参考），此处只拦非法值
                throw new BusinessException(400, "培养类别非法（1 在岗历练 / 2 他人辅导 / 3 课堂学习）");
            }
            try {
                IdpOwnerIds.format(item.getOwnerIds());
            } catch (IdpOwnerIds.OwnerIdsFormatException e) {
                throw new BusinessException(400, e.getMessage());
            }
        }
    }

    /**
     * 完成时间必须落在计划周期内（2026-12-17）。
     *
     * <p>否则任务截止日早于复盘周期起点时：① 首个复盘期复盘的是一个「截止已过」的任务；
     * ② 逾期判定（今天 > plan_due_date 即逾期完成）会把周期内任何完成都误判成逾期。
     * 前端选择器已禁选周期外日期，这里兜底防绕过。</p>
     */
    private void validateDueDatesInPeriod(IdpPlan plan, List<java.time.LocalDate> dueDates) {
        LocalDate start = plan.getPeriodStart();
        LocalDate end = plan.getPeriodEnd();
        if (start == null || end == null) {
            return; // 周期边界缺失（历史脏数据）不拦——交由逾期判定兜底
        }
        for (java.time.LocalDate due : dueDates) {
            if (due != null && (due.isBefore(start) || due.isAfter(end))) {
                throw new BusinessException(400,
                        "完成时间 " + due + " 不在计划周期内（" + start + " ~ " + end
                                + "），请选择周期内的日期");
            }
        }
    }

    // ================================================================ 就地保存（2026-12-30，R8 撤回废除）

    /**
     * 合并前直接改自己已提交的内容（2026-12-30 用户定「修改就是内容可编辑，不是按钮」）：
     * 双方填写对比视图/填写页上自己一侧就地编辑，防抖后调本接口——写回正式草稿
     * （detail_json 内按「能力项 × 类别」块覆盖）并刷新提交时间。R8「撤回限一次」同日废除：
     * 自由编辑后撤回没有存在意义。
     *
     * <p>与 {@link #cacheDraftItem} 的区别：暂存写 uf_idp_draft_cache（半成品区），
     * 本接口写 uf_idp_draft（正式快照）——合并页/详情页/终稿合并读的都是后者，
     * 改完即对上级合并页生效。状态推进不看本接口（T2 只由正式提交触发，
     * 已提交方就地保存不会重复触发状态机）。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public LocalDateTime saveDraftItem(Long planId, IdpFillDTO.DraftCacheRequest req) {
        LoginUser user = requireLogin();
        IdpPlan plan = requirePlanForUpdate(planId);
        int role = resolveDraftRole(plan, user);
        Integer st = plan.getStatus();
        if (st == null || (st != IdpPlanServiceImpl.ST_BOTH_FILLING && st != IdpPlanServiceImpl.ST_MERGING)) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_STATE_ILLEGAL,
                    "只有「双方填写中」或「待合并」状态可以直接修改自己的内容");
        }
        IdpDraft draft = draftMapper.selectOne(new LambdaQueryWrapper<IdpDraft>()
                .eq(IdpDraft::getPlanId, planId)
                .eq(IdpDraft::getAuthorRole, role));
        if (draft == null) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_STATE_ILLEGAL,
                    "您还没有提交过发展计划，请先从「去填写」提交后再改");
        }

        IdpPlanItem planItem = planItemMapper.selectOne(new LambdaQueryWrapper<IdpPlanItem>()
                .eq(IdpPlanItem::getPlanId, planId)
                .eq(IdpPlanItem::getItemId, req.getItemId()));
        if (planItem == null) {
            throw new BusinessException(400, "能力项不属于本计划，请刷新页面后重试");
        }
        List<IdpFillDTO.DraftItem> items = req.getItems();
        for (IdpFillDTO.DraftItem it : items) {
            if (it == null || it.getCategory() == null || it.getCategory() < 1 || it.getCategory() > 3) {
                throw new BusinessException(400, "培养类别非法（1 在岗历练 / 2 他人辅导 / 3 课堂学习）");
            }
            if (it.getOwnerIds() != null && !it.getOwnerIds().isEmpty()) {
                try {
                    IdpOwnerIds.format(it.getOwnerIds());
                } catch (IdpOwnerIds.OwnerIdsFormatException e) {
                    throw new BusinessException(400, e.getMessage());
                }
            }
            it.setItemId(planItem.getItemId());
            it.setItemName(planItem.getItemName());
            it.setTargetLevelName(planItem.getTargetLevelName());
        }

        // 该类别（按 itemId+category）整组覆盖、其余行保留：
        // 就地编辑按「能力项 × 类别」块修改，同块旧行删掉、新行追加；别的块不动。
        List<IdpFillDTO.DraftItem> oldAll = fromJson(draft.getDetailJson());
        Set<Integer> touchedCats = items.stream().map(IdpFillDTO.DraftItem::getCategory)
                .collect(java.util.stream.Collectors.toSet());
        List<IdpFillDTO.DraftItem> kept = oldAll.stream()
                .filter(it -> !(Objects.equals(it.getItemId(), req.getItemId())
                        && touchedCats.contains(it.getCategory())))
                .collect(Collectors.toList());
        kept.addAll(items);
        draft.setDetailJson(toJson(kept));
        draft.setSubmitTime(LocalDateTime.now());
        draftMapper.updateById(draft);
        return draft.getSubmitTime();
    }

    // ================================================================ 驳回（R9）

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void reject(Long planId, IdpFillDTO.RejectRequest req) {
        LoginUser user = requireLogin();
        IdpPlan plan = requirePlanForUpdate(planId);
        requireLeader(plan, user, "驳回");
        requireStatus(plan, IdpPlanServiceImpl.ST_MERGING, "驳回");

        jdbc.update("UPDATE uf_idp_plan SET status = 1, update_time = SYSDATETIME()"
                        + " WHERE id = ? AND status = 2", planId);
        writeLog(planId, "驳回", user.resourceId(), req.getReason());
        // 驳回后双方在原草稿基础上重填：快照行保留（重填覆盖更新）。
        // R8「驳回后视为新一轮填写，撤回次数重新计」——按 log 计撤回数天然重新计。
        String content = "您的人才发展计划「" + plan.getPlanName() + "」被上级驳回，请修改后重新提交。"
                + "驳回理由：" + req.getReason();
        notify(plan, plan.getResourceId(), ROLE_SELF, content,
                "/idp/plans/" + planId + "/fill", "/m/idp/plan/" + planId + "/fill");
        notify(plan, plan.getLeaderResourceId(), ROLE_LEADER, content,
                "/idp/plans/" + planId + "/fill", "/m/idp/plan/" + planId + "/fill");
    }

    // ================================================================ 接口 7：合并页

    @Override
    public IdpFillVO.MergeView mergeView(Long planId) {
        LoginUser user = requireLogin();
        IdpPlan plan = requirePlan(planId);
        requireLeader(plan, user, "合并");
        requireStatus(plan, IdpPlanServiceImpl.ST_MERGING, "合并页");

        IdpFillVO.MergeView vo = new IdpFillVO.MergeView();
        vo.setPlanId(planId);
        vo.setPlanStatus(plan.getStatus());
        // 周期边界：合并页终稿完成时间禁选周期外日期用（与填写页同口径）
        vo.setPeriodStart(plan.getPeriodStart());
        vo.setPeriodEnd(plan.getPeriodEnd());
        // 页头基础信息（2026-12-16 体验补）：与填写页同口径
        vo.setPlanName(plan.getPlanName());
        vo.setDepartmentName(plan.getDepartmentName());
        vo.setPostName(plan.getPostName());
        Map<Long, String> names = namesOf(java.util.List.of(plan.getResourceId(), plan.getLeaderResourceId()));
        vo.setResourceName(names.get(plan.getResourceId()));
        vo.setLeaderName(names.get(plan.getLeaderResourceId()));

        IdpDraft self = draftMapper.selectOne(new LambdaQueryWrapper<IdpDraft>()
                .eq(IdpDraft::getPlanId, planId).eq(IdpDraft::getAuthorRole, ROLE_SELF));
        IdpDraft leader = draftMapper.selectOne(new LambdaQueryWrapper<IdpDraft>()
                .eq(IdpDraft::getPlanId, planId).eq(IdpDraft::getAuthorRole, ROLE_LEADER));
        // 状态 2 的前提是两份都在（T2），这里兜底防御而不是再抛一遍
        vo.setSelfSubmitTime(self == null ? null : self.getSubmitTime());
        vo.setLeaderSubmitTime(leader == null ? null : leader.getSubmitTime());
        vo.setSelfItems(self == null ? List.of() : parseDraftItems(self.getDetailJson()));
        vo.setLeaderItems(leader == null ? List.of() : parseDraftItems(leader.getDetailJson()));
        // 能力项级扩展（第一部分存的）：合并页按 itemId 对齐带入终稿
        vo.setPlanItems(planItemMapper.selectList(new LambdaQueryWrapper<IdpPlanItem>()
                .eq(IdpPlanItem::getPlanId, planId).orderByAsc(IdpPlanItem::getSort))
                .stream().map(i -> {
                    IdpPlanVO.PlanItemRow row = new IdpPlanVO.PlanItemRow();
                    row.setId(i.getId());
                    row.setItemId(i.getItemId());
                    row.setItemName(i.getItemName());
                    row.setItemSource(i.getItemSource());
                    row.setBarriers(i.getBarriers());
                    row.setSupportNeeded(i.getSupportNeeded());
                    row.setAchieveWay(i.getAchieveWay());
                    row.setReviewNode(i.getReviewNode());
                    return row;
                }).toList());

        // 终稿基底：两份草稿的并集（同能力项同类别去重，本人行优先——上级在页面上改）
        List<IdpFillVO.DraftItemRow> base = new ArrayList<>();
        base.addAll(vo.getSelfItems());
        base.addAll(vo.getLeaderItems());
        vo.setMergedItems(base);
        return vo;
    }

    // ================================================================ 接口 8：合并

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void merge(Long planId, IdpFillDTO.MergeRequest req) {
        LoginUser user = requireLogin();
        IdpPlan plan = requirePlanForUpdate(planId);
        requireLeader(plan, user, "合并");
        requireStatus(plan, IdpPlanServiceImpl.ST_MERGING, "合并");
        if (req.getItems().isEmpty()) {
            throw new BusinessException(400, "终稿明细至少 1 行");
        }
        // 完成时间必须落在计划周期内（2026-12-17，与提交草稿同口径；未采用的行不建任务、不校验）
        validateDueDatesInPeriod(plan, req.getItems().stream()
                .map(IdpFillDTO.MergeItem::getDueDate).toList());

        long dimensionId = plan.getDimensionId();
        // T5：全量重建明细（合并只有一次；R10 调整是后续批次的能力，本接口不提供改）
        jdbc.update("DELETE FROM uf_idp_detail WHERE plan_id = ?", planId);
        // 终稿行序：按「能力项 × 类别」分组内递增——入参顺序即展示顺序，不额外排序
        List<IdpDetail> details = new ArrayList<>(req.getItems().size());
        for (int i = 0; i < req.getItems().size(); i++) {
            IdpFillDTO.MergeItem src = req.getItems().get(i);
            if (src.getCategory() == null || src.getCategory() < 1 || src.getCategory() > 3) {
                throw new BusinessException(400, "培养类别非法（1 在岗历练 / 2 他人辅导 / 3 课堂学习）");
            }
            String ownerIds;
            try {
                ownerIds = IdpOwnerIds.format(src.getOwnerIds());
            } catch (IdpOwnerIds.OwnerIdsFormatException e) {
                throw new BusinessException(400, e.getMessage());
            }
            IdpDetail det = new IdpDetail();
            det.setDimensionId(dimensionId);
            det.setPlanId(planId);
            det.setItemId(src.getItemId());
            det.setItemName(src.getItemName());
            det.setTargetLevelName(blankToNull(src.getTargetLevelName()));
            det.setCategory(src.getCategory());
            det.setContent(src.getContent());
            det.setMeasure(src.getMeasure());
            det.setDueDate(src.getDueDate());
            det.setOwnerIds(ownerIds);
            det.setBarriers(blankToNull(src.getBarriers()));
            det.setSupportNeeded(blankToNull(src.getSupportNeeded()));
            det.setAchieveWay(blankToNull(src.getAchieveWay()));
            det.setReviewNode(blankToNull(src.getReviewNode()));
            det.setStatus(0);
            det.setAdopted(1);
            det.setSort(i + 1);
            detailMapper.insert(det);
            details.add(det);
        }

        // 未采用行（2026-12-14：行保留留痕，adopted=0 仅档案展示、不进批次任务）
        if (req.getDroppedItems() != null && !req.getDroppedItems().isEmpty()) {
            int dropSort = req.getItems().size();
            for (IdpFillDTO.MergeItem src : req.getDroppedItems()) {
                if (src.getCategory() == null || src.getCategory() < 1 || src.getCategory() > 3) {
                    throw new BusinessException(400, "培养类别非法（1 在岗历练 / 2 他人辅导 / 3 课堂学习）");
                }
                IdpDetail det = new IdpDetail();
                det.setDimensionId(dimensionId);
                det.setPlanId(planId);
                det.setItemId(src.getItemId());
                det.setItemName(src.getItemName());
                det.setTargetLevelName(blankToNull(src.getTargetLevelName()));
                det.setCategory(src.getCategory());
                // 留痕行保留合并时携带的内容快照；前端置空提交则为空串
                det.setContent(src.getContent());
                det.setMeasure(src.getMeasure());
                det.setDueDate(src.getDueDate() == null ? java.time.LocalDate.now() : src.getDueDate());
                try {
                    det.setOwnerIds(IdpOwnerIds.format(src.getOwnerIds()));
                } catch (IdpOwnerIds.OwnerIdsFormatException e) {
                    det.setOwnerIds("[]");
                }
                det.setStatus(0);
                det.setAdopted(0);
                det.setSort(++dropSort);
                detailMapper.insert(det);
            }
        }

        // T6：初始任务集 = 全量复制明细（内容快照，生成后不可变；不再按区间结转，period_id 记初始区间①）
        // 2026-12-30 修：区间查询绕开维度隔离——计划行已验过归属（发起人维度），
        // 区间是计划的从属数据；合并时浏览器维度可能不同（个人链路不按维度，见
        // IdpPersonalDimensionFreeTest），带隔离过滤会误判「计划没有复盘区间」
        IdpReviewPeriod firstPeriod = periodMapper.selectByPlanIdIgnoreTenant(planId)
                .stream().findFirst().orElse(null);
        if (firstPeriod == null) {
            // 发起时已生成区间；真缺说明数据被手工动过，不能静默生成无区间的计划
            throw new BusinessException(IdpPlanServiceImpl.ERR_STATE_ILLEGAL, "计划没有复盘区间，无法生效，请联系管理员");
        }
        for (IdpDetail det : details) {
            IdpTask task = new IdpTask();
            task.setDimensionId(dimensionId);
            task.setPlanId(planId);
            task.setPeriodId(firstPeriod.getId());
            task.setDetailId(det.getId());
            task.setItemName(det.getItemName());
            task.setCategory(det.getCategory());
            task.setContent(det.getContent());
            task.setMeasure(det.getMeasure());
            task.setOwnerIds(det.getOwnerIds());
            task.setPlanDueDate(det.getDueDate());
            task.setStatus(0);
            task.setStatusSource(0);
            task.setSort(det.getSort());
            taskMapper.insert(task);
        }

        // T3：2→3 仅限上级（上一行已校验）；条件更新兜底并发。
        // 区间状态不再动（两态模型 sql/82：初始 0 未复盘，当前节点由读侧日期+状态实时算）
        int updated = jdbc.update(
                "UPDATE uf_idp_plan SET status = 3, merged_time = SYSDATETIME(), update_time = SYSDATETIME()"
                        + " WHERE id = ? AND status = 2",
                planId);
        if (updated == 0) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_STATE_ILLEGAL, "计划状态已变化，请刷新后重试");
        }
        // 未采用的行留痕（2026-12-14：不采用只是不进正式计划，记录要保留）
        String dropNote = "";
        if (req.getDroppedItems() != null && !req.getDroppedItems().isEmpty()) {
            dropNote = req.getDroppedItems().stream()
                    .map(d -> d.getItemName() + "(类别" + d.getCategory() + ")")
                    .distinct()
                    .collect(java.util.stream.Collectors.joining("、"));
        }
        writeLog(planId, "合并", user.resourceId(),
                "合并终稿 " + req.getItems().size() + " 行，生成区间①批次任务"
                        + (dropNote.isEmpty() ? "" : "；未采用：" + dropNote));
        notify(plan, plan.getResourceId(), ROLE_SELF,
                "「" + plan.getPlanName() + "」已合并生效，进入执行。请按区间复盘。",
                "/idp/plans/" + planId, "/m/idp/plan/" + planId);
    }

    // ================================================================ 公共

    /**
     * 按计划 ID 取计划（2026-12-19 改为「只跟人有关，不跟当前维度有关」）：
     * 不看浏览器当前维度，找到后把本次请求的维度切到计划自己的维度，
     * 后续带租户过滤的读写与 HR 判定都按计划所属维度走。
     */
    /** 写路径专用：行锁版 requirePlan（2027-01 并发控制，先到先得、后到明确报错）。
     *  方言按库选：生产 SQL Server 用 UPDLOCK，测试 H2 用标准 FOR UPDATE（启动时探测一次）。 */
    private IdpPlan requirePlanForUpdate(Long planId) {
        IdpPlan plan = isH2() ? planMapper.selectByIdForUpdateH2(planId) : planMapper.selectByIdForUpdate(planId);
        if (plan == null) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_NOT_FOUND, "计划不存在");
        }
        if (plan.getDeleted() != null && plan.getDeleted() == 1) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_NOT_FOUND, "计划不存在");
        }
        return plan;
    }

    private IdpPlan requirePlan(Long planId) {
        IdpPlan plan = planMapper.selectByIdIgnoreTenant(planId);
        if (plan == null) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_NOT_FOUND, "计划不存在");
        }
        // 回收站中的计划对外不可见（2026-12-16）：填写/合并/撤回/驳回全被拦
        if (plan.getDeleted() != null && plan.getDeleted() == 1) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_NOT_FOUND, "计划不存在");
        }
        IdpPlanServiceImpl.switchToPlanDimension(plan);
        return plan;
    }

    /** T1/T3 的「仅限上级」：不是 leader 本人直接 40903（HR 也不行——合并是上级的活） */
    private void requireLeader(IdpPlan plan, LoginUser user, String what) {
        if (!user.resourceId().equals(plan.getLeaderResourceId())) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_FORBIDDEN, "只有直接上级可以" + what);
        }
    }

    private void requireStatus(IdpPlan plan, int expected, String what) {
        if (plan.getStatus() == null || plan.getStatus() != expected) {
            throw new BusinessException(IdpPlanServiceImpl.ERR_STATE_ILLEGAL,
                    "当前状态不允许" + what + "（计划状态 " + statusName(plan.getStatus()) + "）");
        }
    }

    private static String joinPlaceholders(int n) {
        return String.join(",", java.util.Collections.nCopies(n, "?"));
    }

    /** 批量查姓名（页头基础信息用，与 IdpPlanServiceImpl.namesOf 同式） */
    private Map<Long, String> namesOf(List<Long> ids) {
        List<Long> distinct = ids.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        String in = distinct.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(","));
        return jdbc.queryForList("SELECT id, lastname FROM HrmResource WHERE id IN (" + in + ")")
                .stream().collect(java.util.stream.Collectors.toMap(
                        m -> ((Number) m.get("id")).longValue(),
                        m -> (String) m.get("lastname")));
    }

    private static String statusName(Integer status) {
        return switch (status == null ? -1 : status) {
            case 0 -> "待上级填写";
            case 1 -> "双方填写中";
            case 2 -> "待合并";
            case 3 -> "执行中";
            case 4 -> "已结束";
            case 5 -> "已作废";
            default -> "未知";
        };
    }

    private LoginUser requireLogin() {
        LoginUser user = UserContext.currentOrNull();
        if (user == null) {
            throw new BusinessException(401, "未登录");
        }
        return user;
    }

    /**
     * 留痕走 INSERT，dimension_id 必须显式赋值：无维度授权的参与者（上级/培养对象）
     * 请求不带 X-Dimension-Id，DimensionContext 为空时租户拦截器不注入，
     * 裸插会撞 uf_idp_log.dimension_id NOT NULL（2026-12-10 链路实测踩中）。
     */
    private void writeLog(Long planId, String action, Long actorId, String detail) {
        IdpLog logRow = new IdpLog();
        logRow.setDimensionId(planDimensionOf(planId));
        logRow.setPlanId(planId);
        logRow.setAction(action);
        logRow.setActorId(actorId);
        logRow.setDetail(detail);
        logMapper.insert(logRow);
    }

    private Long planDimensionOf(Long planId) {
        Long dim = jdbc.query(
                "SELECT dimension_id FROM uf_idp_plan WHERE id = ?",
                rs -> rs.next() ? rs.getLong(1) : null, planId);
        return dim != null && dim != 0 ? dim : null;
    }

    /**
     * 推送（Q14 §8.6.4 口径）：失败不回滚主流程。走 {@code writeSingle}
     * ——外部模块经代理调 {@code insert} 会真开 REQUIRES_NEW 换连接（见第一批结论）。
     */
    private void notify(IdpPlan plan, Long receiverId, int role, String content, String pcPath, String mobilePath) {
        try {
            pushService.writeSingle(receiverId, null, "IDP 计划进展",
                    content, null,
                    new AssessPushService.FillPaths(pcPath, mobilePath),
                    AssessPushService.Hint.CLICK_AND_ENTRY);
        } catch (Exception e) {
            log.error("IDP 推送失败 planId={}, receiverId={}", plan.getId(), receiverId, e);
        }
    }

    /** detail_json ⇄ 明细行：快照里带 ownerIds 字符串，读侧解析成姓名引用 */
    private List<IdpFillVO.DraftItemRow> parseDraftItems(String json) {
        List<IdpFillDTO.DraftItem> items = fromJson(json);
        Map<Long, String> nameCache = new HashMap<>();
        List<IdpFillVO.DraftItemRow> rows = new ArrayList<>(items.size());
        for (IdpFillDTO.DraftItem item : items) {
            IdpFillVO.DraftItemRow row = new IdpFillVO.DraftItemRow();
            row.setItemId(item.getItemId());
            row.setItemName(item.getItemName());
            row.setTargetLevelName(item.getTargetLevelName());
            row.setCategory(item.getCategory());
            row.setContent(item.getContent());
            row.setMeasure(item.getMeasure());
            row.setDueDate(item.getDueDate());
            row.setBarriers(item.getBarriers());
            row.setSupportNeeded(item.getSupportNeeded());
            row.setAchieveWay(item.getAchieveWay());
            row.setReviewNode(item.getReviewNode());
            String ownerIds;
            try {
                ownerIds = IdpOwnerIds.format(item.getOwnerIds());
            } catch (IdpOwnerIds.OwnerIdsFormatException e) {
                // 历史快照脏数据按原样透出，不再拦（读侧宽容）
                ownerIds = "[]";
            }
            row.setOwnerIds(ownerIds);
            List<IdpPlanVO.OwnerRef> owners = new ArrayList<>();
            for (Long rid : IdpOwnerIds.parse(ownerIds)) {
                String name = nameCache.computeIfAbsent(rid, id ->
                        jdbc.queryForObject(
                                "SELECT lastname FROM HrmResource WHERE id = ?", String.class, id));
                IdpPlanVO.OwnerRef ref = new IdpPlanVO.OwnerRef();
                ref.setResourceId(rid);
                ref.setName(name);
                owners.add(ref);
            }
            row.setOwners(owners);
            rows.add(row);
        }
        return rows;
    }

    private String toJson(List<IdpFillDTO.DraftItem> items) {
        try {
            return objectMapper.writeValueAsString(items);
        } catch (Exception e) {
            throw new BusinessException(500, "草稿序列化失败：" + e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private List<IdpFillDTO.DraftItem> fromJson(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json,
                    objectMapper.getTypeFactory().constructCollectionType(List.class, IdpFillDTO.DraftItem.class));
        } catch (Exception e) {
            log.error("草稿快照反序列化失败，按空处理：{}", e.getMessage());
            return List.of();
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
