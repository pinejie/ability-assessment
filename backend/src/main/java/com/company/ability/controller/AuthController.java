package com.company.ability.controller;

import com.company.ability.dto.Result;
import com.company.ability.dto.SsoCallbackDTO;
import com.company.ability.exception.BusinessException;
import com.company.ability.security.LoginUser;
import com.company.ability.security.UserContext;
import com.company.ability.service.AdminService;
import com.company.ability.service.SsoLoginService;
import com.company.ability.vo.CurrentUserVO;
import com.company.ability.vo.SsoLoginResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Map;

/**
 * 认证控制器：单点登录（发起 / 回调 / 当前用户 / 登出）。
 *
 * <p>登录走哪个维度由调用方指明，缺省用默认维度 —— 泛微门户里已经挂出去的旧链接
 * 不带维度号，必须还能用。维度号只用来找配置，登录完成后不再参与判断。</p>
 */
@Slf4j
@Tag(name = "认证", description = "单点登录（按维度配置选协议）")
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final SsoLoginService ssoLoginService;
    private final AdminService adminService;

    @Operation(summary = "发起单点登录（302 跳转该维度配置的认证中心；s=alt 走备用/集团泛微）")
    @GetMapping("/sso/login")
    public void login(@RequestParam(required = false) Long p,
                      @RequestParam(required = false) String from,
                      @RequestParam(required = false) String token,
                      @RequestParam(required = false) String s,
                      HttpServletResponse response) throws IOException {
        // token：易捷宝 2.0 的入口链接会带它（?p=8&token=T），60 秒一次性凭证。
        // 本端不解析、不存储、不做任何分支判断（对方文档 §6.3 明确要求：
        // 有或没有都不代表业务含义），只原样带到 authorize 的 query 上。
        // 泛微/OAuth2 的入口不带这个参数，传 null 下去由协议的默认实现忽略。
        // s：登录套别（sql/78）。缺省 = 主套（维度自己的认证方，所有旧链接的形态）；
        // s=alt = 备用套（集团泛微），集团泛微门户的菜单链接带这个参数。
        response.sendRedirect(ssoLoginService.buildLoginRedirectUrl(p, from, token, s));
    }

    @Operation(summary = "SSO 回调换登录态（前端回调页提交 ticket/state，返回本系统 JWT）")
    @PostMapping("/sso/callback")
    public Result<SsoLoginResultVO> callback(@Valid @RequestBody SsoCallbackDTO dto) {
        SsoLoginService.SsoLoginResult result =
                ssoLoginService.authenticate(dto.getDimensionId(), dto.getTicket(),
                        dto.getState(), dto.getS());
        CurrentUserVO user = CurrentUserVO.from(result.user());
        user.setAdmin(adminService.isAdmin(result.user().loginid()));
        user.setSuperAdmin(adminService.isSuperAdmin(result.user().loginid()));
        SsoLoginResultVO vo = new SsoLoginResultVO(result.token(), user, result.redirect());
        return Result.success("登录成功", vo);
    }

    @Operation(summary = "该维度回调 URL 里票据的参数名（前端回调页据此取票据；s=alt 查备用）")
    @GetMapping("/sso/callback-param")
    public Result<Map<String, String>> callbackParam(@RequestParam(required = false) Long p,
                                                     @RequestParam(required = false) String s) {
        // 回调页此时还没有登录态，所以这个接口在 SecurityConfig 的 /sso/** 白名单里，
        // 且只回一个参数名 —— 不回 client_id、地址或任何配置内容。
        // 取不到（维度没配/不存在/备用没启用）时返回空，前端按 ticket / code 依次兜底。
        String param = ssoLoginService.callbackParamOf(p, s);
        return Result.success(param == null ? Map.of() : Map.of("param", param));
    }

    @Operation(summary = "获取当前登录用户")
    @GetMapping("/me")
    public Result<CurrentUserVO> me() {
        LoginUser user = UserContext.currentOrNull();
        if (user == null) {
            throw new BusinessException(401, "未登录");
        }
        CurrentUserVO vo = CurrentUserVO.from(user);
        vo.setAdmin(adminService.isAdmin(user.loginid()));
        vo.setSuperAdmin(adminService.isSuperAdmin(user.loginid()));
        return Result.success(vo);
    }

    @Operation(summary = "登出（返回该维度认证中心的统一注销地址，前端清理本地 token 后跳转；s=alt 注销集团泛微）")
    @PostMapping("/logout")
    public Result<Map<String, String>> logout(@RequestParam(required = false) Long p,
                                              @RequestParam(required = false) String s) {
        // 未指定维度时用默认维度；统一注销地址可能为空（协议不支持），前端按空处理。
        // s：注销哪一套认证中心。从备用入口（集团泛微）登进来的人，注销时也要注销集团泛微
        // 的会话 —— 用主套的地址注销等于对方会话还在，一点「重新登录」就直接进来了。
        String logoutUrl = ssoLoginService.buildLogoutUrl(p, s);
        return Result.success(logoutUrl == null ? Map.of() : Map.of("logoutUrl", logoutUrl));
    }
}
