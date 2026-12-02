package com.engine.interfaces.sj.zhongda.job.push;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.cloudstore.dev.api.bean.MessageBean;
import com.cloudstore.dev.api.bean.MessageType;
import com.cloudstore.dev.api.util.Util_Message;
import com.engine.rj.common.util.CleanTablesCacheUtils;

import weaver.conn.RecordSet;
import weaver.interfaces.schedule.BaseCronJob;
import weaver.integration.logging.Logger;
import weaver.integration.logging.LoggerFactory;

/**
 * 通用消息推送任务。
 *
 * <p>轮询 {@code uf_push_msg}，把未发送的消息推到泛微消息中心（PC + 移动端）。
 * <b>本类不含任何业务语义</b> —— 它不知道什么是测评、合同、报销。任何系统想发提醒，
 * 往那张表插一行即可。</p>
 *
 * <p><b>职责边界</b>：任务负责「取未发 → 验证接收人 → 发出去 → 回写状态」；
 * 入队侧负责「这条消息该不该插」。唯一留在任务里的业务判断是接收人状态校验，
 * 因为查 {@code HrmResource} 是 OA 通用能力 —— 人已离职、没有登录名，推过去也没人看得到。</p>
 *
 * <p><b>至少发送一次</b>：取 {@code status=0} → 发送 → 直接置 1，不做「认领」中间态。
 * 进程中途被杀则该行仍为 0，下轮重发。重复的代价远小于静默丢失。</p>
 *
 * <p><b>三个必须自己补、否则静默丢弃的字段</b>：{@code enablePC} / {@code enableEM}
 * （都为 null 时 MessageTask 跳过全部处理器，但 {@code sendMessage()} 仍返回 true）、
 * {@code messageGroupType}（移动端推送前要用它查 EM 应用 agentid）。</p>
 *
 * <p><b>不能用返回值判断发送成功</b>：{@code Util_Message.sendMessage} 在
 * {@code if (isInnerEnable())} 之外直接 {@code return true}。所以任务先自检开关，
 * 关闭时什么都不做（保持 status=0 堆积），而不是标成已发。</p>
 *
 * <h3>诊断日志（2026-11-27 加）</h3>
 *
 * <p>新泛微出现「任务每分钟跑、0 毫秒、无报错，但队列表一次都没被读过」的现象 ——
 * 待发消息 17 小时不动，{@code last_error} 为 NULL。靠现有日志无法判断到底哪一步断了，
 * 因此本次加了四类探针：</p>
 * <ol>
 *   <li>{@code BUILD_TAG} + 类加载位置：确认服务器上跑的到底是哪一份 .class；</li>
 *   <li>环境自检：{@code @@SERVERNAME} / {@code DB_NAME()} / 表行数，确认连的哪个库；</li>
 *   <li>{@code step=N} 步进标记：断在哪一步一目了然；</li>
 *   <li>捕获 {@link Throwable} 而不只是 {@link Exception} ——
 *       {@code NoClassDefFoundError} / {@code NoSuchMethodError} 都是 Error，
 *       原来那层 catch 接不住，只会看到「任务开始 → 任务结束」。</li>
 * </ol>
 *
 * <p>关键前提：泛微的 {@code RecordSet.executeQuery()} <b>SQL 出错时返回 false，不抛异常</b>。
 * 所以查一张不存在的表，表现就是「查不到 → 空集 → 直接 return」，全程无声。
 * 现在每个 executeQuery 的返回值都会被记录。</p>
 *
 * <h3>表缓存（2026-11-27 修）</h3>
 *
 * <p>上面那套探针最终指向的根因是<b>泛微的表级缓存</b>：{@code uf_push_msg} 是外部系统
 * 直接写库的，泛微的持久层感知不到变更，缓存不会被失效。于是 {@code executeQuery}
 * 返回 true、日志打出完整 SQL、一行错误都没有，读回来的却始终是旧快照。</p>
 *
 * <p>所以每次读这张表之前都要先 {@link #clearTableCache()}。这不是本表的特例 ——
 * <b>凡是读外部系统写入的表，都要先刷缓存。</b></p>
 */
public class PushMsgJob extends BaseCronJob {

    /**
     * 构建标记。<b>每次重新打包必须改这一行</b>，否则无法确认服务器上新旧代码。
     * 日志里搜 {@code build=} 就能知道跑的是哪一版。
     */
    private static final String BUILD_TAG = "2026-11-27-cachefix-1";

    private static final Logger log = LoggerFactory.getLogger(PushMsgJob.class);

    private static final String PUSH_TABLE = "uf_push_msg";

    /** 本任务负责的推送渠道。队列表按 channel 分流，本任务只发泛微。 */
    private static final String CHANNEL_WEAVER = "weaver";

    /** 单次最多处理条数，避免有积压时一次捞全表 */
    private static final int BATCH_SIZE = 200;

    /** 建模数据创建人（系统管理员）。发送人固定为系统，不入表。 */
    private static final int CREATER = 1;

    /** 正文上限：ECOLOGY_MESSAGE_INFO_READ.contexts 是 varchar(4000)，中文按双字节约 2000 字 */
    private static final int MAX_CONTENT_LENGTH = 1800;

    /** 标题上限，与建表的 NVARCHAR(200) 对齐 */
    private static final int MAX_TITLE_LENGTH = 200;

    /** 接收人在岗状态：0-试用期 1-正式 2-临时 3-试用延期 */
    private static final int[] STATUS_ACTIVE = {0, 1, 2, 3};

    private static final String TITLE_FALLBACK = "系统提醒";

    /**
     * 环境自检的节流时间戳。
     *
     * <p>不能只打一次：日志滚动得快，等你去看的时候开头早就没了。也不能每分钟打 ——
     * 一天 1440 条会把 integration.log 刷满。折中成 10 分钟一次，一天 144 条。</p>
     *
     * <p>排查结束后把 {@link #DIAG_INTERVAL_MS} 调成 0 即可整体关闭这类探针。</p>
     */
    private static volatile long lastEnvLogAt = 0L;

    /** 环境/类位置的打印间隔。排查期 10 分钟；稳定后改成 0（每次都打）。 */
    private static final long DIAG_INTERVAL_MS = 10L * 60L * 1000L;

    /**
     * 判断本轮要不要打诊断探针，并顺带推进时间戳。
     *
     * <p>{@code DIAG_INTERVAL_MS <= 0} 时恒为 true，便于临时全量观察。</p>
     */
    private static synchronized boolean diagDue() {
        long now = System.currentTimeMillis();
        if (DIAG_INTERVAL_MS > 0 && lastEnvLogAt != 0L && now - lastEnvLogAt < DIAG_INTERVAL_MS) {
            return false;
        }
        lastEnvLogAt = now;
        return true;
    }

    @Override
    public void execute() {
        long begin = System.currentTimeMillis();
        log.info("[PushMsgJob] 任务开始 build=" + BUILD_TAG);

        try {
            // 类和环境探针共用同一个节流窗口：一起打，方便对照
            boolean diagDue = diagDue();
            if (diagDue) {
                logLoadedClass();
                logEnvOnce();
            }

            // step 标记：排查时看最后一个 step 就知道断在哪
            log.info("[PushMsgJob] step=1 检查消息中心开关");
            if (!Util_Message.isInnerEnable()) {
                // 开关没开时消息会被静默丢弃，但返回值仍是 true。必须原样保留待发状态。
                log.error("[PushMsgJob] 消息中心 InnerMessage 开关未开启，本次不发送。"
                        + "待发消息 " + countPending() + " 条保持堆积，请检查"
                        + " weaver_message_center.properties 的 InnerMessage 配置");
                return;
            }
            log.info("[PushMsgJob] step=2 InnerMessage=开");
            if (!Util_Message.isPublishEnable()) {
                log.warn("[PushMsgJob] PublishMessage 开关未开启，移动端快捷推送可能收不到；"
                        + "站内消息不受影响");
            }

            // 队列表由外部系统写库，泛微的缓存感知不到 —— 每轮读之前先清，否则永远读到旧快照
            clearTableCache();

            log.info("[PushMsgJob] step=3 取待发消息");
            List<PushRow> rows = fetchPending();
            if (rows == null) {
                // fetchPending 只在 SQL 执行出错时返回 null；空队列返回的是空 list。
                // 这两者以前长得一样（都是「取到 0 条」），是本次排查最大的盲区。
                log.error("[PushMsgJob] step=4 取待发消息失败（SQL 出错），本轮结束");
                return;
            }
            log.info("[PushMsgJob] step=4 取到待发消息 " + rows.size() + " 条");
            if (rows.isEmpty()) {
                log.info("[PushMsgJob] 无待发消息，本轮结束");
                return;
            }

            // 分组配置按 msg_type 缓存：同一批里通常只有一种类型，不必每行都查库
            Map<Integer, MsgTypeInfo> msgTypeCache = new HashMap<Integer, MsgTypeInfo>();
            int sent = 0;
            int failed = 0;
            for (PushRow row : rows) {
                log.info("[PushMsgJob] step=5 处理 id=" + row.id
                        + ", receiverId=" + row.receiverId + ", msgType=" + row.msgType);
                String receiverProblem = checkReceiver(row.receiverId);
                if (receiverProblem != null) {
                    // 接收人不可用是「明确失败」：发出去也没人能看，重试多少次结果都一样
                    failed++;
                    log.info("[PushMsgJob] 接收人不可用，跳过 id=" + row.id
                            + ", receiverId=" + row.receiverId + ", 原因=" + receiverProblem);
                    markFailed(row.id, receiverProblem);
                    continue;
                }
                log.info("[PushMsgJob] step=6 接收人校验通过 id=" + row.id);
                try {
                    MsgTypeInfo msgType = resolveMsgType(row.msgType, msgTypeCache);
                    if (msgType == null) {
                        failed++;
                        log.error("[PushMsgJob] 消息类型未配置 id=" + row.id
                                + ", msgType=" + row.msgType);
                        markFailed(row.id, "消息类型 " + row.msgType + " 未在泛微消息中心配置");
                        continue;
                    }
                    log.info("[PushMsgJob] step=7 开始发送 id=" + row.id
                            + ", groupId=" + msgType.groupId + ", agentId=" + msgType.agentId);
                    pushOne(row, msgType);
                    log.info("[PushMsgJob] step=8 发送调用返回 id=" + row.id + "，回写状态");
                    markSent(row.id);
                    sent++;
                } catch (Throwable t) {
                    // 这里必须接 Throwable：Util_Message 相关的 NoClassDefFoundError /
                    // NoSuchMethodError 都是 Error，接不住就只剩「任务开始→任务结束」
                    failed++;
                    String reason = t.getClass().getName() + ": " + t.getMessage();
                    log.error("[PushMsgJob] 消息发送失败 id=" + row.id
                            + ", receiverId=" + row.receiverId + ", 原因=" + reason, t);
                    markFailed(row.id, reason);
                }
            }
            log.info("[PushMsgJob] 本次完成：成功 " + sent + " 条，失败 " + failed + " 条");
        } catch (Throwable t) {
            // execute() 不得向外抛异常，否则泛微调度器会当成任务崩溃。
            // 接 Throwable 而不是 Exception：NoClassDefFoundError 之类是 Error，
            // 原来那版接不住，日志里只留「任务开始 → 任务结束」，看不出任何原因。
            log.error("[PushMsgJob] 任务执行失败（Throwable）："
                    + t.getClass().getName() + ": " + t.getMessage(), t);
        } finally {
            log.info("[PushMsgJob] 任务结束 build=" + BUILD_TAG
                    + "，耗时 " + (System.currentTimeMillis() - begin) + " ms");
        }
    }

    // ------------------------------------------------------------ 诊断探针

    /**
     * 打印本类实际从哪里加载。
     *
     * <p>这是判断「服务器上跑的是不是这份代码」的唯一可靠办法 ——
     * 看 jar 时间戳、看源码都不算，只有 JVM 自己知道它加载了哪个文件。
     * 如果日志里的路径不是预期的那份，后面所有结论都要推翻。</p>
     */
    private void logLoadedClass() {
        try {
            java.security.CodeSource cs = PushMsgJob.class.getProtectionDomain().getCodeSource();
            String loc = (cs == null || cs.getLocation() == null)
                    ? "未知（可能由独立 ClassLoader 提供）" : cs.getLocation().toString();
            log.info("[PushMsgJob] 加载位置=" + loc);
        } catch (Throwable t) {
            log.warn("[PushMsgJob] 无法获取 CodeSource：" + t.getClass().getName() + ": " + t.getMessage());
        }
        try {
            java.net.URL u = PushMsgJob.class.getResource("PushMsgJob.class");
            log.info("[PushMsgJob] class资源=" + u);
        } catch (Throwable t) {
            log.warn("[PushMsgJob] 无法获取 class 资源路径：" + t.getClass().getName());
        }
        try {
            ClassLoader cl = PushMsgJob.class.getClassLoader();
            log.info("[PushMsgJob] classloader=" + cl);
        } catch (Throwable t) {
            log.warn("[PushMsgJob] 无法获取 ClassLoader：" + t.getClass().getName());
        }
    }

    /**
     * 环境自检：这个连接到底连到了哪个服务器、哪个库，队列表读不读得到。
     *
     * <p>只在每个 JVM 生命周期内打一次。每次重跑都打会把 integration.log 刷满。</p>
     *
     * <p>注意 {@code executeQuery} 的返回值：泛微的 {@code RecordSet} 在 SQL 出错时
     * <b>返回 false 而不抛异常</b>，所以「查一张不存在的表」和「表存在但没有数据」
     * 在旧代码里长得一模一样。这里把返回值单独记下来，两者就能区分开。</p>
     */
    private void logEnvOnce() {
        RecordSet rs = new RecordSet();
        boolean ok = rs.executeQuery(
                "SELECT @@SERVERNAME AS srv, DB_NAME() AS dbname, USER_NAME() AS dbuser,"
                        + " SUSER_SNAME() AS loginname");
        log.info("[PushMsgJob] 环境自检 executeQuery 返回 " + ok);
        if (!ok) {
            log.error("[PushMsgJob] 环境自检失败：executeQuery 返回 false（SQL 执行出错，"
                    + "泛微不会抛异常，所以旧代码看不出任何痕迹）");
            return;
        }
        if (rs.next()) {
            log.info("[PushMsgJob] 环境: 服务器=" + rs.getString("srv")
                    + " 库=" + rs.getString("dbname")
                    + " 库用户=" + rs.getString("dbuser")
                    + " 登录名=" + rs.getString("loginname"));
        } else {
            log.error("[PushMsgJob] 环境自检异常：executeQuery 返回 true 但取不到结果行");
        }

        // 直接探一次队列表：这是本次排查的核心 —— 表在不在、读得到读不到
        // 同样要先刷缓存，否则这里探到的行数也是缓存的旧快照，探针就失去意义了
        clearTableCache();
        RecordSet probe = new RecordSet();
        boolean ok2 = probe.executeQuery(
                "SELECT COUNT(*) AS cnt FROM " + PUSH_TABLE);
        log.info("[PushMsgJob] 探测 " + PUSH_TABLE + " executeQuery 返回 " + ok2);
        if (!ok2) {
            log.error("[PushMsgJob] 探测 " + PUSH_TABLE + " 失败：executeQuery 返回 false —— "
                    + "表不存在、或当前连接无权限。这就是消息一直堆积的直接原因。");
            return;
        }
        if (probe.next()) {
            log.info("[PushMsgJob] " + PUSH_TABLE + " 总行数=" + probe.getInt("cnt"));
        } else {
            log.error("[PushMsgJob] 探测 " + PUSH_TABLE + "：executeQuery 成功但无结果集");
        }
    }

    // -------------------------------------------------------------- 缓存处理

    /**
     * 清掉泛微对队列表的表级缓存。<b>每次读取 {@code uf_push_msg} 之前都必须调一次。</b>
     *
     * <p>这张表由<b>外部系统（测评后端）直接写库</b>，泛微的持久层感知不到变更，
     * 它那边的表缓存不会被失效。于是任务每分钟照常跑、{@code executeQuery} 照常返回 true，
     * 读回来的却一直是旧结果 —— 待发消息永远取不到，还不报任何错。</p>
     *
     * <p><b>为什么吞 {@link Throwable} 而不是 {@link Exception}</b>：
     * {@link CleanTablesCacheUtils} 依赖泛微自带的 {@code weaver.monitor.cache.CacheFactory}，
     * 万一那个包不在（换版本、类被裁剪），抛的是 {@code NoClassDefFoundError} —— 是 Error 不是 Exception。
     * 漏接的后果是整个任务起不来，比缓存不刷严重得多。这里的原则是：
     * <b>刷缓存失败只降级为「不刷」，推送照常进行。</b></p>
     */
    private void clearTableCache() {
        try {
            CleanTablesCacheUtils.cacheTablerefresh(PUSH_TABLE);
            log.info("[PushMsgJob] 已刷新表缓存 " + PUSH_TABLE);
        } catch (Throwable t) {
            log.warn("[PushMsgJob] 刷新表缓存失败（不影响本轮发送，但可能读到旧数据）："
                    + t.getClass().getName() + ": " + t.getMessage());
        }
    }

    // ------------------------------------------------------------------ 取数

    /**
     * 取一批待发消息。
     *
     * <p>只读不改状态：发完立刻回写。若在发送前先置 1（认领方案），进程被杀会留下
     * 卡在「发送中」的行，需要额外的超时回收逻辑。这里选简单且不丢消息的做法。</p>
     *
     * <p>只取 {@code channel='weaver'} 的行：队列表多渠道共用，别的渠道由各自的
     * 发送器取走。不加这个条件会把别人的消息发到泛微去。</p>
     *
     * @return 待发列表；<b>SQL 执行出错时返回 null</b>。空队列返回空列表，两者必须区分 ——
     *         以前都返回空列表，导致「表不存在」和「没有待发消息」在日志里完全一样。
     */
    private List<PushRow> fetchPending() {
        String sql = "SELECT TOP (" + BATCH_SIZE + ") id, receiver_id, msg_type,"
                + " title, content, pc_url, mobile_url"
                + " FROM " + PUSH_TABLE
                + " WHERE status = 0 AND channel = " + q(CHANNEL_WEAVER) + " ORDER BY id";
        log.info("[PushMsgJob] 查待发 SQL：" + sql);

        RecordSet rs = new RecordSet();
        boolean ok = rs.executeQuery(sql);
        log.info("[PushMsgJob] 查待发 executeQuery 返回 " + ok);
        if (!ok) {
            log.error("[PushMsgJob] 查待发失败：executeQuery 返回 false —— "
                    + "这条 SQL 执行出错。若表或 channel 列不存在，此处就是消息堆积的根因。");
            return null;
        }

        List<PushRow> rows = new ArrayList<PushRow>();
        while (rs.next()) {
            PushRow row = new PushRow();
            row.id = rs.getInt("id");
            row.receiverId = rs.getInt("receiver_id");
            row.msgType = rs.getInt("msg_type");
            row.title = trim(rs.getString("title"));
            row.content = trim(rs.getString("content"));
            row.pcUrl = rs.getString("pc_url");
            row.mobileUrl = rs.getString("mobile_url");
            rows.add(row);
        }
        return rows;
    }

    private int countPending() {
        // 走缓存的话这里报的会是旧数字，排查时会被误导，所以先刷
        clearTableCache();
        RecordSet rs = new RecordSet();
        boolean ok = rs.executeQuery("SELECT COUNT(*) AS cnt FROM " + PUSH_TABLE
                + " WHERE status = 0 AND channel = " + q(CHANNEL_WEAVER));
        if (!ok) {
            log.error("[PushMsgJob] 统计待发数失败：executeQuery 返回 false");
            return 0;
        }
        if (rs.next()) {
            return rs.getInt("cnt");
        }
        return 0;
    }

    // ------------------------------------------------------------ 接收人校验

    /**
     * 接收人还能不能收到消息。返回 null 表示可以发；否则返回失败原因。
     *
     * <p>判据与 SSO 登录一致：<b>在岗（status 0/1/2/3）且 loginid 非空</b>。
     * 这一层留在任务里而不是推到入队侧，因为查 {@code HrmResource} 是 OA 通用能力，
     * 与具体业务无关；而且入队时人还在职、真正发出时可能已经离职，只有发送前查才准。</p>
     */
    private String checkReceiver(int receiverId) {
        if (receiverId <= 0) {
            return "接收人为空或非法（receiver_id=" + receiverId + "）";
        }
        RecordSet rs = new RecordSet();
        String sql = "SELECT id, status, loginid FROM HrmResource WHERE id = " + receiverId;
        boolean ok = rs.executeQuery(sql);
        if (!ok) {
            log.error("[PushMsgJob] 查接收人失败：executeQuery 返回 false，sql=" + sql);
            return "查接收人出错（HrmResource.id=" + receiverId + "）";
        }
        if (!rs.next()) {
            return "人员不存在（HrmResource.id=" + receiverId + "）";
        }
        int status = rs.getInt("status");
        String loginid = rs.getString("loginid");
        if (!isActive(status)) {
            return "人员状态为 " + status + "（离职/退休/失效），无法接收消息";
        }
        if (isBlank(loginid)) {
            return "人员没有 OA 登录名，无法接收消息";
        }
        return null;
    }

    private static boolean isActive(int status) {
        for (int s : STATUS_ACTIVE) {
            if (s == status) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ 发送

    private void pushOne(PushRow row, MsgTypeInfo msgType) throws IOException {
        MessageType messageType = msgType.messageType;
        if (messageType == null) {
            throw new IllegalStateException("消息类型 " + row.msgType + " 实例化失败");
        }

        String title = row.title.isEmpty() ? TITLE_FALLBACK : row.title;
        MessageBean bean = Util_Message.createMessage(
                messageType,
                java.util.Collections.singleton(String.valueOf(row.receiverId)),
                truncate(title, MAX_TITLE_LENGTH),
                truncate(row.content, MAX_CONTENT_LENGTH),
                row.pcUrl,
                row.mobileUrl);

        bean.setMessageGroupType(msgType.groupId);
        bean.setMessageGroupTypeName(msgType.groupName);
        bean.setIsDefault(msgType.isDefault);
        bean.setSendMobile(msgType.sendMobile);
        bean.setImgUrl(msgType.imgUrl);
        bean.setAgentId(msgType.agentId);
        bean.setBelongId(msgType.belongId);
        bean.setModuleId(msgType.moduleId);
        bean.setIsTab(msgType.isTab);
        bean.setEnablePC("y");
        bean.setEnableEM("y");
        bean.setCreater(CREATER);

        List<MessageBean> list = new ArrayList<MessageBean>();
        list.add(bean);
        log.info("[PushMsgJob] 调用 sendAndpublishMessage id=" + row.id);
        Util_Message.sendAndpublishMessage(list);
        log.info("[PushMsgJob] sendAndpublishMessage 返回 id=" + row.id);
    }

    private void markSent(int id) {
        RecordSet rs = new RecordSet();
        boolean ok = rs.executeUpdate("UPDATE " + PUSH_TABLE
                + " SET status = 1, sent_time = SYSDATETIME(), last_error = NULL"
                + " WHERE id = " + id);
        log.info("[PushMsgJob] 回写已发送 id=" + id + " executeUpdate 返回 " + ok);
        if (!ok) {
            log.error("[PushMsgJob] 回写已发送失败 id=" + id
                    + " —— 消息可能已发出但状态没更新，下一轮会重复发送");
        }
    }

    /** 失败回写。状态保持 2（异常），不自动重试也不自动放弃 —— 由人工判断后改回 0 重发。 */
    private void markFailed(int id, String reason) {
        RecordSet rs = new RecordSet();
        String detail = truncate(reason, 450);
        boolean ok = rs.executeUpdate("UPDATE " + PUSH_TABLE
                + " SET status = 2, last_error = " + q(detail)
                + " WHERE id = " + id);
        log.info("[PushMsgJob] 回写失败 id=" + id + " executeUpdate 返回 " + ok
                + "，原因=" + detail);
        if (!ok) {
            log.error("[PushMsgJob] 回写失败状态也失败了 id=" + id);
        }
    }

    // -------------------------------------------------------------- 消息类型

    private MsgTypeInfo resolveMsgType(int typecode, Map<Integer, MsgTypeInfo> cache) {
        if (cache.containsKey(typecode)) {
            return cache.get(typecode);
        }
        MsgTypeInfo info = queryMsgType(typecode);
        cache.put(typecode, info);
        return info;
    }

    /**
     * 动态查询消息类型与分组配置。
     *
     * <p>分组按 {@code ECOLOGY_BIZ_MOBILE_CONFIG.MESSAGETYPEID} 反查（格式 {@code ,596,}），
     * 不能拿消息类型 id 直接当分组 ID —— 能力测评提醒类型 id 是 596、分组是 {@code Yp6EAWg2}；
     * 国贸采购提醒类型 id 是 547、分组是 {@code 7cBQ30c3}。</p>
     */
    private MsgTypeInfo queryMsgType(int typecode) {
        log.info("[PushMsgJob] 查消息类型 typecode=" + typecode);
        MessageType messageType = MessageType.newInstance(typecode);
        if (messageType == null) {
            log.error("[PushMsgJob] 未查询到消息类型（ECOLOGY_MESSAGE_TYPE.typecode=" + typecode + "）");
            return null;
        }

        RecordSet rs = new RecordSet();
        String sql = "SELECT ID AS groupid, NAME AS groupname, ISDEFAULT AS isdefault,"
                + " SENDMOBILE AS sendmobile, IMGURL AS imgurl, AGENTID AS agentid,"
                + " BELONGID AS belongid, MODULEID AS moduleid, ISTAB AS istab"
                + " FROM ECOLOGY_BIZ_MOBILE_CONFIG"
                + " WHERE MESSAGETYPEID LIKE " + q("%," + typecode + ",%");
        boolean ok = rs.executeQuery(sql);
        if (!ok) {
            log.error("[PushMsgJob] 查消息分组失败：executeQuery 返回 false，sql=" + sql);
            return null;
        }
        if (!rs.next()) {
            log.error("[PushMsgJob] 未查询到消息分组配置（ECOLOGY_BIZ_MOBILE_CONFIG.MESSAGETYPEID 含 "
                    + typecode + "）");
            return null;
        }

        MsgTypeInfo info = new MsgTypeInfo();
        info.messageType = messageType;
        info.groupId = rs.getString("groupid");
        info.groupName = rs.getString("groupname");
        info.isDefault = rs.getString("isdefault");
        info.sendMobile = rs.getString("sendmobile");
        info.imgUrl = rs.getString("imgurl");
        info.agentId = rs.getString("agentid");
        info.belongId = rs.getString("belongid");
        info.moduleId = rs.getString("moduleid");
        info.isTab = rs.getString("istab");
        log.info("[PushMsgJob] 消息分组 groupId=" + info.groupId
                + ", groupName=" + info.groupName + ", agentId=" + info.agentId);
        return info;
    }

    // ------------------------------------------------------------------ 工具

    private static String q(String value) {
        if (value == null) {
            return "NULL";
        }
        return "'" + value.replace("'", "''") + "'";
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    /** 一条待发消息 */
    private static class PushRow {
        int id;
        int receiverId;
        int msgType;
        String title;
        String content;
        String pcUrl;
        String mobileUrl;
    }

    /** 消息类型 + 分组配置（ECOLOGY_BIZ_MOBILE_CONFIG） */
    private static class MsgTypeInfo {
        MessageType messageType;
        String groupId;
        String groupName;
        String isDefault;
        String sendMobile;
        String imgUrl;
        String agentId;
        String belongId;
        String moduleId;
        String isTab;
    }
}
