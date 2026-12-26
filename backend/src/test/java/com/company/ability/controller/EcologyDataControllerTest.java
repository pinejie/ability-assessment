package com.company.ability.controller;

import com.company.ability.context.DimensionContext;
import com.company.ability.dto.PageResult;
import com.company.ability.dto.Result;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 人员搜索的 SQL 形状。
 *
 * <p>这个接口服务于发起页的「被测人」与「360 测评人」两处。被测人默认仍搜全量在岗人员，
 * 但可以传 {@code departmentIds} 收窄到「已配置岗位的部门」；360 测评人不传，保持全量
 * （跨部门评价本就是 360 的语义）。用例守的是「别把年度过滤偷偷加回来」、
 * 「部门白名单只在传了才生效」以及「base 与 count 条件必须一致」。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class EcologyDataControllerTest {

    private static final long DIM = 3L;

    @Mock
    private JdbcTemplate jdbcTemplate;

    @Mock
    private com.company.ability.service.AssessDimensionService assessDimensionService;

    private EcologyDataController controller;

    @BeforeEach
    void setUp() {
        controller = new EcologyDataController();
        ReflectionTestUtils.setField(controller, "jdbcTemplate", jdbcTemplate);
        ReflectionTestUtils.setField(controller, "assessDimensionService", assessDimensionService);
        DimensionContext.set(DIM);

        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(0L);
        when(jdbcTemplate.queryForList(anyString(), any(Object[].class))).thenReturn(List.of());
    }

    @AfterEach
    void tearDown() {
        DimensionContext.clear();
    }

    @Test
    @DisplayName("不按年度/人员映射过滤（被测人与 360 测评人都能搜全量在岗人员）")
    void searchKeepsFullPool() {
        controller.pageSearchResources("王", 1, 30, null, false, false);

        String baseSql = captureBaseSql();
        assertThat(baseSql).doesNotContain("uf_pa_person_post");
        assertThat(baseSql).doesNotContain("uf_assess_period");
    }

    @Test
    @DisplayName("只绑定 keyword 两个参数，其后是分页的 offset/size")
    void bindsOnlyKeywordParams() {
        controller.pageSearchResources("王", 1, 30, null, false, false);

        ArgumentCaptor<Object[]> params = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate, atLeastOnce()).queryForList(anyString(), params.capture());

        // JdbcPageHelper 在业务参数之后追加 offset 与 pageSize
        assertThat(params.getValue()).hasSize(4);
        assertThat(params.getValue()[0]).isEqualTo("%王%");
        assertThat(params.getValue()[1]).isEqualTo("%王%");
    }

    // ================================================================ 部门白名单

    @Test
    @DisplayName("传了 departmentIds 才加部门条件；不传则完全不过滤（360 仍搜全量）")
    void departmentFilterOnlyWhenGiven() {
        controller.pageSearchResources("王", 1, 30, null, false, false);
        assertThat(captureBaseSql()).doesNotContain("r.departmentid IN");

        controller.pageSearchResources("王", 1, 30, List.of(), false, false);
        assertThat(captureBaseSql()).doesNotContain("r.departmentid IN");
    }

    @Test
    @DisplayName("部门白名单同时进 base 与 count，且参数排在 LIKE 之前")
    void departmentFilterInBothSqlAndParamsFirst() {
        controller.pageSearchResources("王", 1, 30, List.of(57L), false, false);

        String baseSql = captureBaseSql();
        assertThat(baseSql).contains("r.departmentid IN (?)");
        assertThat(captureCountSql()).contains("r.departmentid IN (?)");

        ArgumentCaptor<Object[]> params = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate, atLeastOnce()).queryForList(anyString(), params.capture());
        // 57 在前，两个 %王% 在后，最后是 offset/size
        assertThat(params.getValue()).hasSize(5);
        assertThat(params.getValue()[0]).isEqualTo(57L);
        assertThat(params.getValue()[1]).isEqualTo("%王%");
        assertThat(params.getValue()[2]).isEqualTo("%王%");
    }

    @Test
    @DisplayName("多个部门展开成多个占位符，不拼字符串（否则 57 会匹配到 157）")
    void multipleDepartmentsUsePlaceholders() {
        controller.pageSearchResources("王", 1, 30, List.of(57L, 88L), false, false);

        assertThat(captureBaseSql()).contains("r.departmentid IN (?, ?)");
    }

    // ================================================================ 含下级部门（includeSubDepartments，IDP 发起培养对象）

    @Test
    @DisplayName("includeSubDepartments=true：选中上级部门时按 supdepid 树展开成 自身+全部下级（IDP 培养对象下拉）")
    void includeSubDepartmentsExpandsDescendants() {
        stubDeptTree(new long[][]{{363, 0}, {364, 363}, {365, 363}, {366, 364}, {522, 363}, {999, 0}});

        controller.pageSearchResources("王", 1, 1000, List.of(363L), false, true);

        String baseSql = captureBaseSql();
        // 363 + 364 + 365 + 366 + 522 共 5 个；无关部门 999 不进来
        assertThat(baseSql).contains("r.departmentid IN (?, ?, ?, ?, ?)");
        assertThat(captureCountSql()).contains("r.departmentid IN (?, ?, ?, ?, ?)");

        ArgumentCaptor<Object[]> params = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate, atLeastOnce()).queryForList(anyString(), params.capture());
        // 部门参数在 LIKE 之前
        assertThat(params.getValue()).hasSize(2 + 5 + 2);
        assertThat(List.of(params.getValue()).subList(0, 5))
                .containsExactlyInAnyOrder(363L, 364L, 365L, 366L, 522L);
    }

    @Test
    @DisplayName("includeSubDepartments=false（缺省）：仍只认直属部门，不查部门树")
    void withoutIncludeSubDepartmentsKeepsLiteralFilter() {
        controller.pageSearchResources("王", 1, 30, List.of(363L), false, false);

        assertThat(captureBaseSql()).contains("r.departmentid IN (?)");
        verify(jdbcTemplate, org.mockito.Mockito.never())
                .query(anyString(), any(org.springframework.jdbc.core.RowCallbackHandler.class));
    }

    @Test
    @DisplayName("部门树有自指/环：visited 兜底，不会死循环")
    void includeSubDepartmentsHandlesCycles() {
        stubDeptTree(new long[][]{{1, 2}, {2, 1}, {1, 1}, {3, 1}});

        controller.pageSearchResources("王", 1, 10, List.of(1L), false, true);

        ArgumentCaptor<Object[]> params = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate, atLeastOnce()).queryForList(anyString(), params.capture());
        assertThat(List.of(params.getValue()).subList(0, 3))
                .containsExactlyInAnyOrder(1L, 2L, 3L);
    }

    @Test
    @DisplayName("includeSubDepartments=true 但部门 ID 全非法：直接返回空页，不查部门树也不查人员")
    void includeSubDepartmentsWithIllegalRootsYieldsEmptyPage() {
        Result<PageResult<Map<String, Object>>> r =
                controller.pageSearchResources("王", 1, 30, List.of(0L, -1L), false, true);

        assertThat(r.getData().getList()).isEmpty();
        verify(jdbcTemplate, org.mockito.Mockito.never())
                .queryForList(anyString(), any(Object[].class));
        verify(jdbcTemplate, org.mockito.Mockito.never())
                .query(anyString(), any(org.springframework.jdbc.core.RowCallbackHandler.class));
    }

    @Test
    @DisplayName("includeSubDepartments=true 与 dimensionScoped（维度裁剪）同时生效，取交集")
    void includeSubDepartmentsIntersectsDimensionScope() {
        stubDeptTree(new long[][]{{363, 0}, {364, 363}});
        com.company.ability.vo.DimensionScopeVO scope = new com.company.ability.vo.DimensionScopeVO();
        scope.setRestricted(true);
        scope.setDepartmentIds(List.of(364L));
        when(assessDimensionService.currentScope(DIM)).thenReturn(scope);

        controller.pageSearchResources("王", 1, 5, List.of(363L), true, true);

        String baseSql = captureBaseSql();
        // 维度裁剪条件在前（364），部门展开条件在后（363, 364）——两个 IN 同时生效
        assertThat(baseSql).contains("r.departmentid IN (?)");
        assertThat(baseSql).contains("r.departmentid IN (?, ?)");

        ArgumentCaptor<Object[]> params = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate, atLeastOnce()).queryForList(anyString(), params.capture());
        assertThat(List.of(params.getValue()).subList(0, 3))
                .containsExactly(364L, 363L, 364L);
    }

    /** 桩掉部门树查询：直接调用 RowCallbackHandler 喂入 (id, supdepid) 行 */
    private void stubDeptTree(long[][] rows) {
        org.mockito.Mockito.doAnswer(invocation -> {
            org.springframework.jdbc.core.RowCallbackHandler handler = invocation.getArgument(1);
            for (long[] row : rows) {
                java.sql.ResultSet rs = org.mockito.Mockito.mock(java.sql.ResultSet.class);
                when(rs.getLong("id")).thenReturn(row[0]);
                when(rs.getLong("supdepid")).thenReturn(row[1]);
                handler.processRow(rs);
            }
            return null;
        }).when(jdbcTemplate).query(anyString(),
                any(org.springframework.jdbc.core.RowCallbackHandler.class));
    }

    @Test
    @DisplayName("全是不合法部门 ID 时返回空页，不能退化成「不过滤」")
    void illegalDepartmentIdsYieldEmptyPage() {
        Result<PageResult<Map<String, Object>>> r = controller.pageSearchResources("王", 1, 30, List.of(0L, -1L), false, false);

        assertThat(r.getData().getList()).isEmpty();
        assertThat(r.getData().getTotal()).isZero();
        // 闸门被拆掉的表现是「照样查了库」，这里必须一条 SQL 都没发
        verify(jdbcTemplate, org.mockito.Mockito.never())
                .queryForList(anyString(), any(Object[].class));
    }

    @Test
    @DisplayName("count 语句必须带 HrmResource 别名 r，否则总数与列表对不上")
    void countSqlUsesAlias() {
        controller.pageSearchResources("王", 1, 30, null, false, false);

        ArgumentCaptor<String> sqls = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate, atLeastOnce()).queryForObject(sqls.capture(), eq(Long.class), any(Object[].class));

        String countSql = sqls.getValue();
        assertThat(countSql).startsWith("SELECT COUNT(*) FROM HrmResource r ");
        assertThat(countSql).contains("r.lastname LIKE ?");
        assertThat(countSql).contains("r.ecology_pinyin_search LIKE ?");
    }

    @Test
    @DisplayName("SQL 异常时返回空页而不是 500（搜索框不该把整页打挂）")
    void searchFailureReturnsEmptyPage() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(Object[].class)))
                .thenThrow(new RuntimeException("boom"));

        Result<PageResult<Map<String, Object>>> r = controller.pageSearchResources("王", 2, 10, null, false, false);

        assertThat(r.getData().getList()).isEmpty();
        assertThat(r.getData().getTotal()).isZero();
        assertThat(r.getData().getPageNum()).isEqualTo(2);
    }

    // ================================================================ 维度裁剪（IDP 培养对象）

    @Test
    @DisplayName("dimensionScoped=true 且维度受限：只搜授权部门下的人（IDP 培养对象选不到维度外的人）")
    void dimensionScopedFiltersByAuthorizedDepartments() {
        com.company.ability.vo.DimensionScopeVO scope = new com.company.ability.vo.DimensionScopeVO();
        scope.setRestricted(true);
        scope.setDepartmentIds(List.of(54L, 57L));
        when(assessDimensionService.currentScope(DIM)).thenReturn(scope);

        controller.pageSearchResources("王", 1, 5, null, true, false);

        String baseSql = captureBaseSql();
        assertThat(baseSql).contains("r.departmentid IN (?, ?)");
        assertThat(captureCountSql()).contains("r.departmentid IN (?, ?)");

        ArgumentCaptor<Object[]> params = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate, atLeastOnce()).queryForList(anyString(), params.capture());
        assertThat(params.getValue()[0]).isEqualTo(54L);
        assertThat(params.getValue()[1]).isEqualTo(57L);
    }

    @Test
    @DisplayName("dimensionScoped=true 且维度受限但无授权部门：返回空页而不是退化成全量")
    void dimensionScopedWithNoAuthorizedDepartmentsYieldsEmptyPage() {
        com.company.ability.vo.DimensionScopeVO scope = new com.company.ability.vo.DimensionScopeVO();
        scope.setRestricted(true);
        scope.setDepartmentIds(List.of());
        when(assessDimensionService.currentScope(DIM)).thenReturn(scope);

        Result<PageResult<Map<String, Object>>> r = controller.pageSearchResources("王", 1, 5, null, true, false);

        assertThat(r.getData().getList()).isEmpty();
        assertThat(r.getData().getTotal()).isZero();
        verify(jdbcTemplate, org.mockito.Mockito.never())
                .queryForList(anyString(), any(Object[].class));
    }

    @Test
    @DisplayName("dimensionScoped=true 且维度不限（restricted=false）：不加部门条件")
    void dimensionScopedUnrestrictedDoesNotFilter() {
        com.company.ability.vo.DimensionScopeVO scope = new com.company.ability.vo.DimensionScopeVO();
        scope.setRestricted(false);
        when(assessDimensionService.currentScope(DIM)).thenReturn(scope);

        controller.pageSearchResources("王", 1, 5, null, true, false);

        assertThat(captureBaseSql()).doesNotContain("r.departmentid IN");
    }

    @Test
    @DisplayName("dimensionScoped=true 优先于显式 departmentIds（同传时以维度为准）")
    void dimensionScopedTakesPrecedenceOverExplicitDepartments() {
        com.company.ability.vo.DimensionScopeVO scope = new com.company.ability.vo.DimensionScopeVO();
        scope.setRestricted(true);
        scope.setDepartmentIds(List.of(54L));
        when(assessDimensionService.currentScope(DIM)).thenReturn(scope);

        controller.pageSearchResources("王", 1, 5, List.of(88L), true, false);

        ArgumentCaptor<Object[]> params = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate, atLeastOnce()).queryForList(anyString(), params.capture());
        assertThat(params.getValue()[0]).isEqualTo(54L);
    }

    /** 从 queryForList 里捞出带 ORDER BY 的那条（base SQL） */
    private String captureBaseSql() {
        ArgumentCaptor<String> sqls = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate, atLeastOnce()).queryForList(sqls.capture(), any(Object[].class));
        return sqls.getAllValues().stream()
                .filter(s -> s.contains("ORDER BY r.lastname"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("没有抓到 base SQL"));
    }

    /** count SQL 不带 ORDER BY，靠前缀区分 */
    private String captureCountSql() {
        ArgumentCaptor<String> sqls = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate, atLeastOnce()).queryForObject(sqls.capture(), eq(Long.class), any(Object[].class));
        return sqls.getAllValues().stream()
                .filter(s -> s.startsWith("SELECT COUNT(*) FROM HrmResource r "))
                .findFirst()
                .orElseThrow(() -> new AssertionError("没有抓到 count SQL"));
    }
}
