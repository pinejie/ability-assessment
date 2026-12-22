package com.company.ability.idp.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.company.ability.context.DimensionContext;
import com.company.ability.entity.PaItem;
import com.company.ability.entity.PaItemLevel;
import com.company.ability.entity.PaPost;
import com.company.ability.entity.PaSheet;
import com.company.ability.entity.PaSheetItem;
import com.company.ability.exception.BusinessException;
import com.company.ability.idp.entity.IdpPlan;
import com.company.ability.idp.mapper.IdpPlanMapper;
import com.company.ability.idp.service.IdpOptionService;
import com.company.ability.idp.service.vo.IdpOptionVO;
import com.company.ability.mapper.PaItemLevelMapper;
import com.company.ability.mapper.PaItemMapper;
import com.company.ability.mapper.PaPostMapper;
import com.company.ability.service.PaModelService;
import com.company.ability.service.PaPostService;
import com.company.ability.utils.PaItemLevelScale;
import com.company.ability.vo.PaModelVO;
import com.company.ability.vo.PaPostVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * IDP 选项实现（接口 15/16/17）。
 *
 * <p>只读 {@code uf_pa_*} 与 {@code HrmResource}，不写任何测评表（§2 模块边界）。</p>
 *
 * <p>岗位匹配口径（Q-1）：先查人员的泛微部门 + 泛微岗位（{@code HrmResource.jobtitle}），
 * 再按 {@code uf_pa_post.post_name = 泛微岗位名} 找同一部门（或全公司通用岗位）的
 * 测评岗位 —— {@code uf_pa_post} 里存的岗位名是项目自有的 {@code post_name}，
 * 与泛微 {@code jobtitlemark} 靠人工保持一致，这是测评发起同款做法（测评侧由 HR 在
 * 页面上直接选岗位，不用名字对齐；IDP 发起只选人，所以这里必须按名字对齐一次）。
 * 匹配不到返回 {@code paPostId=null}，候选为空，上级手填（不拦发起）。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IdpOptionServiceImpl implements IdpOptionService {

    private final JdbcTemplate jdbc;
    private final PaPostMapper postMapper;
    private final PaItemMapper itemMapper;
    private final PaItemLevelMapper levelMapper;
    private final IdpPlanMapper planMapper;
    private final PaPostService paPostService;
    private final PaModelService paModelService;

    // ================================================================ 填第一部分页的按计划取数（2026-12-19）

    /**
     * 按计划 ID 找计划并把本次请求的维度切到计划自己的维度。
     * 与 IdpPlanServiceImpl.requirePlan 同口径：填第一部分的是上级（通常没有维度授权），
     * 浏览器当前维度也不一定对，所以取数必须按计划所属维度走，而不是按请求头。
     */
    private IdpPlan requirePlanSwitchDimension(Long planId) {
        IdpPlan plan = planId == null ? null : planMapper.selectByIdIgnoreTenant(planId);
        if (plan == null) {
            throw new BusinessException(40904, "计划不存在");
        }
        if (plan.getDeleted() != null && plan.getDeleted() == 1) {
            throw new BusinessException(40904, "计划不存在");
        }
        IdpPlanServiceImpl.switchToPlanDimension(plan);
        return plan;
    }

    @Override
    public IdpOptionVO.PaItemsResult paItemsForPlan(Long planId) {
        IdpPlan plan = requirePlanSwitchDimension(planId);
        return paItems(plan.getResourceId());
    }

    @Override
    public List<PaPostVO> postsForPlan(Long planId, Long departmentId, boolean genericOnly) {
        requirePlanSwitchDimension(planId);
        return genericOnly ? paPostService.listGenericPosts() : paPostService.listPosts(departmentId);
    }

    @Override
    public PaModelVO postModelForPlan(Long planId, Long postId) {
        requirePlanSwitchDimension(planId);
        return paModelService.getModel(postId);
    }

    @Override
    public IdpOptionVO.PaItemsResult paItems(Long resourceId) {
        IdpOptionVO.PaItemsResult result = new IdpOptionVO.PaItemsResult();
        result.setResourceId(resourceId);

        Map<String, Object> person = jdbc.queryForMap(
                "SELECT r.lastname, r.departmentid, r.jobtitle,"
                        + " r.managerid, m.lastname AS leader_name,"
                        + " d.departmentmark AS dept_name, t.jobtitlemark AS post_name"
                        + " FROM HrmResource r"
                        + " LEFT JOIN HrmDepartment d ON d.id = r.departmentid"
                        + " LEFT JOIN HrmJobTitles t ON t.id = r.jobtitle"
                        + " LEFT JOIN HrmResource m ON m.id = r.managerid"
                        + " WHERE r.id = ?", resourceId);
        result.setResourceName((String) person.get("lastname"));
        Object deptId = person.get("departmentid");
        result.setDepartmentId(deptId == null ? null : ((Number) deptId).longValue());
        result.setDepartmentName((String) person.get("dept_name"));
        Object postId = person.get("jobtitle");
        result.setPostId(postId == null ? null : ((Number) postId).longValue());
        String postName = (String) person.get("post_name");
        result.setPostName(postName);

        // 直接上级带出（与 create 的快照同源 HrmResource.managerid，带出的值发起时落库一致）；
        // 缺组织关系给 message 不拦发起 —— create 里没有上级会明确报错，由 HR 手选或补数据
        Object mgrId = person.get("managerid");
        String leaderName = (String) person.get("leader_name");
        long mgr = mgrId == null ? 0 : ((Number) mgrId).longValue();
        if (mgr > 0 && leaderName != null) {
            result.setLeaderResourceId(mgr);
            result.setLeaderName(leaderName);
        } else {
            result.setLeaderMessage("该人员在 OA 中未维护直接上级，请手动选择或先在泛微补齐组织关系");
        }

        result.setItems(List.of());
        if (postName == null || postName.isBlank() || result.getDepartmentId() == null) {
            // 没有部门或泛微岗位：无法匹配能力模型，候选空（手填）
            return result;
        }

        // 部门岗位优先，其次全公司通用岗位（departmentId=null，与测评发起同款语义）
        PaPost paPost = postMapper.selectList(new LambdaQueryWrapper<PaPost>()
                        .eq(PaPost::getPostName, postName)
                        .eq(PaPost::getStatus, 1)
                        .and(w -> w.eq(PaPost::getDepartmentId, result.getDepartmentId())
                                .or().isNull(PaPost::getDepartmentId))
                        .orderByAsc(PaPost::getSort).orderByAsc(PaPost::getId))
                .stream().findFirst().orElse(null);
        if (paPost == null) {
            log.info("IDP 能力项候选：人员 {} 的岗位「{}」未配置能力模型，候选空（手填）", resourceId, postName);
            return result;
        }
        result.setPaPostId(paPost.getId());

        List<PaItem> items = itemMapper.selectList(new LambdaQueryWrapper<PaItem>()
                .eq(PaItem::getPostId, paPost.getId())
                .eq(PaItem::getStatus, 1)
                .orderByAsc(PaItem::getCategoryId).orderByAsc(PaItem::getSort).orderByAsc(PaItem::getId));
        if (items.isEmpty()) {
            return result;
        }

        Map<Long, String> categoryNames = jdbc.queryForList(
                        "SELECT id, category_name FROM uf_pa_category WHERE post_id = ?",
                        paPost.getId()).stream()
                .collect(Collectors.toMap(m -> ((Number) m.get("id")).longValue(),
                        m -> (String) m.get("category_name"), (a, b) -> a));

        List<PaItemLevel> levels = levelMapper.selectList(new LambdaQueryWrapper<PaItemLevel>()
                .in(PaItemLevel::getItemId, items.stream().map(PaItem::getId).toList())
                .orderByAsc(PaItemLevel::getSort).orderByAsc(PaItemLevel::getId));
        Map<Long, List<PaItemLevel>> levelsByItem = levels.stream()
                .collect(Collectors.groupingBy(PaItemLevel::getItemId));

        // Q-2 当前等级：按人查最近一次已出分测评的逐项得分，命中该项等级刻度
        Map<Long, BigDecimal> latestScores = latestItemScores(resourceId);

        List<IdpOptionVO.ItemRow> rows = new ArrayList<>(items.size());
        for (PaItem item : items) {
            IdpOptionVO.ItemRow row = new IdpOptionVO.ItemRow();
            row.setItemId(item.getId());
            row.setItemName(item.getItemName());
            row.setDefinition(item.getDefinition());
            row.setCategoryId(item.getCategoryId());
            row.setCategoryName(categoryNames.get(item.getCategoryId()));
            List<PaItemLevel> itemLevels = levelsByItem.getOrDefault(item.getId(), List.of());
            row.setLevels(itemLevels.stream().map(l -> {
                IdpOptionVO.LevelRow lr = new IdpOptionVO.LevelRow();
                lr.setLevelId(l.getId());
                lr.setLevelName(l.getLevelName());
                lr.setScore(l.getScore());
                lr.setSort(l.getSort());
                return lr;
            }).toList());
            BigDecimal score = latestScores.get(item.getId());
            row.setCurrentLevelName(score == null ? null : PaItemLevelScale.resolve(
                    itemLevels.stream()
                            .filter(l -> l.getScore() != null)
                            .map(l -> new PaItemLevelScale.Point(l.getScore(),
                                    PaItemLevelScale.stripPrefix(l.getLevelName())))
                            .toList(),
                    score));
            rows.add(row);
        }
        result.setItems(rows);
        return result;
    }

    /**
     * 本人最近一次已出分测评的逐项得分（Q-2）：一次测评一个快照，不多次平均。
     * 取该人 {@code uf_pa_sheet} 里最近一条 {@code status=2}（已算分）的卷。
     */
    private Map<Long, BigDecimal> latestItemScores(long resourceId) {
        List<Map<String, Object>> sheets = jdbc.queryForList(
                "SELECT TOP 1 id FROM uf_pa_sheet"
                        + " WHERE resource_id = ? AND status = 2"
                        + " ORDER BY id DESC", resourceId);
        if (sheets.isEmpty()) {
            return Map.of();
        }
        long sheetId = ((Number) sheets.get(0).get("id")).longValue();
        return jdbc.queryForList(
                        "SELECT item_id, item_score FROM uf_pa_sheet_item WHERE sheet_id = ?", sheetId)
                .stream()
                .filter(m -> m.get("item_score") != null)
                .collect(Collectors.toMap(
                        m -> ((Number) m.get("item_id")).longValue(),
                        m -> new BigDecimal(m.get("item_score").toString()),
                        (a, b) -> a));
    }

    @Override
    public List<IdpOptionVO.LevelRow> itemLevels(Long itemId) {
        return levelMapper.selectList(new LambdaQueryWrapper<PaItemLevel>()
                        .eq(PaItemLevel::getItemId, itemId)
                        .orderByAsc(PaItemLevel::getSort).orderByAsc(PaItemLevel::getId))
                .stream().map(l -> {
                    IdpOptionVO.LevelRow row = new IdpOptionVO.LevelRow();
                    row.setLevelId(l.getId());
                    row.setLevelName(l.getLevelName());
                    row.setScore(l.getScore());
                    row.setSort(l.getSort());
                    return row;
                }).toList();
    }

    @Override
    public List<IdpOptionVO.CandidateRow> candidates(Long departmentId) {
        String sql = "SELECT r.id, r.lastname, r.departmentid, d.departmentmark AS dept_name,"
                + " r.jobtitle, t.jobtitlemark AS post_name,"
                + " r.managerid, m.lastname AS manager_name"
                + " FROM HrmResource r"
                + " LEFT JOIN HrmDepartment d ON d.id = r.departmentid"
                + " LEFT JOIN HrmJobTitles t ON t.id = r.jobtitle"
                + " LEFT JOIN HrmResource m ON m.id = r.managerid"
                + " WHERE ISNULL(r.status, -1) IN (0, 1, 2, 3)";
        Object[] args;
        if (departmentId != null) {
            sql += " AND r.departmentid = ?";
            args = new Object[]{departmentId};
        } else {
            args = new Object[0];
        }
        sql += " ORDER BY r.lastname";
        return jdbc.queryForList(sql, args).stream().map(m -> {
            IdpOptionVO.CandidateRow row = new IdpOptionVO.CandidateRow();
            row.setResourceId(((Number) m.get("id")).longValue());
            row.setName((String) m.get("lastname"));
            Object dept = m.get("departmentid");
            row.setDepartmentId(dept == null ? null : ((Number) dept).longValue());
            row.setDepartmentName((String) m.get("dept_name"));
            Object jt = m.get("jobtitle");
            row.setPostId(jt == null ? null : ((Number) jt).longValue());
            row.setPostName((String) m.get("post_name"));
            Object mgr = m.get("managerid");
            row.setManagerId(mgr == null || ((Number) mgr).longValue() <= 0
                    ? null : ((Number) mgr).longValue());
            row.setManagerName((String) m.get("manager_name"));
            return row;
        }).toList();
    }
}
