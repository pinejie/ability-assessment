package com.company.ability.service;

import com.company.ability.push.PushChannel;
import com.company.ability.push.PushChannelRegistry;
import com.company.ability.push.PushMessage;
import com.company.ability.vo.PaTaskVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 消息入队（§8 消息推送方案）。
 *
 * 职责边界：**只判断「该不该发、发给谁、发什么」，然后把成品交给推送渠道**。
 * 本类不认识任何具体系统 —— 泛微也好、企微也好，都在 {@code push} 包里各自实现。
 *
 * <p><b>为什么把渠道抽出去</b>（2026-11-27）：原来这里直接拼
 * {@code INSERT INTO uf_push_msg}，那张表只存在于泛微的库里。要接第二套泛微（另一台库）、
 * 将来再接企微，这段 SQL 就得复制 N 份，且每份都要处理「两边人员 id 不通用」。
 * 现在渠道实现自己解决写哪、怎么换 id，本类只管业务语义。</p>
 *
 * <p>一个人一行：同一人即使在一份任务里有多个角色，也是分别插入多行。
 * 因为每行的链接带各自的 token，合并成一条消息就只能共用一个链接，
 * 除第一个之外全部打不开。</p>
 *
 * 为什么是写库而不是调 HTTP：
 *   泛微的 sendAndpublishMessage 是 Java 静态方法不是 HTTP 端点（§8.1 已核实），
 *   测评后端拿不到。写库后跨系统交互从「同步 HTTP」降级为「异步消息表」，
 *   任一方停机都不影响另一方主流程。
 *
 * 事务传播是 REQUIRES_NEW：通知必须独立于调用方事务（Q14 §8.6.4）。
 * 撤回已 COMMIT 后再插消息，插失败不能让撤回跟着回滚。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AssessPushService {

    /** 正文上限，避免被泛微 truncateMessage 截断（§8.4） */
    private static final int CONTENT_MAX = 500;

    /**
     * 正文末尾那句「点哪儿进、还能从哪儿进」由<b>渠道</b>给（2026-11-27 改）。
     *
     * <p>原来这里写死「请点击下方链接进入。也可从系统入口进入：PC 端「我的门户 → 能力测评」…」。
     * 货架投资、货架科技的人走易捷宝钉钉，卡片上是个<b>按钮</b>而不是链接，而且他们
     * <b>没有泛微账号</b> —— 按文字指引从「我的门户」进就是死路。同一句话对不同渠道是错的，
     * 所以它属于 {@link PushChannel}，不属于这里。</p>
     *
     * <p>枚举而不是字符串：调用方只知道「这条消息需不需要指路」，不知道具体措辞。
     * 让它传字符串，等于把渠道文案又散回业务层。</p>
     */
    public enum Hint {
        /** 不带任何引导语（撤回通知：落点是「已作废」，不该指路让人去补做什么） */
        NONE,
        /** 只带「还能从哪儿进」（催办：人已经知道该点消息，只是可能找不到入口） */
        ENTRY_ONLY,
        /** 带「点下方 X 进入」+「还能从哪儿进」（首次邀请：人还没点过任何东西） */
        CLICK_AND_ENTRY;

        /**
         * 渲染成正文尾巴。
         *
         * @param channel 收件人所在的渠道；为 null 时按「没有任何引导语」处理 ——
         *                渠道都没实现的人本来也收不到消息（由调用方记 ERROR 并跳过）
         */
        String render(PushChannel channel) {
            if (this == NONE || channel == null) {
                return "";
            }
            String entry = channel.entryHint() == null ? "" : channel.entryHint();
            if (this == ENTRY_ONLY) {
                return entry;
            }
            return "请点击下方" + channel.clickableWord() + "进入。" + entry;
        }
    }

    /**
     * 消息里填写的落地地址前缀。
     *
     * <p>为什么不是一个常量：P2 期间新旧两条链路并存，两边都把评价人写进
     * {@code uf_assess_task_rater}，光看 token 分不出它属于哪条链路。
     * 前缀必须由调用方（知道自己发的是哪条链路的任务）显式给出 ——
     * 前缀给错，评价人点开就是 404 或者「链接不属于你」，而这在测试里很难兜住。</p>
     *
     * <p>P3 起旧链路 {@code /assess/fill} 已随旧表一起删除，只剩 {@link #PA}；
     * 保留 record 结构是为了让「前缀由调用方显式给出」这条约束继续成立，
     * 将来再加落地页就多一个常量，不要再退回成写死在 {@link #link} 里的字符串。</p>
     */
    public record FillPaths(String pc, String mobile) {
        /** 新链条（方案 17 §7.2） */
        public static final FillPaths PA = new FillPaths("/pa/assess-fill/", "/m/pa/assess-fill/");
    }

    /**
     * 一个人为什么没收到消息 —— 要原样给人看，不能只进日志。
     *
     * <p>2026-12-02 起推送改成按收件人本人所属维度分流。好处是跨维度评价人能收到自己平台的
     * 消息，代价是「算不出这个人属于哪个维度」时<b>必须不推</b>（B 方案，不做兜底猜测）。
     * 不推而不说的话，操作人只会看到「发起成功」，然后有个评价人坐着干等 ——
     * 这类静默漏发比发错平台更难发现，所以要把漏掉的人和原因一并带回给发起人。</p>
     *
     * @param receiverId 收件人
     * @param name       姓名；查不到时为 {@code 人员#id}
     * @param reason     为什么没推，直接展示给人看
     */
    public record Skipped(long receiverId, String name, String reason) {
    }

    /**
     * 一批消息的入队结果。
     *
     * @param written 实际入队的条数（0 = 一条都没入队）
     * @param skipped 被跳过的人及原因；空列表表示这条都没漏
     */
    public record PushOutcome(int written, List<Skipped> skipped) {

        static PushOutcome of(int written, List<Skipped> skipped) {
            return new PushOutcome(written, skipped == null ? List.of() : List.copyOf(skipped));
        }

        /** 给前端看的一句话；没漏人时返回 null（不打扰） */
        public String warningText() {
            if (skipped.isEmpty()) {
                return null;
            }
            String who = skipped.stream()
                    .map(Skipped::name)
                    .distinct()
                    .collect(java.util.stream.Collectors.joining("、"));
            String why = skipped.stream()
                    .map(Skipped::reason)
                    .distinct()
                    .collect(java.util.stream.Collectors.joining("；"));
            return "以下 " + skipped.size() + " 位评价人未收到消息：" + who + "。" + why
                    + "。请先在他们所属维度配置推送渠道后重新催办，或手工转达评价链接。";
        }
    }

    /** 与 {@link DimensionIntegrationService.PushTarget} 同形，单独留个名字免得调用方到处 import */
    public record PushTargetRef(String channel, String target, String extraJson) {
    }

    private final JdbcTemplate jdbc;
    private final DimensionIntegrationService integrationService;
    private final PushChannelRegistry channelRegistry;

    @Value("${assess.fill-base-url:}")
    private String fillBaseUrl;

    /**
     * 发起邀请（方案 17 §7.2）：给每个评价人各插一条。
     *
     * <p>正文里的项数<b>按人取</b>（2026-11-23 起 360 是按能力项指派的）：
     * {@code link.itemCount} 有值就用它，没有才回退到整页项数。
     * 说整页项数会让只被指派 2 项的人以为自己的链接少了半份，
     * 进而去问 HR——这类「消息与实际不符」的问询最耗人力。</p>
     */
    public PushOutcome writeInvites(long taskId, int year, int itemCount, String targetName,
                                    List<PaTaskVO.RaterLink> links) {
        List<Skipped> skipped = new ArrayList<>();
        int written = 0;
        for (PaTaskVO.RaterLink link : links) {
            String title = inviteTitle(link.getRaterType(), targetName);
            int count = link.getItemCount() == null ? itemCount : link.getItemCount();
            String content = inviteContent(link.getRaterType(), year, count, targetName);
            written += insert(link.getRaterResourceId(), link.getRaterName(), title, content,
                    link.getAccessToken(), FillPaths.PA, Hint.CLICK_AND_ENTRY, skipped);
        }
        log.info("发起邀请消息 taskId={}, 目标 {} 条, 实际写入 {} 条{}",
                taskId, links.size(), written, skipped.isEmpty() ? "" : "，跳过 " + skipped.size() + " 人");
        return PushOutcome.of(written, skipped);
    }

    /**
     * 撤回通知：只发给已提交者（§8.6.1）。
     *
     * 待评者不推 —— 他们本就未提交、无损失；重新发起时会收到新邀请。
     * 链接仍用旧 token，落地后展示撤回提示页，让评价人能自己核实（§8.6.2）。
     *
     * @param submitted 已提交的评价人（raterResourceId + accessToken）
     */
    public PushOutcome writeVoids(long taskId, String targetName, int year, String reason,
                                  List<Map<String, Object>> submitted) {
        List<Skipped> skipped = new ArrayList<>();
        int written = 0;
        for (Map<String, Object> r : submitted) {
            long raterId = num(r.get("rater_resource_id"));
            String token = (String) r.get("access_token");
            String content = voidContent(targetName, year, reason);
            written += insert(raterId, null, "能力测评 · 您的评价已作废", content, token,
                    FillPaths.PA, Hint.NONE, skipped);
        }
        log.info("撤回通知 taskId={}, 已提交 {} 人, 实际写入 {} 条{}", taskId, submitted.size(), written,
                skipped.isEmpty() ? "" : "，跳过 " + skipped.size() + " 人");
        return PushOutcome.of(written, skipped);
    }

    /**
     * 单人作废通知（2026-12-05）：只发给被作废的评价人本人。
     *
     * <p>与任务级撤回文案（{@link #voidContent}）的区别在结尾：任务级撤回说
     * 「人力资源部将重新发起」，等人收邀请；单人作废是新链接<b>就在本条消息里</b>，
     * 直接点开重评 —— 收件人不用等第二轮通知。</p>
     *
     * <p>token 用新链接的：旧链接已在作废事务里失效，带旧 token 他会落到撤回提示页。</p>
     */
    public PushOutcome writeRaterVoid(long receiverId, String receiverName, String raterType,
                                      String targetName, int year, String reason, String newToken) {
        List<Skipped> skipped = new ArrayList<>();
        String content = "您对 " + safe(targetName) + " 的 " + year + " 年度评价已被管理员作废。"
                + "作废原因：" + safe(reason) + "。"
                + "请使用本条消息中的链接重新完成评价。";
        int written = insert(receiverId, receiverName, "能力测评 · 您的评价已作废，请重新评价",
                content, newToken, FillPaths.PA, Hint.CLICK_AND_ENTRY, skipped);
        log.info("单人作废通知 receiverId={}, 写入 {} 条{}", receiverId, written,
                skipped.isEmpty() ? "" : "，跳过原因：" + skipped.get(0).reason());
        return PushOutcome.of(written, skipped);
    }

    /**
     * 补加 360 测评人的邀请（2026-12-05）：与发起时的 360 邀请同一套标题/正文/引导语 ——
     * 「补加」对收到消息的人来说就是一次普通的测评邀请，文案里不出现「补加」二字
     * （他没有义务知道任务中途发生过什么）。项数按他名下的指派算。
     */
    public PushOutcome writeRaterInvite(long receiverId, String receiverName, String targetName,
                                        int year, int itemCount, String token) {
        List<Skipped> skipped = new ArrayList<>();
        int written = insert(receiverId, receiverName, inviteTitle("RATER360", targetName),
                inviteContent("RATER360", year, itemCount, targetName),
                token, FillPaths.PA, Hint.CLICK_AND_ENTRY, skipped);
        log.info("补加评价人邀请 receiverId={}, 写入 {} 条{}", receiverId, written,
                skipped.isEmpty() ? "" : "，跳过原因：" + skipped.get(0).reason());
        return PushOutcome.of(written, skipped);
    }

    /**
     * 催办：只推未提交的人。轮次由调用方维护在 uf_assess_task_rater.remind_count。
     *
     * <p>年度由调用方给出，<b>不再写死 2026</b>：催办可能发生在跨年之后
     * （2026 年度的任务在 2027 年 1 月还在催），写死年份会让评价人以为催的是新一年的事，
     * 反而不敢点。</p>
     */
    public PushOutcome writeReminds(long taskId, int round, int year, String targetName,
                                    List<Map<String, Object>> pending) {
        List<Skipped> skipped = new ArrayList<>();
        int written = 0;
        for (Map<String, Object> r : pending) {
            long raterId = num(r.get("rater_resource_id"));
            String token = (String) r.get("access_token");
            String type = (String) r.get("rater_type");
            // 已完成任务里能被催到的只剩自评（其余角色待评则任务不可能已完成）：
            // 正文换成补交语境 —— 「仍在进行中」对已完成任务是假话，
            // 自评人看到会以为自己来晚了、交了也没用，反而不交了。
            boolean lateSelf = "SELF".equals(type);
            String content = lateSelf
                    ? year + " 年度能力测评已出分，您的自评不参与总分计算，仍可补交，"
                      + "提交后 " + safe(targetName) + " 报告中的自评结果会随之更新。"
                    : year + " 年度能力测评仍在进行中，请您尽快完成对 "
                      + safe(targetName) + " 的评价。";
            written += insert(raterId, null, inviteTitle(type, targetName), content, token,
                    FillPaths.PA, Hint.ENTRY_ONLY, skipped);
        }
        log.info("催办消息 taskId={}, 轮次 {}, 待评 {} 人, 实际写入 {} 条{}",
                taskId, round, pending.size(), written,
                skipped.isEmpty() ? "" : "，跳过 " + skipped.size() + " 人");
        return PushOutcome.of(written, skipped);
    }

    /**
     * 单条入队（给测评模块以外的调用方用，如 IDP 发起时通知上级）。
     *
     * <p><b>为什么需要它</b>：{@link #insert} 的 REQUIRES_NEW 是「同类自调用不生效、
     * 经代理才生效」—— {@code writeInvites} 等本类方法调 {@code insert} 时 Spring
     * 代理不拦截，实际与调用方同事务。这在测评发起里恰是无害的（调用方事务照常提交，
     * 消息跟着一起写），但外部模块经代理调用 {@code insert} 会真的挂起自己的事务换连接，
     * 在测试/未提交场景里那条新连接看不到调用方事务里刚写的种子数据，推送被静默跳过。
     * 所以外部调用方统一走这个不带事务注解的入口：与 {@code writeInvites} 同一条
     * 「同事务写消息」路径，行为一致。</p>
     */
    public PushOutcome writeSingle(long receiverId, String receiverName, String title,
                                   String content, String token, FillPaths paths, Hint hint) {
        List<Skipped> skipped = new ArrayList<>();
        int written = insert(receiverId, receiverName, title, content, token, paths, hint, skipped);
        log.info("单条通知 receiverId={}, 写入 {} 条{}", receiverId, written,
                skipped.isEmpty() ? "" : "，跳过原因：" + skipped.get(0).reason());
        return PushOutcome.of(written, skipped);
    }

    /**
     * 单条入队：拼好链接与文案，交给<b>收件人本人所属维度</b>配置的渠道。
     *
     * <p><b>为什么按收件人定，而不是按发起人</b>（2026-12-02 改）：发起测评时操作人在哪个维度
     * 发起，只说明这批数据归谁管，不说明收件人在哪套系统里。维度 3 的任务里可能指派了新材的人，
     * 那个人的 OA 账号只存在于新泛微（7080）。按发起人维度推，会把消息写进老泛微的队列，
     * 而那套库里根本没有这个人 —— 结果是静默丢失。实测：任务 29 的陆嘉民就是这样丢的。</p>
     *
     * <p><b>算不出维度就不推</b>（B 方案，2026-12-02 定）：反查不到所属维度（人不在任何已授权
     * 分部下，或所在维度没配推送）时，不猜、不回退到发起人维度，直接跳过并返回原因。
     * 理由是猜错的代价不对称：猜错 = 消息投进一个他看不到的系统，看起来发了、实际等于没发，
     * 而且没有任何痕迹；不推 = 操作人当场看到「某某没收到」，可以补配置或手工转达。</p>
     *
     * <p>不推的人通过 {@link Skipped} 返回，由调用方带到发起/催办/撤回的响应里给操作人看，
     * 同时记 WARN —— 只写日志等于没人知道。</p>
     *
     * REQUIRES_NEW：调用方（撤回）已提交，这里再开短事务，只持有一条 INSERT 的锁 ——
     * 跨系统的锁持有时间被压缩到最小（§8.6.4 方案 A）。
     *
     * <p><b>渠道缺失不抛异常</b>：库里可能存着一个已经没有实现的渠道名（老页面配过 dingtalk）。
     * 那种情况记 ERROR 并返回 0 —— 发消息失败不该让发起任务/撤回这些主流程跟着失败。</p>
     *
     * @param receiverName 收件人姓名，仅用于告警文案；调用方没有姓名时传 null（会现查一次）
     * @param skipped      出参：本次没推的人及原因，由调用方汇总返回给操作人
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public int insert(long receiverId, String receiverName, String title, String content,
                      String token, FillPaths paths, List<Skipped> skipped) {
        return insert(receiverId, receiverName, title, content, token, paths, Hint.NONE, skipped);
    }

    /**
     * 单条入队（带引导语）。
     *
     * <p>{@link Hint} 在这里才被渲染成文字，因为「点链接」还是「点按钮」、
     * 「还能从我的门户进」还是「从钉钉工作台进」取决于收件人走的是哪个渠道 ——
     * 而那要等 {@link #route} 查完维度才知道。业务文案在调用时就拼好了，
     * 这里只补最后一句。</p>
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public int insert(long receiverId, String receiverName, String title, String content,
                      String token, FillPaths paths, Hint hint, List<Skipped> skipped) {
        Route route = route(receiverId, receiverName);
        if (route.reason() != null) {
            log.warn("推送跳过 receiverId={}（{}）：{}", receiverId, route.name(), route.reason());
            skipped.add(new Skipped(receiverId, route.name(), route.reason()));
            return 0;
        }
        PushTargetRef target = route.target();
        PushChannel channel = channelRegistry.find(target.channel());
        if (channel == null) {
            String reason = "所属维度「" + route.dimensionName() + "」配置的推送渠道 ["
                    + target.channel() + "] 没有实现，请到「维度管理 → 集成配置」改成已实现的渠道（现有："
                    + channelRegistry.supportedTypes() + "）";
            log.error("推送跳过 receiverId={}：{}", receiverId, reason);
            skipped.add(new Skipped(receiverId, route.name(), reason));
            return 0;
        }
        String pcLink = link(token, paths.pc(), route.dimensionId());
        String mobileLink = link(token, paths.mobile(), route.dimensionId());
        int written = channel.enqueue(new PushMessage(
                receiverId, title, truncate(content + hint.render(channel)), pcLink, mobileLink,
                target.target(), target.extraJson()));
        log.debug("推送入队 receiverId={}（{}）→ 维度 {}「{}」→ 渠道 {} 目标 {}, 写入 {} 条",
                receiverId, route.name(), route.dimensionId(), route.dimensionName(),
                target.channel(), target.target(), written);
        return written;
    }

    /**
     * 收件人该走哪条路：查他本人所属维度 → 取那个维度的推送目标。
     *
     * @return 成功时 {@code reason} 为 null；失败时 {@code target} 为 null 且 {@code reason} 是给人看的原因
     */
    private Route route(long receiverId, String receiverName) {
        Long dimensionId = integrationService.resolveDimension(receiverId);
        if (dimensionId == null) {
            return Route.fail(receiverId, nameOf(receiverId, receiverName), null, null,
                    "系统算不出他属于哪个维度：他所在分部没有被授权给任何维度，"
                            + "或人员档案里没有分部。请到「维度管理 → 授权」把他人所在的分部加进去");
        }
        DimensionIntegrationService.PushTarget target = integrationService.pushTarget(dimensionId);
        String dimName = integrationService.dimensionName(dimensionId);
        if (target == null) {
            return Route.fail(receiverId, nameOf(receiverId, receiverName), dimensionId, dimName,
                    "他属于维度「" + dimName + "」，但该维度没有启用推送渠道，"
                            + "请到「维度管理 → 集成配置」为它配置推送");
        }
        return new Route(receiverId, nameOf(receiverId, receiverName), dimensionId, dimName,
                new PushTargetRef(target.channel(), target.target(), target.extraJson()), null);
    }

    /** 告警文案里的姓名；调用方没给就现查，查不到退成 {@code 人员#id} 而不是 null */
    private String nameOf(long receiverId, String given) {
        if (given != null && !given.isBlank()) {
            return given;
        }
        try {
            String name = jdbc.queryForObject(
                    "SELECT lastname FROM HrmResource WHERE id = ?", String.class, receiverId);
            return name == null || name.isBlank() ? "人员#" + receiverId : name;
        } catch (Exception e) {
            return "人员#" + receiverId;
        }
    }

    /**
     * 一次投递的去向。
     *
     * @param dimensionId   收件人所属维度；算不出时为 null
     * @param dimensionName 维度名（只用于文案）
     * @param target        投递目标；{@code reason} 非 null 时为 null
     * @param reason        没投的原因；能投时为 null
     */
    private record Route(long receiverId, String name, Long dimensionId, String dimensionName,
                         PushTargetRef target, String reason) {

        static Route fail(long receiverId, String name, Long dimensionId, String dimensionName,
                          String reason) {
            return new Route(receiverId, name, dimensionId, dimensionName, null, reason);
        }
    }

    // ==================== 文案 ====================

    private static String inviteTitle(String raterType, String targetName) {
        return switch (raterType == null ? "" : raterType) {
            case "SELF" -> "能力测评 · 请完成您的自评";
            case "LEADER" -> "能力测评 · 请对 " + safe(targetName) + " 进行上级评价";
            case "RATER360" -> "能力测评 · 请对 " + safe(targetName) + " 进行 360 评价";
            default -> "能力测评 · 待办评价";
        };
    }

    /**
     * 邀请正文。
     *
     * <p><b>不带「请点击下方链接」这一句</b>（2026-11-27 改）：它由 {@link Hint} 在
     * 入队时按收件人所在渠道补上 —— 泛微是链接、钉钉卡片是按钮。写死在这里的话，
     * 钉钉那边会出现「请点击下方链接」而屏幕上是个按钮。</p>
     */
    private static String inviteContent(String raterType, int year, int itemCount, String targetName) {
        String action = switch (raterType == null ? "" : raterType) {
            case "SELF" -> "请完成您本人的能力测评自评";
            case "LEADER" -> "请对 " + safe(targetName) + " 进行上级评价";
            case "RATER360" -> "请对 " + safe(targetName) + " 进行 360 评价";
            default -> "请完成能力测评评价";
        };
        // 项数不进正文（2026-12-02）：评价人关心的是「评谁、什么时候评完」，
        // 项数在填写页里有进度条，消息里写「共 N 个能力项」只是噪音。
        // itemCount 参数保留：调用方语义上仍按项数算链接份数，撤销会牵连调用链。
        return year + " 年度能力测评已发起，" + action + "。";
    }

    /**
     * 撤回文案携带真实原因（Q12 §8.6.2）。原因已由入参侧约束为 5–200 字客观表述，
     * 此处原样展示，让评价人知道为何被撤回、要不要重评。
     */
    private static String voidContent(String targetName, int year, String reason) {
        return "您对 " + safe(targetName) + " 的 " + year + " 年度评价已被管理员撤回。"
                + "撤回原因：" + safe(reason) + "。"
                + "原评价内容已作废清除。人力资源部将重新发起测评，届时会再次通知您评价。";
    }

    /**
     * 绝对地址：Util_Message 只在 URL 以 GCONST.getContextPath() 开头时才剥前缀，
     * 测评域名不是 OA 上下文，前缀不匹配会原样保留（§8.4）。
     * token 只放在 link_url，绝不放进 content —— 泛微会过滤并截断正文，token 被截即失效。
     *
     * PC 与移动端给不同路径（2026-11-14）：泛微 e9 点消息时按终端把 pc_url / mobile_url
     * 分别塞给 PC 端和 APP 内置浏览器，同一份页面在手机上排版不可用。
     * 两个链接互为兜底：万一分错了，PC 路由也有 UA 检测会再 replace 到 /m/。
     *
     * <p><b>带上收件人所属维度号 {@code ?p=N}（2026-11-27）</b>：登录时前端按
     * {@code ?p=} → localStorage → 后端默认维度 的优先级选 SSO 配置（见前端 utils/auth.ts）。
     * 不带号就会落到默认维度，也就是老泛微 8080 —— 新泛微的人点开消息，
     * 登录页跳的却是老泛微，看着像「链接跳转错了」，其实是登录用错了维度的配置。</p>
     *
     * <p>维度号取<b>收件人</b>的（{@code route.dimensionId()}），不是发起任务的那个维度。
     * 理由与推送分流同源：维度 3 发起的任务里可能指派了新材的人，而那个人的账号只在
     * 新泛微里 —— 用发起人维度，他登录时会拿错配置，和当初消息投错库是同一个错误。</p>
     *
     * <p>用 {@code &} 还是 {@code ?}：fillPath 目前都不带查询串，直接用 {@code ?} 最简单。
     * 将来若有路径自带参数，这里要改成按是否已含 {@code ?} 决定分隔符。</p>
     *
     * <p><b>token 为 null 也照常拼链接（2026-12-11）</b>：IDP 的各条通知（发起/催办/作废/
     * 复盘提醒）传的 paths 是完整路由路径、token 传 null，原来这里直接返回 null，
     * 结果 IDP 消息在泛微里没有可点的链接（库中 pc_url/mobile_url 全空）。
     * IDP 落地页走登录态鉴权，不依赖 token；测评邀请 token 仍非空，行为不变。</p>
     */
    private String link(String token, String fillPath, Long dimensionId) {
        String base = fillBaseUrl == null ? "" : fillBaseUrl.trim();
        if (base.isEmpty()) {
            // 未配置时不编造域名：留空由泛微侧兜底，避免生成一个打不开的链接
            log.warn("assess.fill-base-url 未配置，消息链接留空");
            return null;
        }
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        // 算不出维度时不带号：宁可按后端默认维度走（现状），也不编一个数字出来
        String dimensionParam = dimensionId == null ? "" : "?p=" + dimensionId;
        // token 为 null 时不能直接拼进字符串（会变成 "null"），置空串
        return base + fillPath + (token == null ? "" : token) + dimensionParam;
    }

    private static String truncate(String s) {
        if (s == null) {
            return null;
        }
        return s.length() <= CONTENT_MAX ? s : s.substring(0, CONTENT_MAX);
    }

    private static String safe(String s) {
        return s == null || s.isBlank() ? "该员工" : s;
    }

    private static long num(Object o) {
        return o == null ? 0L : ((Number) o).longValue();
    }

    /**
     * 撤回通知的接收人：**曾经提交过**的评价人。
     *
     * 判据必须是 submit_time 而不是 status=1 —— usp_assess_void 在 COMMIT 前就把
     * status 从 1 改成 3（作废），撤回后按 status=1 查必然为空，通知永远发不出去
     * （2026-11-13 端到端暴露：submittedRaterCount=3 但 notifiedRaterCount=0）。
     * submit_time 在 proc 里不被清空，是「提交过」的稳定证据；status 3 仅表示链接失效。
     */
    public List<Map<String, Object>> submittedRaters(long taskId) {
        return jdbc.queryForList(
                "SELECT rater_resource_id, access_token FROM uf_assess_task_rater " +
                "WHERE task_id = ? AND submit_time IS NOT NULL", taskId);
    }

    /** 便捷：把「谁还没交」的查询结果整理成催办接收列表 */
    public List<Map<String, Object>> pendingRaters(long taskId, List<Long> onlyThese) {
        if (onlyThese == null || onlyThese.isEmpty()) {
            return jdbc.queryForList(
                    "SELECT rater_resource_id, access_token, rater_type FROM uf_assess_task_rater " +
                    "WHERE task_id = ? AND status = 0", taskId);
        }
        List<Map<String, Object>> all = jdbc.queryForList(
                "SELECT rater_resource_id, access_token, rater_type FROM uf_assess_task_rater " +
                "WHERE task_id = ? AND status = 0", taskId);
        List<Map<String, Object>> filtered = new ArrayList<>();
        for (Map<String, Object> r : all) {
            if (onlyThese.contains(num(r.get("rater_resource_id")))) {
                filtered.add(r);
            }
        }
        return filtered;
    }

    /**
     * 当前催办轮次。
     *
     * <p>2026-11-13 改从 {@code uf_assess_task_rater.remind_count} 取最大值，不再解析
     * 消息表的 biz_key —— 那张表已经通用化，不再有任何业务格式的键。</p>
     *
     * <p>必须取「最大值」而不是计数：一次催 3 个人会有 3 行 remind_count 同时为 1，
     * 按行数算会得到「已催 3 轮」。</p>
     */
    public int remindRound(long taskId) {
        Integer n = jdbc.queryForObject(
                "SELECT ISNULL(MAX(remind_count), 0) FROM uf_assess_task_rater WHERE task_id = ?",
                Integer.class, taskId);
        return n == null ? 0 : n;
    }
}
