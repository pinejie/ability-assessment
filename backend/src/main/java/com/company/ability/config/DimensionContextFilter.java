package com.company.ability.config;

import com.company.ability.context.DimensionContext;
import com.company.ability.security.LoginUser;
import com.company.ability.security.UserContext;
import com.company.ability.service.AdminService;
import com.company.ability.service.AssessDimensionService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * 解析请求头 X-Dimension-Id 写入维度上下文，请求结束后清理。
 * 头缺失或非法时按未指定维度处理（宽松模式，见 DimensionContext 注释）。
 *
 * 越权防护：X-Dimension-Id 由客户端自带，不可作为授权依据。已登录（JWT）且指定维度时，
 * 按维度授权表校验，无权直接 403，不再进入业务层；系统管理员豁免（可查看任意租户数据）。
 * 无登录身份（泛微钩子等内部集成调用）维持原宽松行为，与 DimensionContext 注释口径一致。
 * 平台路径豁免见 EXEMPT_URI_PREFIXES 注释。
 * 注意依赖过滤器顺序：本过滤器在 Security 链之后执行，SecurityContext 此时已填充。
 */
@Component
@RequiredArgsConstructor
public class DimensionContextFilter extends OncePerRequestFilter {

    public static final String HEADER_DIMENSION_ID = "X-Dimension-Id";

    /**
     * 平台级路径：登录态、租户目录（authorized 返回的就是"该用户能看哪些租户"）、管理员名单——
     * 均不读取租户上下文，请求头里的 X-Dimension-Id 只是前端全局拦截器的副产品。
     * 若不豁免，零租户普通用户对 /authorized 自身也会 403（兜底头维度 1 未授权），
     * 前端重试与提示将进入死循环（2026-10-22 事故复盘）。业务数据接口不在此列，越权照拦。
     */
    private static final List<String> EXEMPT_URI_PREFIXES = List.of(
            "/api/v1/auth/",
            "/api/v1/assess-dimensions",
            "/api/v1/assess-admins",
            // 评价填写页：评价人是普通员工，通常没有维度授权，靠 token + 登录人==rater 校验，
            // 若按维度头拦截，普通评价人一进页面就 403（2026-11-13 新增 S1/S2）。
            "/api/v1/assess-fill/",
            // 新填写页（方案 17）同理：360 测评人可能连维度目录都看不到。
            // 越权防护由「token + 登录人 == 评价人」在服务层完成，且页面只返回本人那条任务。
            "/api/v1/pa/assess-fill/",
            // 「我的评价」：只按登录身份查自己的待办，不接受任何维度/人员参数，
            // 维度头对它无意义；拦截会让无授权的被评价人看不到自己的待办。
            "/api/v1/pa/assess-tasks/mine",
            // 「我的测评」：本人看自己的报告，判定口径是「登录人 == 被测评人」，
            // 与维度授权无关（被测评人是普通员工，通常没有任何维度授权）。
            // 归属校验在 PaReportServiceImpl.myDetail 里，换个 sheetId 读不到别人的。
            "/api/v1/pa/reports/my-reports",
            // 下属的报告（2026-11-24）：可见范围是「登录人的直接下属」，
            // 有下属的基层管理者通常没有维度授权，按维度头拦会让 tab 一打开就 403。
            // 越权防护在 PaReportServiceImpl.subordinateDetail 的 managerid 校验里。
            "/api/v1/pa/reports/sub-reports",
            "/api/v1/my-assess-tasks",
            // IDP（人才发展，2026-12）：普通参与者（培养对象/直接上级/责任人）通常没有
            // 任何维度授权，按维度头拦会全员 403。权限下沉服务层：
            // HR 动作 IdpPlanServiceImpl.requireHr（系统管理员∪维度管理员），
            // 读取可见性 requireReadable（本人/上级/责任人/HR）；
            // 维度归属仍由 DimensionContext（头存在时正常 set）+ 租户拦截器注入。
            "/api/v1/idp/");

    private final AssessDimensionService assessDimensionService;
    private final AdminService adminService;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        try {
            Long dimensionId = parseDimensionId(request.getHeader(HEADER_DIMENSION_ID));
            if (dimensionId != null) {
                // 上下文写入对豁免路径也生效：豁免免的是「授权 403 拦截」，不是维度归属。
                // IDP 服务层的 requireHr / isPersonInDimension 都按 getOrDefault() 取维度，
                // 若豁免路径不 set，会静默回落默认维度 1，导致「本维度人员」校验全错
                // （2026-12-10 实测：维度 3 发起计划，培养对象在维度 3 授权名单里仍被拒）。
                DimensionContext.set(dimensionId);
                if (!isExempt(request)) {
                    LoginUser user = UserContext.currentOrNull();
                    if (user != null && user.resourceId() != null
                            && !adminService.isAdmin(user.loginid())
                            && !assessDimensionService.isAuthorizedForUser(dimensionId, user.resourceId())) {
                        writeForbidden(response);
                        return;
                    }
                }
            }
            filterChain.doFilter(request, response);
        } finally {
            DimensionContext.clear();
        }
    }

    private boolean isExempt(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (uri == null) {
            return false;
        }
        return EXEMPT_URI_PREFIXES.stream().anyMatch(uri::startsWith);
    }

    private Long parseDimensionId(String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        try {
            long id = Long.parseLong(header.trim());
            return id > 0 ? id : null;
        } catch (NumberFormatException e) {
            return null; // 非法头按未指定处理
        }
    }

    private void writeForbidden(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"code\":403,\"message\":\"没有该租户的访问权限，请在顶栏切换或联系管理员配置授权\"}");
    }
}
