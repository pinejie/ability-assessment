package com.company.ability.push;

/**
 * 一条待入队的推送消息（已渲染完文案、已拼好链接）。
 *
 * <p><b>为什么文案和链接在外面拼好、这里只传成品</b>：文案是业务语义（「请完成自评」「您的评价已作废」），
 * 属于 {@code AssessPushService}；渠道实现只管「把这条东西写到我这边的队列里」。
 * 混在一起的话，每加一个渠道就要把三类文案复制一遍，改一句话得改 N 处。</p>
 *
 * @param receiverId 收件人 —— <b>业务库里的人员 ID</b>（{@code HrmResource.id}）。
 *                   目标库那一侧的 ID 由渠道自己换算（见 {@link PushChannel} 的说明）
 * @param title      标题
 * @param content    正文
 * @param pcUrl      PC 端落地链接，可为 null
 * @param mobileUrl  移动端落地链接，可为 null
 * @param target     推送目标的部署名（如 {@code oa-8080}），来自维度的 {@code push_target}。
 *                   null 表示用该渠道的默认目标
 * @param extraJson  渠道专有参数原样透传（维度的 {@code push_extra_json}），可为 null。
 *                   由渠道自己解释，入队侧不认识它的内容
 */
public record PushMessage(
        long receiverId,
        String title,
        String content,
        String pcUrl,
        String mobileUrl,
        String target,
        String extraJson
) {
}
