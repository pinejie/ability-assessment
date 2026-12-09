package com.company.ability.controller;

import com.company.ability.dto.DimensionIntegrationSaveDTO;
import com.company.ability.dto.Result;
import com.company.ability.dto.SecretRevealDTO;
import com.company.ability.exception.BusinessException;
import com.company.ability.push.PushChannel;
import com.company.ability.push.PushChannelRegistry;
import com.company.ability.push.PushField;
import com.company.ability.push.PushShape;
import com.company.ability.security.LoginUser;
import com.company.ability.security.SecretCipher;
import com.company.ability.security.UserContext;
import com.company.ability.security.provider.IdentityProvider;
import com.company.ability.security.provider.IdentityProviderRegistry;
import com.company.ability.security.provider.ProviderOption;
import com.company.ability.service.AdminService;
import com.company.ability.service.DimensionIntegrationService;
import com.company.ability.service.DimensionIntegrationService.IntegrationRow;
import com.company.ability.vo.DimensionIntegrationVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 维度集成配置：每个维度接哪套单点登录、消息往哪个渠道推。
 *
 * <p><b>为什么独立一个控制器而不是塞进 {@code AssessDimensionController}</b>：
 * 权限级别不同。这里存着各系统的 client_secret，一旦泄露等于对方系统的账号被人拿走，
 * 所以密钥明文的读取与任何写操作都只有超级管理员能做。</p>
 *
 * <p><b>2026-11-27 起配置页是只读的</b>：读接口放宽到「管理员」—— 排查登录/推送问题时，
 * 系统管理员需要能看到这个维度接了哪套系统、地址是什么；但页面不再提供保存入口，
 * 配置变更走改代码/改库发版，写接口因此仍然只有超级管理员可调（不跟着放宽，
 * 前端藏了按钮不等于接口可以裸奔）。</p>
 *
 * <p><b>密钥不回显</b>：读接口把已配置的密钥替换成占位符，保存时前端把占位符原样传回
 * 表示「不修改」。三种语义（占位符/空串/新值）在 {@link DimensionIntegrationSaveDTO} 里有说明。</p>
 *
 * <p><b>2026-11-25：单点登录下的每一项都是必填，且没有默认值</b>。
 * 这里做了三件配套的事：读取时不回任何协议默认值（页面上不出现「留空即…」的幻觉）、
 * 保存时按协议逐个查必填（缺哪项报哪项）、新维度的空壳不再预填协议与匹配字段。
 * 详见 {@link #validateByProviderShape}。</p>
 */
@Slf4j
@Tag(name = "维度集成配置", description = "单点登录与消息推送的逐维度配置（读：管理员；写：仅超管）")
@RestController
@RequestMapping("/api/v1/assess-dimensions")
@RequiredArgsConstructor
public class DimensionIntegrationController {

    private final DimensionIntegrationService integrationService;
    private final IdentityProviderRegistry providerRegistry;
    private final PushChannelRegistry channelRegistry;
    private final AdminService adminService;
    private final SecretCipher secretCipher;
    private final JdbcTemplate jdbc;

    @Operation(summary = "读取某维度的集成配置（管理员可读，密钥以占位符返回）")
    @GetMapping("/{id}/integration")
    public Result<DimensionIntegrationVO> get(@PathVariable Long id) {
        // 2026-11-27 放宽到管理员：配置页改成只读后，系统管理员要能打开来看
        // 「这个维度接的是哪套系统、地址对不对」来排查登录问题。
        // 密钥仍然只回占位符，明文要另走 reveal（那条仍限超管）。
        adminService.requireAdmin();
        String dimensionName = dimensionNameOf(id);
        IntegrationRow row = integrationService.find(id);
        if (row == null) {
            // 还没有配置行：回一份空壳，让页面能直接填，不用先点「新建」。
            //
            // 这里刻意<b>什么都不预填</b>（2026-11-25）：原来会预选协议 weaver、
            // 预选匹配字段 loginid、把三个地址按根地址展开。预填的坏处是页面一打开
            // 就是一份「看起来配好了」的配置，用户可以一路点保存 —— 而他从没确认过
            // 对方到底走 tickets 还是 code、登录名还是工号。现在打开就是空的，
            // 每个框都要自己填。协议形态拿默认的 weaver（只是为了让页面知道该显示哪几个框），
            // 但协议选择框本身为空。
            DimensionIntegrationVO blank = new DimensionIntegrationVO();
            blank.setDimensionId(id);
            blank.setDimensionName(dimensionName);
            blank.setConfigured(false);
            // 还没配密钥 = 这个维度不提供单点登录，所以是 false（与 toVO 同一套判据）
            blank.setSsoEnabled(false);
            blank.setPushEnabled(true);
            // 空壳仍带上某个协议的形态：页面要靠它决定「显示几个地址框」。
            // 优先泛微 —— 现有部署都接泛微，显示它的三个框比显示别家的更贴近实际。
            String shapeType = providerRegistry.supportedTypes().contains(
                    com.company.ability.security.provider.WeaverProvider.TYPE)
                    ? com.company.ability.security.provider.WeaverProvider.TYPE
                    : providerRegistry.supportedTypes().stream().findFirst().orElse(null);
            if (shapeType != null) {
                applyProviderShape(blank, shapeType);
            }
            // 推送：渠道与形态都取第一个已实现的渠道 —— 页面需要它来渲染推送块。
            // 不预填目标名：目标由部署决定，让人自己选一次，别给他一个「看起来配好了」的下拉值。
            PushChannel defaultChannel = firstChannel();
            if (defaultChannel != null) {
                blank.setPushChannel(defaultChannel.channelType());
                blank.setPushShape(defaultChannel.shape());
            }
            return Result.success(blank);
        }
        return Result.success(toVO(row, dimensionName));
    }

    @Operation(summary = "可用选项（协议类型 / 推送渠道及其形态，管理员可读）")
    @GetMapping("/integration-options")
    public Result<Map<String, Object>> options() {
        // 与读配置同一个门：页面要靠它渲染表单结构，管理员打不开这份选项就看不到字段
        adminService.requireAdmin();
        // 每个协议各自的形态一次全给：用户在下拉框里换协议时页面要立刻变样，
        // 而重新读维度配置拿到的是「库里存的」协议，不是刚选的那个。
        Map<String, ProviderOption> providers = new java.util.LinkedHashMap<>();
        for (String type : providerRegistry.supportedTypes()) {
            providers.put(type, ProviderOption.of(providerRegistry.get(type)));
        }
        // 推送同理：每个渠道的形态一次全给。2026-11-27 起下拉里只列<b>已实现</b>的渠道 ——
        // 老页面列了五个，其中四个没有任何消费端，选了下场是「配置看着好好的，消息永远不发」。
        Map<String, PushShape> pushShapes = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, PushChannel> e : channelRegistry.all().entrySet()) {
            pushShapes.put(e.getKey(), e.getValue().shape());
        }
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("providerTypes", providerRegistry.supportedTypes());
        body.put("providerOptions", providers);
        // 2026-11-26 删掉了 matchFields（loginid / workcode 二选一）：
        // 认人一律按工号，没有可选项，页面也就没有这个单选组。
        body.put("pushChannels", channelRegistry.supportedTypes());
        body.put("pushShapes", pushShapes);
        // 密钥功能是否可用：没配主密钥时保存密钥会失败，页面据此提前提示
        body.put("secretCipherReady", secretCipher.isConfigured());
        return Result.success(body);
    }

    @Operation(summary = "保存某维度的集成配置（仅超管；页面上已不提供入口）")
    @PutMapping("/{id}/integration")
    public Result<Void> save(@PathVariable Long id, @Valid @RequestBody DimensionIntegrationSaveDTO dto) {
        // 2026-11-27：页面上已经没有保存按钮了（配置页只读，变更走改代码/改库）。
        // 这个接口没有跟着删，也没有放宽到管理员 —— 留着是为了应急时超管能直接调，
        // 而前端藏按钮不等于接口可以裸奔：放宽到管理员等于把「谁能改生产登录配置」
        // 悄悄扩大了一圈，而这件事本来就该由发版来管。
        adminService.requireSuperAdmin();
        if (!id.equals(dto.getDimensionId())) {
            throw new BusinessException(400, "路径维度 ID 与请求体不一致");
        }
        // 协议类型必须是已注册的实现。校验在这里做而不是只靠前端下拉：
        // 前端可绕过，而写进库的错类型会在下周某个人点登录时才炸。
        Set<String> supported = providerRegistry.supportedTypes();
        if (!supported.contains(dto.getSsoProviderType().trim())) {
            throw new BusinessException(400, "不支持的单点登录类型：" + dto.getSsoProviderType()
                    + "，可选：" + supported);
        }
        // 取「库里原始密文」而不是 find() 里那份已解密的行：
        // 用户没改密钥时要把原密文原样写回，拿明文回写等于把密钥降级成明文存库。
        String clientSecret = resolveSecret(dto.getSsoClientSecret(),
                integrationService.rawClientSecret(id), "client_secret");
        // 密钥填了就代表这个维度的单点登录是可用的 —— 校验也只在「填了密钥」时做：
        // 清空密钥＝这个维度不提供单点登录，这时允许地址留空（否则一个配了一半的维度
        // 会既关不掉、也清不干净）
        boolean ssoOn = trimOrNull(clientSecret) != null;
        if (ssoOn) {
            validateByProviderShape(dto);
        } else {
            // 清空密钥＝关掉这个维度的登录：最后一个可用维度不许关，否则谁也进不来
            requireRemainingLoginDimension(id);
        }

        // 备用登录（sql/78）：整组可空，协议类型为空 = 不启用备用，其余列直接清空写 NULL。
        // 启用了就按主套同一套规则校验：协议已注册、必填齐全、密钥三态语义一致。
        String altProviderType = trimOrNull(dto.getAltSsoProviderType());
        String altClientSecret;
        boolean altOn = altProviderType != null;
        if (altOn) {
            if (!supported.contains(altProviderType)) {
                throw new BusinessException(400, "不支持的备用登录类型：" + altProviderType
                        + "，可选：" + supported);
            }
            altClientSecret = resolveSecret(dto.getAltSsoClientSecret(),
                    rawAltClientSecret(id), "备用登录 client_secret");
            // 备用「有没有开着」由密钥决定，与主套同一口径：先填了地址、后清掉密钥，
            // 等于停用备用登录 —— 表单里剩下的地址允许留着不清（下次启用还能用）
            if (trimOrNull(altClientSecret) != null) {
                validateAltByProviderShape(dto, altProviderType);
            }
        } else {
            // 关闭备用 = 整组清空（前端也会整组传空）—— 不能只清 secret 留下别的，
            // 否则「未启用」标签底下还藏着一组半配置，下次启用时直接带着旧值生效
            altClientSecret = null;
            setAllAltFieldsNull(dto);
        }
        // 做成输入框等于给了一个「一改就全员登不进来」的开关（泛微报 1005）。
        // 做法是<b>忽略页面传来的值、把库里现有的写回去</b>，既不能改，也不会被清掉：
        // 若这里写 NULL，某天有人手工把路径设成过 /sso/callback/3，下一次保存就会把它
        // 悄悄改回默认路径，对方的白名单当场对不上 —— 这种「保存一下把人锁在门外」最不该发生。
        IntegrationRow existingRow = integrationService.find(id);
        String redirectPath = existingRow == null ? null : existingRow.ssoRedirectPath();
        // 备用回调路径与主套同规则：页面上不给人改（改错一个字符 = 集团泛微那侧全员 1005），
        // 库里现有的原样写回
        String altRedirectPath = existingRow == null ? null : existingRow.altSsoRedirectPath();
        // 备用的用户信息地址/身份字段与主套同规则：按协议形态判断要不要采纳页面值
        IdentityProvider altProvider = altOn ? providerRegistry.get(altProviderType) : null;
        boolean altProfileFieldUsed = altProvider != null && altProvider.shape().uses("profileUrl");
        String altProfileUrl = altProfileFieldUsed
                ? trimOrNull(dto.getAltSsoProfileUrl())
                : (existingRow == null ? null : existingRow.altSsoProfileUrl());
        String altFixedIdentityField = altProvider == null ? null : altProvider.fixedIdentityField();
        String altUserinfoField = altOn && altFixedIdentityField != null
                ? altFixedIdentityField
                : trimOrNull(dto.getAltSsoUserinfoField());
        // 用户信息地址同理不再由页面提供：泛微这套协议的路径固定，值只有一个答案，
        // 页面上留个框只会多一处能配错的地方。所以按协议形态判断 —— 本协议声明了这个字段
        // （目前没有协议声明，标准 OAuth2 那套默认形态声明了）才采纳页面值，否则原样写回
        // 库里现有的值。若这里无条件写 dto 的值，页面撤掉这个框之后每次保存都会把
        // 库里已有的地址清成 NULL。
        boolean profileFieldUsed = providerRegistry.get(dto.getSsoProviderType().trim())
                .shape().uses("profileUrl");
        String profileUrl = profileFieldUsed
                ? trimOrNull(dto.getSsoProfileUrl())
                : (existingRow == null ? null : existingRow.ssoProfileUrl());
        // 用户标识字段同理，但判据换成「本协议有没有把身份字段固定下来」：
        // 泛微固定 attributes.workcode（见 WeaverProvider.WORKCODE_PATH），页面上没有这个框，
        // 这里就必须把库里的值写回去 —— 存量行里可能还是 id，那是改造前的登录名口径。
        // 若原样写回 id，虽然 WeaverProvider 已经不读它，但下次有人翻库会以为配置仍生效。
        // 所以：固定字段的协议直接写协议值；不固定的协议才采纳页面值。
        String fixedIdentityField = providerRegistry.get(dto.getSsoProviderType().trim())
                .fixedIdentityField();
        String userinfoField = fixedIdentityField != null
                ? fixedIdentityField
                : trimOrNull(dto.getSsoUserinfoField());
        String pushChannel = validatePushTarget(dto);
        integrationService.save(new IntegrationRow(
                id,
                // sso_enabled 列留着（老链接、老数据还在读它），但页面已经没有这个开关：
                // 「能不能用」由 ssoClientSecret 是否为空决定。这里恒写 true，让库里的值
                // 不再和实际行为相反 —— 若某行原本是 0，用户改个地址保存一次就自动纠正过来。
                true,
                dto.getSsoProviderType().trim(),
                dto.getSsoClientId().trim(),
                clientSecret,
                // 这一批全部 trimOrNull：空串会一路传到 Provider 的判空里，
                // 而那里判的是 isBlank() —— 两套表示平时等价，一旦有人写 `== null`
                // 判断就会漏。只留 NULL 一种「没配」。
                trimOrNull(dto.getSsoBaseUrl()),
                trimOrNull(dto.getSsoAuthorizeUrl()),
                trimOrNull(dto.getSsoTokenUrl()),
                profileUrl,
                userinfoField,
                trimOrNull(dto.getSsoCallbackParam()),
                trimOrNull(dto.getSsoTokenMethod()),
                trimOrNull(dto.getSsoProfileMethod()),
                trimOrNull(dto.getSsoAccessTokenField()),
                redirectPath,
                altProviderType,
                trimOrNull(dto.getAltSsoClientId()),
                altClientSecret,
                trimOrNull(dto.getAltSsoBaseUrl()),
                trimOrNull(dto.getAltSsoAuthorizeUrl()),
                trimOrNull(dto.getAltSsoTokenUrl()),
                altProfileUrl,
                altUserinfoField,
                trimOrNull(dto.getAltSsoCallbackParam()),
                trimOrNull(dto.getAltSsoTokenMethod()),
                trimOrNull(dto.getAltSsoProfileMethod()),
                trimOrNull(dto.getAltSsoAccessTokenField()),
                altRedirectPath,
                Boolean.TRUE.equals(dto.getPushEnabled()),
                pushChannel,
                trimOrNull(dto.getPushTarget()),
                dto.getPushExtraJson()));
        return Result.success("保存成功", null);
    }

    /**
     * 推送渠道/目标的保存校验。
     *
     * <p>两条都必须挡：<b>渠道没有实现</b>和<b>目标名不在部署里</b>。
     * 两者存进库都不会报错，表现都是「配置页看着配好了，消息一条不发」——
     * 而排查时最先怀疑的是业务代码，实际原因却在这里，所以宁可在保存这一刻挡住。</p>
     *
     * <p>目标名可以为空（＝用该渠道默认目标），但填了就必须是部署里已就绪的那个。</p>
     *
     * @return 规范化后的渠道名
     */
    private String validatePushTarget(DimensionIntegrationSaveDTO dto) {
        String type = dto.getPushChannel().trim();
        PushChannel channel = channelRegistry.find(type);
        if (channel == null) {
            throw new BusinessException(400, "推送渠道 [" + type + "] 没有实现，可选："
                    + channelRegistry.supportedTypes()
                    + "。选一个没有消费端的渠道，消息永远不会被发出去。");
        }
        PushShape shape = channel.shape();
        String targetName = trimOrNull(dto.getPushTarget());
        if (targetName != null && !shape.targets().contains(targetName)) {
            throw new BusinessException(400, "推送目标 [" + targetName + "] 不在本服务器的可用列表里（"
                    + (shape.targets().isEmpty() ? "一个都没配" : String.join("、", shape.targets()))
                    + "）。连接信息属于部署配置，页面上只能选，不能填。");
        }
        // 渠道明确配了目标下拉的，就必须选一个：留空回落到默认目标这种「隐式行为」在
        // 两套泛微并存时最危险 —— 不选的人会以为消息发到新泛微，实际发到了老泛微
        PushField targetField = shape.field("pushTarget");
        if (targetField != null && targetField.required() && targetName == null) {
            throw new BusinessException(400, "请选择「" + targetField.label() + "」。"
                    + "两套泛微的人员 id 不通用，选错会把消息发给另一个人。");
        }
        return type;
    }

    /** 第一个已实现的渠道，用于给「还没配置」的空壳挑一个可渲染的形态 */
    private PushChannel firstChannel() {
        for (PushChannel c : channelRegistry.all().values()) {
            return c;
        }
        return null;
    }

    /**
     * 查看已保存的密钥明文（超管，按需调用）。
     *
     * <p><b>为什么单独一个接口而不是让 GET 直接回明文</b>：配置页一打开就把密钥送进浏览器，
     * 这个明文会留在开发者工具、浏览器缓存、以及任何记录响应体的代理日志里 —— 而绝大多数
     * 打开配置页的操作只是改个地址或看个渠道，根本不需要密钥。做成按需取，正常浏览不产生明文。</p>
     *
     * <p>每次调用都记一条日志（谁、哪个维度、哪个字段），<b>不记值</b>。
     * 密钥被谁看过这件事本身是可审计信息，但密钥内容进日志等于把它又泄露一遍。</p>
     */
    @Operation(summary = "查看已保存的 client_secret 明文（仅超管，每次调用留痕）")
    @PostMapping("/{id}/integration/secret")
    public Result<String> reveal(@PathVariable Long id, @Valid @RequestBody SecretRevealDTO dto) {
        adminService.requireSuperAdmin();
        String field = dto.getField();
        String value = "alt_sso_client_secret".equals(field)
                ? integrationService.revealAltClientSecret(id)
                : integrationService.revealClientSecret(id);
        LoginUser user = UserContext.currentOrNull();
        log.warn("查看集成密钥 dimension={} field={} operator={} resourceId={}",
                id, field,
                user == null ? "?" : user.loginid(),
                user == null ? "?" : user.resourceId());
        return Result.success(value);
    }

    // ==================== 内部 ====================

    /**
     * 库里存的备用登录密钥<b>原始密文</b>（不解密），与主套的 {@code rawClientSecret}
     * 同一条规矩：保存时「不修改」要把原密文原样写回，拿 find() 里那份已解密的明文
     * 回写等于把备用密钥降级成明文存库 —— 那个 bug 在主套上真发生过（2026-11-24），
     * 不给备用套机会重犯。
     *
     * @return 原始值；没配或没这行时返回 null
     */
    private String rawAltClientSecret(Long dimensionId) {
        List<String> values = jdbc.queryForList(
                "SELECT alt_sso_client_secret FROM uf_assess_dimension_integration WHERE dimension_id = ?",
                String.class, dimensionId);
        return values.isEmpty() || values.get(0) == null ? null : values.get(0);
    }

    /** 关闭备用登录时把整组备用列清成 NULL（协议类型为空 = 整组停用） */
    private static void setAllAltFieldsNull(DimensionIntegrationSaveDTO dto) {
        dto.setAltSsoClientId(null);
        dto.setAltSsoClientSecret(null);
        dto.setAltSsoBaseUrl(null);
        dto.setAltSsoAuthorizeUrl(null);
        dto.setAltSsoTokenUrl(null);
        dto.setAltSsoProfileUrl(null);
        dto.setAltSsoUserinfoField(null);
        dto.setAltSsoCallbackParam(null);
        dto.setAltSsoTokenMethod(null);
        dto.setAltSsoProfileMethod(null);
        dto.setAltSsoAccessTokenField(null);
    }

    /**
     * 备用登录的保存校验：主套那套逻辑照搬，字段换成备用列。
     *
     * <p>两套配置的语义一模一样（同一批协议、同一批必填项），抽出共用方法的收益
     * 比不上字面复制 + 换字段的明确性，所以各自一份 —— 主套的校验被改过三轮
     * （删默认值、删 match_field、固定 workcode），改备用套时不用担心理解错主套的
     * 历史包袱。</p>
     */
    private void validateAltByProviderShape(DimensionIntegrationSaveDTO dto, String providerType) {
        IdentityProvider provider = providerRegistry.get(providerType);
        var shape = provider.shape();

        List<String> missing = new ArrayList<>();
        for (var field : shape.fields()) {
            if (!field.required()) {
                continue;
            }
            if (explicitAltUrlOf(dto, field.key()) == null) {
                missing.add("备用" + field.label());
            }
        }
        if (shape.derivableFromBase() && trimOrNull(dto.getAltSsoBaseUrl()) == null) {
            missing.add("备用认证中心根地址");
        }
        if (trimOrNull(dto.getAltSsoCallbackParam()) == null) {
            missing.add("备用回调票据参数名");
        }
        if (provider.fixedIdentityField() == null
                && trimOrNull(dto.getAltSsoUserinfoField()) == null) {
            missing.add("备用用户标识字段");
        }
        if (trimOrNull(dto.getAltSsoTokenMethod()) == null) {
            missing.add("备用兑换请求方式");
        }
        if (shape.accessTokenStep()) {
            if (trimOrNull(dto.getAltSsoProfileMethod()) == null) {
                missing.add("备用用户信息请求方式");
            }
            if (trimOrNull(dto.getAltSsoAccessTokenField()) == null) {
                missing.add("备用 access_token 字段名");
            }
        }
        if (missing.isEmpty()) {
            return;
        }
        throw new BusinessException(400, "备用登录以下配置项必填且没有默认值，请填全后再保存："
                + String.join("、", missing));
    }

    /** 按 shape 的 key 取备用入参里对应的地址 */
    private static String explicitAltUrlOf(DimensionIntegrationSaveDTO dto, String key) {
        return switch (key) {
            case "authorizeUrl" -> trimOrNull(dto.getAltSsoAuthorizeUrl());
            case "tokenUrl" -> trimOrNull(dto.getAltSsoTokenUrl());
            case "profileUrl" -> trimOrNull(dto.getAltSsoProfileUrl());
            default -> null;
        };
    }

    /**
     * 把三种密钥语义归一到「最终写库的值」。
     *
     * @param incoming 前端传来的值
     * @param current  库里现有值（可能已是密文）
     * @return 要写库的字符串：原密文 / 新密文 / null（清空）
     */
    private String resolveSecret(String incoming, String current, String fieldName) {
        // 占位符或未传 → 保持原值
        if (incoming == null || DimensionIntegrationVO.SECRET_MASK.equals(incoming)) {
            return current;
        }
        // 空串 → 明确清空
        if (incoming.isBlank()) {
            return null;
        }
        if (!secretCipher.isConfigured()) {
            throw new BusinessException(500,
                    "integration.master-key 未配置，无法加密保存 " + fieldName
                            + "。请在 backend/config/secret.yml 或环境变量 INTEGRATION_MASTER_KEY 里配置后重启。");
        }
        return secretCipher.encrypt(incoming.trim());
    }

    /**
     * 不允许「这一存把最后一个能登录的维度也关掉」。
     *
     * <p>没有开关之后，「清空 client_secret」就是关掉某个维度的单点登录。这本身是合法操作，
     * 但如果所有维度都被这样清空，任何人都进不来 —— 而能把密钥清空的人此刻正登录着，
     * 直到他退出才发现进不去了。启动期那道校验（{@code SsoConfigValidator}）管不到运行中，
     * 所以在这里挡一次：只要还有别的维度能登录，就放行。</p>
     */
    private void requireRemainingLoginDimension(Long savingDimensionId) {
        if (integrationService.hasOtherConfiguredDimension(savingDimensionId)) {
            return;
        }
        throw new BusinessException(400,
                "这是当前唯一一个配置了单点登录的维度，清空 client_secret 后所有人都无法登录。"
                        + "请先给另一个维度配置好单点登录，再来清空这里。");
    }

    /**
     * 按协议声明的形态逐个查必填，缺哪项报哪项。
     *
     * <p><b>为什么按协议查而不是在 DTO 上把每个字段都打 {@code @NotBlank}</b>：
     * 泛微要用户信息地址、要 profile 的请求方式、要 access_token 字段名；
     * 票据模式这三样<b>根本不存在</b>，一次兑换就拿到工号。统一加注解的结果是
     * 票据模式永远存不进去 —— 正确的配置过不了校验，只有编三个假值才能保存。
     * 所以「这一项本协议用不用得上」由 {@link IdentityProvider#shape()} 说，
     * 这里照着它查，协议用几个接口就查几个。</p>
     *
     * <p>报错信息把<b>所有</b>缺的项一次列全，而不是发现第一项就抛 ——
     * 配置页有十几个框，一次只告诉一个，用户要保存十几遍。</p>
     */
    private void validateByProviderShape(DimensionIntegrationSaveDTO dto) {
        IdentityProvider provider = providerRegistry.get(dto.getSsoProviderType().trim());
        var shape = provider.shape();

        List<String> missing = new ArrayList<>();
        // 三个接口地址：本协议声明用哪个就要求哪个（必填标记由协议给）
        for (var field : shape.fields()) {
            if (!field.required()) {
                continue;
            }
            if (explicitUrlOf(dto, field.key()) == null) {
                missing.add(field.label());
            }
        }
        // 根地址：只有「有固定路径」的协议才需要它（拼注销地址要用）。票据模式没有这个概念
        if (shape.derivableFromBase() && trimOrNull(dto.getSsoBaseUrl()) == null) {
            missing.add("认证中心根地址");
        }
        // 这些是每种协议都要的
        if (trimOrNull(dto.getSsoCallbackParam()) == null) {
            missing.add("回调票据参数名");
        }
        // 用户标识字段只在协议没把它固定下来时才必填：泛微固定 attributes.workcode，
        // 页面上没有这个框，要求填写等于让正确配置存不进去。
        if (provider.fixedIdentityField() == null
                && trimOrNull(dto.getSsoUserinfoField()) == null) {
            missing.add("用户标识字段");
        }
        if (trimOrNull(dto.getSsoTokenMethod()) == null) {
            missing.add("兑换请求方式");
        }
        // 这两项只有「兑换后还要再取一次身份」的协议才有意义
        if (shape.accessTokenStep()) {
            if (trimOrNull(dto.getSsoProfileMethod()) == null) {
                missing.add("用户信息请求方式");
            }
            if (trimOrNull(dto.getSsoAccessTokenField()) == null) {
                missing.add("access_token 字段名");
            }
        }
        if (missing.isEmpty()) {
            return;
        }
        throw new BusinessException(400, "以下配置项必填且没有默认值，请填全后再保存："
                + String.join("、", missing));
    }

    /** 按 shape 的 key 取入参里对应的地址 */
    private static String explicitUrlOf(DimensionIntegrationSaveDTO dto, String key) {
        return switch (key) {
            case "authorizeUrl" -> trimOrNull(dto.getSsoAuthorizeUrl());
            case "tokenUrl" -> trimOrNull(dto.getSsoTokenUrl());
            case "profileUrl" -> trimOrNull(dto.getSsoProfileUrl());
            default -> null;
        };
    }

    private static String trimOrNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private DimensionIntegrationVO toVO(IntegrationRow row, String dimensionName) {
        DimensionIntegrationVO vo = new DimensionIntegrationVO();
        vo.setDimensionId(row.dimensionId());
        vo.setDimensionName(dimensionName);
        vo.setConfigured(true);
        // ssoEnabled 现在表示「这个维度的单点登录能不能用」，由配置是否齐全算出来，
        // 不再是库里的开关列 —— 库里那一列已不参与判断（保存时恒写 1）
        vo.setSsoEnabled(integrationService.ssoConfigured(row));
        vo.setSsoProviderType(row.ssoProviderType());
        vo.setSsoClientId(row.ssoClientId());
        // 不回显真实密钥：只告诉前端「配了」还是「没配」
        vo.setSsoClientSecret(maskIfPresent(row.ssoClientSecret()));
        vo.setSsoBaseUrl(row.ssoBaseUrl());
        vo.setSsoAuthorizeUrl(row.ssoAuthorizeUrl());
        vo.setSsoTokenUrl(row.ssoTokenUrl());
        vo.setSsoProfileUrl(row.ssoProfileUrl());
        // 库里空着就回空 —— 不再用协议默认值填进来。页面要让人看见「这一栏确实没配」，
        // 而不是看到一个像是用户填过的值
        vo.setSsoUserinfoField(row.ssoUserinfoField());
        vo.setSsoCallbackParam(row.ssoCallbackParam());
        vo.setSsoTokenMethod(row.ssoTokenMethod());
        vo.setSsoProfileMethod(row.ssoProfileMethod());
        vo.setSsoAccessTokenField(row.ssoAccessTokenField());
        vo.setSsoRedirectPath(row.ssoRedirectPath());
        applyAltToVo(vo, row);
        vo.setPushEnabled(row.pushEnabled());
        vo.setPushChannel(row.pushChannel());
        vo.setPushTarget(row.pushTarget());
        vo.setPushExtraJson(row.pushExtraJson());
        applyPushShape(vo, row.pushChannel());
        applyProviderShape(vo, row.ssoProviderType());
        expandUrls(vo);
        return vo;
    }

    /**
     * 把三个接口地址展开成「实际会请求的完整 URL」再回给页面。
     *
     * <p><b>为什么在服务端展开而不是让页面自己拼</b>：要显示得对，就必须用<b>真正发请求的那套逻辑</b>
     * （{@link com.company.ability.security.provider.IdentityProvider#resolveUrl}）。
     * 前端自己拼一份的话，改天协议路径变了，页面显示的和实际请求的就分家了。</p>
     *
     * <p><b>2026-11-25 起这只用于兼容老数据</b>：库里的地址现在是配置页真填出来的值，
     * 一定非空，展开等于原样返回。仍保留是因为存量行（以及手工写库的调试数据）可能
     * 只有根地址 —— 那时页面至少能看见「实际会打到哪」，照着保存一次就落成显式值了。</p>
     */
    private void expandUrls(DimensionIntegrationVO vo) {
        String type = vo.getSsoProviderType();
        if (type == null || !providerRegistry.supportedTypes().contains(type)) {
            return;
        }
        var provider = providerRegistry.get(type);
        vo.setSsoAuthorizeUrl(provider.resolveUrl(
                vo.getSsoAuthorizeUrl(), vo.getSsoBaseUrl(), provider.defaultAuthorizePath()));
        vo.setSsoTokenUrl(provider.resolveUrl(
                vo.getSsoTokenUrl(), vo.getSsoBaseUrl(), provider.defaultTokenPath()));
        vo.setSsoProfileUrl(provider.resolveUrl(
                vo.getSsoProfileUrl(), vo.getSsoBaseUrl(), provider.defaultProfilePath()));
    }

    /**
     * 把「本协议在页面上长什么样」装进 VO。
     *
     * <p><b>不再回任何默认值</b>（2026-11-25）：原来这里会把协议默认的回调参数名、
     * 请求方式、取码字段、身份字段一并回给页面做 placeholder。placeholder 的副作用是
     * 用户看着「有东西」就以为配好了、直接保存，于是库里那一栏一直是空的。
     * 现在只回形态（哪几个框）与三个固定路径（供「用根地址重新填」按钮代填）。</p>
     */
    private void applyProviderShape(DimensionIntegrationVO vo, String providerType) {
        if (providerType == null || !providerRegistry.supportedTypes().contains(providerType)) {
            return;
        }
        var provider = providerRegistry.get(providerType);
        vo.setDefaultAuthorizePath(provider.defaultAuthorizePath());
        vo.setDefaultTokenPath(provider.defaultTokenPath());
        vo.setDefaultProfilePath(provider.defaultProfilePath());
        vo.setSsoShape(provider.shape());
        // 实际会用的完整回调地址：给用户复制去对方的白名单，不用自己拼
        vo.setCallbackUrl(integrationService.callbackUrlOf(vo.getSsoRedirectPath()));
    }

    private static String maskIfPresent(String secret) {
        return secret == null || secret.isBlank() ? null : DimensionIntegrationVO.SECRET_MASK;
    }

    // ==================== 备用登录（sql/78）====================

    /**
     * 备用配置有没有「启用」：填了协议类型就算启用。
     *
     * <p>判据选协议类型而不是密钥：备用可先填协议与地址、后补密钥，
     * 页面要在这中间态照样显示备用表单；主套那套「有无 client_secret＝能不能用」
     * 的口径在这里仍然成立（保存逻辑与 ssoAltConfigured 共用），这里的布尔
     * 只回答「表单显不显示」。</p>
     */
    private static boolean altConfigured(IntegrationRow row) {
        return row.altSsoProviderType() != null && !row.altSsoProviderType().isBlank();
    }

    /**
     * 把库里的备用列装进 VO。备用没启用时全部回 null —— 页面显示「未配置」，
     * 与主套「库里没配就是空」同一口径，不用协议默认值填进来。
     */
    private void applyAltToVo(DimensionIntegrationVO vo, IntegrationRow row) {
        vo.setAltSsoProviderType(row.altSsoProviderType());
        vo.setAltSsoClientId(row.altSsoClientId());
        vo.setAltSsoClientSecret(maskIfPresent(row.altSsoClientSecret()));
        vo.setAltSsoBaseUrl(row.altSsoBaseUrl());
        vo.setAltSsoAuthorizeUrl(row.altSsoAuthorizeUrl());
        vo.setAltSsoTokenUrl(row.altSsoTokenUrl());
        vo.setAltSsoProfileUrl(row.altSsoProfileUrl());
        vo.setAltSsoUserinfoField(row.altSsoUserinfoField());
        vo.setAltSsoCallbackParam(row.altSsoCallbackParam());
        vo.setAltSsoTokenMethod(row.altSsoTokenMethod());
        vo.setAltSsoProfileMethod(row.altSsoProfileMethod());
        vo.setAltSsoAccessTokenField(row.altSsoAccessTokenField());
        vo.setAltSsoRedirectPath(row.altSsoRedirectPath());
        if (altConfigured(row)) {
            // 形态与回调地址按备用协议自己算：备用在集团泛微那侧登记的白名单与主套独立，
            // altCallbackUrl 是要交去集团泛微注册的精确值，与主套的 callbackUrl 互不借用
            vo.setAltSsoShape(providerShapeOf(row.altSsoProviderType()));
            vo.setAltCallbackUrl(integrationService.callbackUrlOf(row.altSsoRedirectPath()));
        }
    }

    /** 备用协议的页面形态；类型未注册（老数据/手改库）返回 null，页面按「没有实现」显示 */
    private com.company.ability.security.provider.SsoShape providerShapeOf(String providerType) {
        if (providerType == null || !providerRegistry.supportedTypes().contains(providerType)) {
            return null;
        }
        return providerRegistry.get(providerType).shape();
    }

    /**
     * 把「本渠道在页面上长什么样」装进 VO。
     *
     * <p>渠道没实现时留 null —— 页面据此明确显示「这个渠道没有实现」，
     * 而不是渲染一份能保存的假表单。老维度配过 dingtalk 之类就会走到这条路径。</p>
     */
    private void applyPushShape(DimensionIntegrationVO vo, String channelType) {
        PushChannel channel = channelRegistry.find(channelType);
        if (channel != null) {
            vo.setPushShape(channel.shape());
        }
    }

    private String dimensionNameOf(Long dimensionId) {
        List<String> names = jdbc.queryForList(
                "SELECT dimension_name FROM uf_assess_dimension WHERE id = ?", String.class, dimensionId);
        if (names.isEmpty()) {
            throw new BusinessException(404, "维度不存在，ID: " + dimensionId);
        }
        return names.get(0);
    }
}
