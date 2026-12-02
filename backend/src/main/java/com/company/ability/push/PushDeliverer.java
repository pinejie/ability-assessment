package com.company.ability.push;

/**
 * 「入队之后由我方自己发出去」的渠道共用的发送端形态。
 *
 * <p><b>为什么要有这一层</b>：泛微那条链路是「写库 → OA 里的 PushMsgJob 取走发」，
 * 发送器不在我们进程里。易捷宝是 HTTP 接口，必须由测评后端自己 POST。
 * 两者共用一张队列表，靠 {@code channel} 分流 —— 那个分流点必须有实现，
 * 否则 {@code channel='yijiebao'} 的行会永远停在 status=0，看起来「发了」实际没人收。</p>
 *
 * <p>注册方式与 {@link PushChannel} 一致：实现本接口 + {@code @Component}，
 * 由 {@link PushChannelRegistry} 之外的 {@code PushDispatchJob} 自动收集。
 * 一个渠道最多一个发送端（同一批行被两个发送端捞走会重复发）。
 */
public interface PushDeliverer {

    /** 与 {@link PushChannel#channelType()} 对齐 */
    String channelType();

    /**
     * 发一条。
     *
     * <p><b>必须区分「重试有用」与「重试没用」</b>：工号不存在的话重试一百次也不会成功，
     * 只会污染日志并堵住队列里后面的人。所以返回值不是 boolean，而是三态结果。</p>
     *
     * @param row 队列行
     * @return 投递结果；不要抛异常（调度器会接住并当成可重试，但那会丢掉精确原因）
     */
    DeliverResult deliver(QueueRow row);

    /**
     * 队列里的一行，发送端需要的全部字段。
     *
     * @param id         队列主键
     * @param receiverId 业务库人员 ID（{@code HrmResource.id}）
     * @param title      标题
     * @param content    正文（<b>未</b>追加任何渠道特有的尾巴，由发送端自己加）
     * @param pcUrl      PC 落地链接
     * @param mobileUrl  移动端落地链接
     * @param target     投递目标名
     * @param extraJson  渠道专有参数（入队时的快照）
     * @param retryCount 已重试次数
     */
    record QueueRow(long id, long receiverId, String title, String content,
                    String pcUrl, String mobileUrl, String target, String extraJson,
                    int retryCount) {
    }

    /**
     * 投递结果。
     *
     * @param outcome 结果类型
     * @param message 给人看的说明：成功时是对方的消息 ID；失败时是原因（进 last_error）
     */
    record DeliverResult(Outcome outcome, String message) {

        public enum Outcome {
            /** 对方已受理 */
            SENT,
            /** 这次没成，但过一会儿再试有意义（网络、5xx、对方内部错误） */
            RETRY,
            /** 再试也不会成（工号不对、密钥错、开关没开）—— 直接判死，进人工清单 */
            FATAL
        }

        public static DeliverResult sent(String messageId) {
            return new DeliverResult(Outcome.SENT, messageId);
        }

        public static DeliverResult retry(String reason) {
            return new DeliverResult(Outcome.RETRY, reason);
        }

        public static DeliverResult fatal(String reason) {
            return new DeliverResult(Outcome.FATAL, reason);
        }
    }

    /** 调度器用的常量：单次最多处理多少条，避免积压时一次捞全表 */
    int BATCH_SIZE = 100;
}
